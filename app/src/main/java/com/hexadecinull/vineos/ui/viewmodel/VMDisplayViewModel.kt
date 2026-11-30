package com.hexadecinull.vineos.ui.viewmodel

import android.view.KeyEvent
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hexadecinull.vineos.data.models.VMStatus
import com.hexadecinull.vineos.data.repository.InstanceRepository
import com.hexadecinull.vineos.domain.VineVMManager
import com.hexadecinull.vineos.native.VineRuntime
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class VMDisplayViewModel @Inject constructor(private val vmManager: VineVMManager, private val instanceRepo: InstanceRepository) :
    ViewModel() {

    var isBooting by mutableStateOf(false)
        private set

    var displayFps by mutableIntStateOf(30)
        private set

    var displayError by mutableStateOf<String?>(null)
        private set

    private var surface: Surface? = null
    private var instanceId: String? = null
    private var instanceHandle by mutableLongStateOf(0L)
    private var statusJob: Job? = null
    private var stageJob: Job? = null

    var statusText by mutableStateOf("Opening instance…")
        private set

    var diagnostics by mutableStateOf("")
        private set

    var isQemu by mutableStateOf(false)
        private set

    fun attach(id: String) {
        instanceId = id
        statusJob?.cancel()
        stageJob?.cancel()
        displayError = null
        statusText = "Opening instance…"
        statusJob = viewModelScope.launch {
            val instance = instanceRepo.getById(id)
            if (instance == null) {
                displayError = "Instance not found"
                return@launch
            }
            isQemu = java.io.File(instance.storagePath, "vda.qcow2").isFile || java.io.File(instance.storagePath, "vda.raw").isFile
            if (isQemu) displayFps = 5
            if (vmManager.statusFlow(id).value == VMStatus.STOPPED) {
                instanceRepo.updateStatus(id, VMStatus.BOOTING)
                instanceRepo.touchLastUsed(id)
                vmManager.startInstance(instance)
            }
            vmManager.statusFlow(id).collect { status ->
                isBooting = status == VMStatus.BOOTING
                statusText = status.name
                when (status) {
                    VMStatus.ERROR -> displayError = withContext(Dispatchers.IO) { vmManager.getDiagnostics(id).take(1800) }
                    VMStatus.STOPPED -> displayError = "Instance stopped. Use Retry to start again."
                    VMStatus.RUNNING, VMStatus.BOOTING -> attachAvailableSurface()
                    else -> Unit
                }
            }
        }
        stageJob = viewModelScope.launch {
            while (true) {
                vmManager.qemuStage(id)?.let { statusText = it }
                delay(1000)
            }
        }
    }

    fun retry() {
        val id = instanceId ?: return
        viewModelScope.launch {
            val instance = instanceRepo.getById(id) ?: return@launch
            displayError = null
            vmManager.startInstance(instance)
        }
    }

    fun stop() {
        val id = instanceId ?: return
        viewModelScope.launch { instanceRepo.getById(id)?.let(vmManager::stopInstance) }
    }

    fun refreshLogs() {
        val id = instanceId ?: return
        viewModelScope.launch { diagnostics = withContext(Dispatchers.IO) { vmManager.getDiagnostics(id) } }
    }

    fun detach() {
        onSurfaceDestroyed()
        statusJob?.cancel()
        statusJob = null
        stageJob?.cancel()
        stageJob = null
        instanceId = null
        instanceHandle = 0L
    }

    fun onSurfaceReady(surface: Surface) {
        this.surface = surface
        attachAvailableSurface()
    }

    private fun attachAvailableSurface() {
        val target = surface?.takeIf { it.isValid } ?: return
        val id = instanceId ?: return
        if (vmManager.attachQemuSurface(id, target)) {
            vmManager.setQemuFps(id, displayFps)
            displayError = null
            return
        }
        val handle = resolveHandle() ?: return
        VineRuntime.stopRendering(handle)
        VineRuntime.attachSurface(handle, target)
        VineRuntime.setDisplayFps(handle, displayFps)
        displayError = if (VineRuntime.startRendering(handle)) null else "Guest framebuffer is unavailable."
    }

    fun onSurfaceDestroyed() {
        sendMultitouch(FloatArray(20) { -1f })
        surface = null
        val id = instanceId ?: return
        if (vmManager.attachQemuSurface(id, null)) return
        val handle = vmManager.getHandle(id) ?: return
        VineRuntime.stopRendering(handle)
        VineRuntime.detachSurface(handle)
        instanceHandle = 0L
    }

    fun setFps(fps: Int) {
        if (fps !in (if (isQemu) listOf(5, 15, 30) else listOf(30, 60, 120))) return
        displayFps = fps
        instanceId?.let { vmManager.setQemuFps(it, fps) }
        instanceId?.let(vmManager::getHandle)?.let { VineRuntime.setDisplayFps(it, fps) }
    }

    fun sendTouch(action: Int, x: Float, y: Float) {
        val id = instanceId ?: return
        vmManager.sendTouch(id, action, x, y)
    }

    fun sendMultitouch(coordinates: FloatArray) {
        val id = instanceId ?: return
        vmManager.sendMultitouch(id, coordinates)
    }

    fun sendBack() = sendAndroidKey(KeyEvent.KEYCODE_BACK)

    fun sendHome() = sendAndroidKey(KeyEvent.KEYCODE_HOME)

    fun sendRecents() = sendAndroidKey(KeyEvent.KEYCODE_APP_SWITCH)

    fun sendKey(keycode: Int, down: Boolean) {
        val id = instanceId ?: return
        vmManager.sendKey(id, keycode, down)
    }

    fun tapKey(keycode: Int) {
        sendKey(keycode, true)
        sendKey(keycode, false)
    }

    private fun sendAndroidKey(keycode: Int) = tapKey(keycode)

    private fun resolveHandle(): Long? {
        if (instanceHandle != 0L) return instanceHandle
        val id = instanceId ?: return null
        val fd = vmManager.getFramebufferFd(id)
        if (fd < 0) return null
        // getFramebufferFd() confirms a valid handle exists before we fetch and cache it via getHandle()
        instanceHandle = vmManager.getHandle(id) ?: return null
        return instanceHandle
    }
}
