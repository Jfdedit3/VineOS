package com.hexadecinull.vineos.domain

import android.content.Context
import android.net.Uri
import com.hexadecinull.vineos.data.models.VMInstance
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object DiskSnapshot {
    suspend fun export(context: Context, instance: VMInstance, target: Uri, stopped: () -> Boolean) = withContext(Dispatchers.IO) {
        check(stopped()) { "VM must be stopped" }
        val root = File(context.filesDir, "instances").canonicalFile
        val instanceDir = File(instance.storagePath).canonicalFile
        require(instanceDir.parentFile == root) { "Invalid instance directory" }
        val image = File(instanceDir, "rootfs.img").canonicalFile
        require(image.parentFile == instanceDir && image.isFile) { "Root filesystem not found" }
        require(instance.romId.matches(Regex("[A-Za-z0-9_-]{1,128}"))) { "Invalid ROM identifier" }
        val source = File(context.filesDir, "roms/${instance.romId}.vrom")
        val manifest = ZipFile(source).use { zip ->
            val entry = requireNotNull(zip.getEntry("manifest.json")) { "Original ROM manifest missing" }
            require(entry.size in 1L..65536L) { "Invalid ROM manifest size" }
            JSONObject(zip.getInputStream(entry).bufferedReader().use { it.readText() })
        }
        manifest.put("displayName", "${instance.name} (disk snapshot)")
        val expected = image.length()
        require(expected > 0) { "Empty disk image" }
        val output = requireNotNull(context.contentResolver.openOutputStream(target, "wt")) { "Cannot open export destination" }
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("rootfs.img"))
            image.inputStream().buffered(1024 * 1024).use { input ->
                val buffer = ByteArray(1024 * 1024)
                var written = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    check(stopped()) { "VM started during export" }
                    val n = input.read(buffer)
                    if (n < 0) break
                    zip.write(buffer, 0, n)
                    written += n
                    check(written <= expected) { "Disk changed during export" }
                }
                check(written == expected && image.length() == expected && stopped()) { "Disk changed during export" }
            }
            zip.closeEntry()
        }
    }
}
