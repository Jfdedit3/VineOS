package com.hexadecinull.vineos.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hexadecinull.vineos.data.models.DownloadProgress
import com.hexadecinull.vineos.data.models.ROMImage
import com.hexadecinull.vineos.data.repository.ROMRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ROMsUiState(
    val roms: List<ROMImage> = emptyList(),
    val downloadProgress: Map<String, DownloadProgress> = emptyMap(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class ROMsViewModel @Inject constructor(private val romRepo: ROMRepository) : ViewModel() {
    private val _importError = MutableStateFlow<String?>(null)
    val importError: StateFlow<String?> = _importError.asStateFlow()

    private val loading = MutableStateFlow(true)
    private val catalogError = MutableStateFlow<String?>(null)
    private var refreshJob: Job? = null

    // No grace period on uiState: sources are already-cached hot flows, so a rebuild on resubscribe is cheap
    val uiState: StateFlow<ROMsUiState> = combine(
        romRepo.roms,
        romRepo.downloadProgress,
        loading,
        catalogError,
    ) { roms, progress, isLoading, error ->
        ROMsUiState(roms = roms, downloadProgress = progress, isLoading = isLoading, error = error)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(),
        initialValue = ROMsUiState(),
    )

    init {
        fetchManifest()
    }

    fun fetchManifest() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            loading.value = true
            catalogError.value = null
            try {
                romRepo.fetchManifest().getOrThrow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                catalogError.value = e.message ?: "Could not load ROM catalog"
            } finally {
                loading.value = false
            }
        }
    }

    fun download(rom: ROMImage) {
        viewModelScope.launch {
            romRepo.download(rom, onProgress = {}).onFailure { e ->
                if (e is CancellationException) throw e
                _importError.value = e.message ?: "ROM download failed"
            }
        }
    }

    fun delete(rom: ROMImage) {
        viewModelScope.launch {
            romRepo.delete(rom)
        }
    }

    fun importLocalRom(uri: Uri) {
        viewModelScope.launch {
            romRepo.importLocalRom(uri).onFailure { e ->
                _importError.value = e.message ?: "Could not import that file"
            }
        }
    }

    fun clearImportError() {
        _importError.value = null
    }
}
