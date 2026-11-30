package com.hexadecinull.vineos.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hexadecinull.vineos.data.models.ROMImage
import com.hexadecinull.vineos.data.models.VMInstance
import com.hexadecinull.vineos.data.models.VMStatus
import com.hexadecinull.vineos.data.repository.AppPreferences
import com.hexadecinull.vineos.data.repository.InstanceRepository
import com.hexadecinull.vineos.data.repository.ROMRepository
import com.hexadecinull.vineos.domain.QemuDisks
import com.hexadecinull.vineos.domain.RomInstaller
import com.hexadecinull.vineos.native.VineRuntime
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class CreateInstanceState {
    data object Idle : CreateInstanceState()

    data object Creating : CreateInstanceState()

    data class Success(val instanceId: String) : CreateInstanceState()

    data class Error(val message: String) : CreateInstanceState()
}

@HiltViewModel
class CreateInstanceViewModel @Inject constructor(
    private val instanceRepo: InstanceRepository,
    private val romRepo: ROMRepository,
    private val prefs: AppPreferences,
) : ViewModel() {
    private val stateFlow = MutableStateFlow<CreateInstanceState>(CreateInstanceState.Idle)
    val state: StateFlow<CreateInstanceState> = stateFlow.asStateFlow()

    private val romFlow = MutableStateFlow<ROMImage?>(null)
    val rom: StateFlow<ROMImage?> = romFlow.asStateFlow()

    val instanceName = MutableStateFlow("")
    val selectedRamMb = MutableStateFlow(AppPreferences.DEFAULT_RAM_MB)
    val selectedStorageMb = MutableStateFlow(AppPreferences.DEFAULT_STORAGE_MB)
    val selectedCpuCores = MutableStateFlow(AppPreferences.DEFAULT_CPU_CORES)
    val selectedEmoji = MutableStateFlow("\uD83D\uDFE2")
    val selectedRoot = MutableStateFlow(false)

    val allowRootInstances: StateFlow<Boolean> = prefs.allowRootInstances
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val isFormValid: StateFlow<Boolean> = instanceName
        .map { it.isNotBlank() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        viewModelScope.launch {
            selectedRamMb.value = prefs.defaultRamMb.first()
            selectedStorageMb.value = prefs.defaultStorageMb.first()
            selectedCpuCores.value = prefs.defaultCpuCores.first()
        }
    }

    fun loadRom(romId: String) {
        romFlow.value = romRepo.getRom(romId)
        if (instanceName.value.isBlank()) {
            instanceName.value = romFlow.value?.displayName.orEmpty()
        }
    }

    fun createInstance() {
        val selectedRom = romFlow.value ?: return
        if (stateFlow.value is CreateInstanceState.Creating) return
        stateFlow.value = CreateInstanceState.Creating

        viewModelScope.launch {
            val name = instanceName.value.trim()
            val ram = selectedRamMb.value
            val storage = when (selectedRom.backend) {
                "qemu-windows" -> 65536
                "qemu-x86-iso" -> selectedStorageMb.value.coerceIn(8192, 16384)
                "qemu-iso" -> selectedStorageMb.value.coerceIn(32768, 65536)
                else -> selectedStorageMb.value
            }
            val cpuCores = selectedCpuCores.value
            val isRooted = selectedRom.backend == "container" && allowRootInstances.value && selectedRoot.value

            val instanceId = UUID.randomUUID().toString()
            var createdPath: String? = null
            val instancePath = try {
                withContext(Dispatchers.IO) {
                    val romPath = requireNotNull(selectedRom.localPath) { "Download a ROM first" }
                    val path = requireNotNull(VineRuntime.createInstance(instanceId, romPath, storage)) {
                        "Could not create instance storage"
                    }
                    createdPath = path
                    if (selectedRom.backend == "qemu-termux") {
                        QemuDisks.prepare(File(romPath), File(path))
                    } else if (selectedRom.backend in listOf("qemu-iso", "qemu-windows", "qemu-x86-iso")) {
                        QemuDisks.prepareIso(File(romPath), File(path), storage)
                        if (selectedRom.backend == "qemu-windows") {
                            File(path, "windows.flag").writeText("ARM64")
                        } else if (selectedRom.backend == "qemu-x86-iso") {
                            File(path, "x86.flag").writeText("x86")
                        }
                    } else {
                        RomInstaller.prepare(File(romPath), File(path))
                    }
                    path
                }
            } catch (e: Exception) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    createdPath?.let { File(it).deleteRecursively() }
                }
                if (e is CancellationException) throw e
                stateFlow.value = CreateInstanceState.Error(e.message ?: "Could not prepare ROM")
                return@launch
            }

            val instance = VMInstance(
                id = instanceId,
                name = name,
                romId = selectedRom.id,
                romVersion = selectedRom.androidVersion,
                storagePath = instancePath,
                status = VMStatus.STOPPED,
                ramMb = ram,
                cpuCores = cpuCores,
                storageMb = storage,
                androidVersionDisplay = selectedRom.displayName,
                isRooted = isRooted,
                iconEmoji = selectedEmoji.value,
            )
            instanceRepo.save(instance)
            stateFlow.value = CreateInstanceState.Success(instanceId)
        }
    }

    fun resetState() {
        stateFlow.value = CreateInstanceState.Idle
    }
}
