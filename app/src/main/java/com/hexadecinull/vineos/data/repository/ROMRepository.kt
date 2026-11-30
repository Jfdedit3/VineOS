package com.hexadecinull.vineos.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.hexadecinull.vineos.data.models.DownloadProgress
import com.hexadecinull.vineos.data.models.ROMDownloadState
import com.hexadecinull.vineos.data.models.ROMImage
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Singleton
class ROMRepository @Inject constructor(@ApplicationContext private val context: Context, private val httpClient: OkHttpClient) {
    private val romsDir = File(context.filesDir, "roms").also { it.mkdirs() }
    private val localRomsFile = File(romsDir, "local_roms.json")
    private val downloadLock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private val _manifestRoms = MutableStateFlow<List<ROMImage>>(emptyList())
    private val _localRoms = MutableStateFlow(loadLocalRoms())
    val roms: Flow<List<ROMImage>> = combine(_manifestRoms, _localRoms) { manifest, local -> manifest + local }

    private val _downloadProgress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val downloadProgress: Flow<Map<String, DownloadProgress>> = _downloadProgress.asStateFlow()

    suspend fun fetchManifest(): Result<List<ROMImage>> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(MANIFEST_URL).header("Cache-Control", "no-cache").build()
            val body = httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("HTTP ${response.code}")
                response.body.string()
            }
            val manifest = json.decodeFromString<ROMManifest>(body)
            val enriched = manifest.roms.filter { rom ->
                isSafeRomId(rom.id) &&
                    rom.downloadUrl.startsWith("https://") &&
                    rom.sha256.matches(Regex("[a-fA-F0-9]{64}")) &&
                    (rom.sizeBytes > 0 || (rom.backend == "qemu-iso" && rom.sizeBytes == 0L)) &&
                    rom.backend in listOf("container", "qemu-termux", "qemu-iso")
            }.distinctBy { it.id }.map { rom ->
                val localFile = File(romsDir, "${rom.id}.vrom")
                val verified = localFile.exists() && verifyFile(localFile, rom.sha256)
                rom.copy(
                    sizeBytes = if (verified) localFile.length() else rom.sizeBytes,
                    localPath = if (verified) localFile.absolutePath else null,
                    isDownloaded = verified,
                    downloadState = when {
                        verified -> ROMDownloadState.READY
                        localFile.exists() -> ROMDownloadState.CORRUPTED
                        else -> ROMDownloadState.NOT_DOWNLOADED
                    },
                )
            }
            _manifestRoms.value = enriched
            enriched
        }
    }

    suspend fun download(rom: ROMImage, onProgress: (DownloadProgress) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        downloadLock.withLock {
            try {
                require(isSafeRomId(rom.id)) { "Invalid ROM ID" }
                require(rom.downloadUrl.startsWith("https://") && rom.sha256.matches(Regex("[a-fA-F0-9]{64}"))) {
                    "ROM requires HTTPS and a valid SHA-256"
                }
                val dest = File(romsDir, "${rom.id}.vrom")
                val partial = File(romsDir, "${rom.id}.${rom.sha256.lowercase()}.part")
                if (dest.exists() && verifyFile(dest, rom.sha256)) {
                    refreshROM(rom.id, dest)
                    updateProgress(rom.id, dest.length(), dest.length(), ROMDownloadState.READY)
                    return@withLock Result.success(dest)
                }
                if (rom.sizeBytes > 0 && partial.length() > rom.sizeBytes) partial.delete()
                val offset = partial.length()
                updateProgress(rom.id, offset, rom.sizeBytes, ROMDownloadState.DOWNLOADING)
                if (offset == 0L || offset != rom.sizeBytes) {
                    val request = Request.Builder().url(rom.downloadUrl).header("Accept-Encoding", "identity").apply {
                        if (offset > 0) header("Range", "bytes=$offset-")
                    }.build()
                    httpClient.newCall(request).execute().use { response ->
                        check(response.isSuccessful) { "HTTP ${response.code}" }
                        val append = response.code == 206
                        if (append) {
                            val range = response.header("Content-Range").orEmpty()
                            check(range.startsWith("bytes $offset-")) { "Invalid partial response" }
                        } else {
                            check(response.code == 200) { "Unexpected HTTP ${response.code}" }
                        }
                        val body = response.body
                        var downloaded = if (append) offset else 0L
                        val totalBytes = rom.sizeBytes.takeIf { it > 0 }
                            ?: body.contentLength().takeIf { it >= 0 }?.plus(downloaded) ?: 0L
                        FileOutputStream(partial, append).buffered(BUFFER_SIZE).use { out ->
                            body.byteStream().buffered(BUFFER_SIZE).use { input ->
                                val buf = ByteArray(BUFFER_SIZE)
                                var read: Int
                                while (input.read(buf).also { read = it } != -1) {
                                    currentCoroutineContext().ensureActive()
                                    downloaded += read
                                    check(totalBytes <= 0 || downloaded <= totalBytes) { "ROM exceeds declared size" }
                                    out.write(buf, 0, read)
                                    val progress = DownloadProgress(rom.id, downloaded, totalBytes, ROMDownloadState.DOWNLOADING)
                                    updateProgress(rom.id, downloaded, totalBytes, ROMDownloadState.DOWNLOADING)
                                    onProgress(progress)
                                }
                            }
                        }
                    }
                }
                if (rom.sizeBytes > 0) check(partial.length() == rom.sizeBytes) { "Incomplete download; retry to resume" }
                updateProgress(rom.id, partial.length(), partial.length(), ROMDownloadState.VERIFYING)
                if (!verifyFile(partial, rom.sha256)) {
                    partial.delete()
                    updateProgress(rom.id, 0L, rom.sizeBytes, ROMDownloadState.CORRUPTED)
                    error("SHA-256 verification failed for ${rom.id}")
                }
                check(partial.renameTo(dest)) { "Could not finalize ROM file" }
                updateProgress(rom.id, dest.length(), dest.length(), ROMDownloadState.READY)
                refreshROM(rom.id, dest)
                Result.success(dest)
            } catch (e: Exception) {
                if (_downloadProgress.value[rom.id]?.state != ROMDownloadState.CORRUPTED) {
                    updateProgress(rom.id, 0L, rom.sizeBytes, ROMDownloadState.NOT_DOWNLOADED)
                }
                if (e is CancellationException) throw e
                Result.failure(e)
            }
        }
    }

    suspend fun delete(rom: ROMImage) = withContext(Dispatchers.IO) {
        if (rom.isLocal) {
            rom.localPath?.let { File(it).delete() }
            _localRoms.value = _localRoms.value.filterNot { it.id == rom.id }
            saveLocalRoms()
        } else {
            File(romsDir, "${rom.id}.vrom").delete()
            refreshROM(rom.id, null)
        }
    }

    // Copies a picked .vrom into app storage, reads its embedded manifest.json for metadata, and registers it alongside the manifest-fetched ROMs
    suspend fun importLocalRom(sourceUri: Uri): Result<ROMImage> = withContext(Dispatchers.IO) {
        runCatching {
            val id = "local-${UUID.randomUUID()}"
            val dest = File(romsDir, "$id.vrom")

            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                dest.outputStream().buffered(BUFFER_SIZE).use { output -> input.copyTo(output, BUFFER_SIZE) }
            } ?: error("Could not open the selected file")

            val checksum = hashFile(dest)
            val known = _manifestRoms.value.find {
                (it.sizeBytes == 0L || it.sizeBytes == dest.length()) && it.sha256.equals(checksum, ignoreCase = true)
            }
            if (known != null) {
                val target = File(romsDir, "${known.id}.vrom")
                if (!dest.renameTo(target)) {
                    dest.delete()
                    error("Could not restore catalog ROM")
                }
                refreshROM(known.id, target)
                return@runCatching requireNotNull(getRom(known.id))
            }

            val fileName = context.contentResolver.query(sourceUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }.orEmpty()
            if (fileName.endsWith(".iso", ignoreCase = true)) {
                if (!isOpticalImage(dest) || !fileName.contains("arm64", ignoreCase = true)) {
                    dest.delete()
                    error("Select an ARM64 ISO with arm64 in its filename. x64 ISO images are not supported.")
                }
                val windows = fileName.startsWith("Win", ignoreCase = true) || fileName.contains("Windows", ignoreCase = true)
                val rom = ROMImage(
                    id = id,
                    displayName = if (windows) "Windows ARM64 (imported)" else fileName.removeSuffix(".iso"),
                    androidVersion = if (windows) "Windows" else "ARM64 ISO",
                    apiLevel = 0,
                    description = "User-supplied ARM64 installer. Architecture is inferred from the filename. Boot is experimental.",
                    downloadUrl = "",
                    sha256 = checksum,
                    sizeBytes = dest.length(),
                    supportedAbis = listOf("arm64-v8a"),
                    has32BitSupport = false,
                    releaseDate = "",
                    isLocal = true,
                    localPath = dest.absolutePath,
                    isDownloaded = true,
                    downloadState = ROMDownloadState.READY,
                    backend = if (windows) "qemu-windows" else "qemu-iso",
                )
                _localRoms.value = _localRoms.value + rom
                saveLocalRoms()
                return@runCatching rom
            }

            val entry = runCatching { readVromManifest(dest) }.getOrNull()
                ?: run {
                    dest.delete()
                    error("Not a valid .vrom file (missing or unreadable manifest.json)")
                }

            val rom = ROMImage(
                id = id,
                displayName = entry.displayName,
                androidVersion = entry.androidVersion,
                apiLevel = entry.apiLevel,
                description = "Imported from device storage",
                downloadUrl = "",
                sha256 = checksum,
                sizeBytes = dest.length(),
                supportedAbis = entry.supportedAbis,
                has32BitSupport = entry.has32BitSupport,
                releaseDate = entry.releaseDate,
                isLocal = true,
                localPath = dest.absolutePath,
                isDownloaded = true,
                downloadState = ROMDownloadState.READY,
            )

            _localRoms.value = _localRoms.value + rom
            saveLocalRoms()
            rom
        }
    }

    private fun isOpticalImage(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { input ->
            val signature = ByteArray(5)
            (16..31).any { sector ->
                val offset = sector * 2048L + 1
                if (offset + signature.size > input.length()) {
                    false
                } else {
                    input.seek(offset)
                    input.readFully(signature)
                    String(signature, Charsets.US_ASCII) in listOf("CD001", "NSR02", "NSR03")
                }
            }
        }
    }.getOrDefault(false)

    private fun readVromManifest(vromFile: File): VromManifestEntry {
        ZipFile(vromFile).use { zip ->
            val entry = zip.getEntry("manifest.json") ?: error("manifest.json not found in archive")
            val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
            return json.decodeFromString(text)
        }
    }

    private fun loadLocalRoms(): List<ROMImage> {
        if (!localRomsFile.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<ROMImage>>(localRomsFile.readText()) }.getOrDefault(emptyList())
    }

    private fun saveLocalRoms() {
        runCatching { localRomsFile.writeText(json.encodeToString(_localRoms.value)) }
    }

    fun getROMFile(romId: String): File? {
        if (!isSafeRomId(romId)) return null
        val f = File(romsDir, "$romId.vrom")
        return if (f.exists()) f else null
    }

    fun getRom(romId: String): ROMImage? = (_manifestRoms.value + _localRoms.value).find { it.id == romId }

    private fun isSafeRomId(id: String): Boolean = id.matches(Regex("[A-Za-z0-9_-]{1,128}"))

    private fun hashFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(BUFFER_SIZE).use { stream ->
            val buf = ByteArray(BUFFER_SIZE)
            var read: Int
            while (stream.read(buf).also { read = it } != -1) digest.update(buf, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verifyFile(file: File, expectedSha256: String): Boolean {
        if (!file.exists()) return false
        return hashFile(file).equals(expectedSha256, ignoreCase = true)
    }

    private fun updateProgress(romId: String, downloaded: Long, total: Long, state: ROMDownloadState) {
        _downloadProgress.value = _downloadProgress.value + (romId to DownloadProgress(romId, downloaded, total, state))
    }

    private fun refreshROM(romId: String, localFile: File?) {
        _manifestRoms.value = _manifestRoms.value.map { rom ->
            if (rom.id == romId) {
                rom.copy(
                    sizeBytes = localFile?.length() ?: rom.sizeBytes,
                    localPath = localFile?.absolutePath,
                    isDownloaded = localFile != null,
                    downloadState = if (localFile != null) ROMDownloadState.READY else ROMDownloadState.NOT_DOWNLOADED,
                )
            } else {
                rom
            }
        }
    }

    @Serializable
    private data class VromManifestEntry(
        val displayName: String,
        val androidVersion: String,
        val apiLevel: Int,
        val supportedAbis: List<String>,
        val has32BitSupport: Boolean = false,
        val releaseDate: String = "",
    )

    companion object {
        private const val MANIFEST_URL = "https://raw.githubusercontent.com/Jfdedit3/VineOS/main/roms/manifest.json"
        private const val BUFFER_SIZE = 256 * 1024
    }
}
