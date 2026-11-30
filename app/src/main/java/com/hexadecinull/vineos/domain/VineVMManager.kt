package com.hexadecinull.vineos.domain

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.Surface
import androidx.core.content.ContextCompat
import com.hexadecinull.vineos.data.models.AbiCompat
import com.hexadecinull.vineos.data.models.ROMImage
import com.hexadecinull.vineos.data.models.VMInstance
import com.hexadecinull.vineos.data.models.VMStatus
import com.hexadecinull.vineos.data.repository.InstanceRepository
import com.hexadecinull.vineos.native.VineRuntime
import com.hexadecinull.vineos.service.VineService
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Singleton
class VineVMManager @Inject constructor(@ApplicationContext private val context: Context, private val instances: InstanceRepository) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val handles = ConcurrentHashMap<String, Long>()
    private val statusFlows = ConcurrentHashMap<String, MutableStateFlow<VMStatus>>()
    private val qemu = ConcurrentHashMap<String, EmbeddedQemu>()
    private val qemuErrors = ConcurrentHashMap<String, String>()

    val hostAbis: List<String> = Build.SUPPORTED_ABIS.toList()
    val hostSupports32bit: Boolean by lazy { VineRuntime.hostSupportsAArch32() }

    init {
        VineRuntime.initialize(
            context.filesDir.absolutePath,
            context.applicationInfo.nativeLibraryDir,
        )
    }

    fun isRomCompatible(rom: ROMImage): Boolean = AbiCompat.romRunMode(rom, hostAbis) != AbiCompat.RunMode.UNAVAILABLE

    fun statusFlow(instanceId: String): StateFlow<VMStatus> =
        statusFlows.getOrPut(instanceId) { MutableStateFlow(VMStatus.STOPPED) }.asStateFlow()

    fun getHandle(instanceId: String): Long? = handles[instanceId]

    fun startInstance(instance: VMInstance) {
        if (statusFlow(instance.id).value in listOf(VMStatus.BOOTING, VMStatus.RUNNING)) return
        if (File(instance.storagePath, "vda.qcow2").isFile || File(instance.storagePath, "vda.raw").isFile) {
            startQemu(instance)
            return
        }
        val flow = statusFlows.getOrPut(instance.id) { MutableStateFlow(VMStatus.STOPPED) }
        flow.value = VMStatus.BOOTING
        scope.launch {
            ContextCompat.startForegroundService(
                context,
                Intent(context, VineService::class.java).apply { action = VineService.ACTION_START },
            )

            val handle = VineRuntime.startInstance(
                instanceId = instance.id,
                instancePath = instance.storagePath,
                ramMb = instance.ramMb,
                cpuCores = instance.cpuCores,
            )

            if (handle == 0L) {
                flow.value = VMStatus.ERROR
                stopServiceIfIdle()
                return@launch
            }

            handles[instance.id] = handle
            flow.value = VMStatus.RUNNING
            monitorInstance(instance.id, handle, flow)
        }
    }

    fun stopInstance(instance: VMInstance) {
        qemu[instance.id]?.let {
            it.stop()
            return
        }
        scope.launch {
            val handle = handles[instance.id] ?: return@launch
            VineRuntime.stopInstance(handle)
            handles.remove(instance.id)
            statusFlows[instance.id]?.value = VMStatus.STOPPED
            stopServiceIfIdle()
        }
    }

    fun killInstance(instanceId: String) {
        qemu[instanceId]?.let {
            it.stop()
            return
        }
        scope.launch {
            val handle = handles[instanceId] ?: return@launch
            VineRuntime.killInstance(handle)
            handles.remove(instanceId)
            statusFlows[instanceId]?.value = VMStatus.STOPPED
            stopServiceIfIdle()
        }
    }

    fun getFramebufferFd(instanceId: String): Int {
        val handle = handles[instanceId] ?: return -1
        return VineRuntime.getFramebufferFd(handle)
    }

    fun sendTouch(instanceId: String, action: Int, x: Float, y: Float) {
        val handle = handles[instanceId] ?: return
        VineRuntime.sendTouchEvent(handle, action, x, y)
    }

    fun sendMultitouch(instanceId: String, coordinates: FloatArray) {
        qemu[instanceId]?.let {
            it.touch(coordinates)
            return
        }
        val handle = handles[instanceId] ?: return
        VineRuntime.sendMultitouchEvent(handle, coordinates)
    }

    fun sendKey(instanceId: String, keycode: Int, down: Boolean) {
        qemu[instanceId]?.let {
            it.key(keycode, down)
            return
        }
        val handle = handles[instanceId] ?: return
        VineRuntime.sendKeyEvent(handle, keycode, down)
    }

    fun getDiagnostics(instanceId: String): String {
        qemu[instanceId]?.let { return it.diagnostics() }
        qemuErrors[instanceId]?.let { return it }
        val handle = handles[instanceId] ?: return "Instance not running"
        return VineRuntime.getDiagnostics(handle)
    }

    fun qemuStage(id: String): String? = qemu[id]?.stage

    fun attachQemuSurface(id: String, surface: Surface?): Boolean {
        val session = qemu[id] ?: return false
        session.surface = surface
        return true
    }

    fun setQemuFps(id: String, fps: Int) {
        qemu[id]?.fps = fps.coerceIn(1, 30)
    }

    private fun startQemu(instance: VMInstance) {
        val session = EmbeddedQemu(context, instance)
        if (qemu.putIfAbsent(instance.id, session) != null) return
        val flow = statusFlows.getOrPut(instance.id) { MutableStateFlow(VMStatus.STOPPED) }
        flow.value = VMStatus.BOOTING
        qemuErrors.remove(instance.id)
        scope.launch {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, VineService::class.java).apply { action = VineService.ACTION_START },
                )
                session.run {
                    flow.value = VMStatus.RUNNING
                    scope.launch { instances.updateStatus(instance.id, VMStatus.RUNNING) }
                }
                flow.value = VMStatus.STOPPED
            } catch (e: Exception) {
                if (session.stopping) {
                    flow.value = VMStatus.STOPPED
                } else {
                    qemuErrors[instance.id] = (e.message ?: "QEMU failed") + "\n" + session.diagnostics()
                    flow.value = VMStatus.ERROR
                }
            } finally {
                session.stop()
                qemu.remove(instance.id, session)
                instances.updateStatus(instance.id, flow.value)
                stopServiceIfIdle()
            }
        }
    }

    private fun monitorInstance(instanceId: String, handle: Long, flow: MutableStateFlow<VMStatus>) = scope.launch {
        while (handles.containsKey(instanceId)) {
            delay(2000L)
            val newStatus = when (VineRuntime.getInstanceStatus(handle)) {
                0 -> VMStatus.STOPPED
                1 -> VMStatus.BOOTING
                2 -> VMStatus.RUNNING
                else -> VMStatus.ERROR
            }
            if (newStatus != flow.value) flow.value = newStatus
            if (newStatus == VMStatus.STOPPED || newStatus == VMStatus.ERROR) {
                handles.remove(instanceId)
                stopServiceIfIdle()
                break
            }
        }
    }

    private fun stopServiceIfIdle() {
        if (handles.isEmpty() && qemu.isEmpty()) context.stopService(Intent(context, VineService::class.java))
    }

    fun cleanup() {
        qemu.values.forEach { it.stop() }
        scope.cancel()
        VineRuntime.shutdown()
    }
}
