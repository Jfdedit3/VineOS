package com.hexadecinull.vineos.data.repository

import android.content.Context
import android.net.Uri
import android.os.StatFs
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal object LocalImageImporter {
    private const val LIMIT = 16L * 1024 * 1024 * 1024
    private const val RESERVE = 256L * 1024 * 1024
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun openImage(context: Context, uri: Uri, expected: String): InputStream {
        val raw = BufferedInputStream(context.contentResolver.openInputStream(uri)
            ?: error("Cannot open $expected"))
        try {
            raw.mark(4)
            val a = raw.read()
            val b = raw.read()
            raw.reset()
            if (a != 0x50 || b != 0x4b) return raw
            val zip = ZipInputStream(raw)
            var entry = zip.nextEntry
            while (entry != null && entry.isDirectory) entry = zip.nextEntry
            check(entry != null && entry.name.substringAfterLast('/') == expected) {
                "ZIP must contain $expected as its first file"
            }
            return zip
        } catch (e: Exception) {
            raw.close()
            throw e
        }
    }

    suspend fun pack(context: Context, system: Uri, vendor: Uri, name: String,
                     version: String, api: Int, dest: File, progress: (String) -> Unit) {
        val hashes = linkedMapOf<String, String>()
        ZipOutputStream(dest.outputStream().buffered(256 * 1024)).use { output ->
            output.setLevel(1)
            for ((filename, uri) in listOf("system.img" to system, "vendor.img" to vendor)) {
                currentCoroutineContext().ensureActive()
                progress("Checking $filename")
                openImage(context, uri, filename).use { input ->
                    val head = ByteArray(1082)
                    var offset = 0
                    while (offset < head.size) {
                        val n = input.read(head, offset, head.size - offset)
                        check(n > 0) { "$filename is too short" }
                        offset += n
                    }
                    check((head[1080].toInt() and 255) == 0x53 && (head[1081].toInt() and 255) == 0xef) {
                        "$filename must be a raw ext4 image (not sparse, EROFS, ISO or recovery ROM)"
                    }
                    val digest = MessageDigest.getInstance("SHA-256")
                    output.putNextEntry(ZipEntry(filename))
                    output.write(head)
                    digest.update(head)
                    var count = head.size.toLong()
                    var last = 0L
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        check(count <= LIMIT) { "$filename exceeds 16 GiB" }
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        if (count - last >= 4L * 1024 * 1024) {
                            check(StatFs(dest.parentFile!!.path).availableBytes > RESERVE) { "Not enough free storage" }
                            progress("Importing $filename: " + (count / 1048576) + " MiB")
                            last = count
                        }
                    }
                    output.closeEntry()
                    hashes[filename] = hex(digest.digest())
                }
            }
            val manifest = buildJsonObject {
                put("kind", "waydroid")
                put("displayName", name)
                put("androidVersion", version)
                put("apiLevel", api)
                put("description", "User imported ARM64 Waydroid images; compatibility unverified")
                put("supportedAbis", buildJsonArray { add(JsonPrimitive("arm64-v8a")) })
                put("has32BitSupport", false)
                put("sha256", buildJsonObject { hashes.forEach { (key, value) -> put(key, value) } })
            }
            output.putNextEntry(ZipEntry("manifest.json"))
            output.write(manifest.toString().toByteArray(Charsets.UTF_8))
            output.closeEntry()
        }
        progress("Verifying imported ROM")
    }
}
