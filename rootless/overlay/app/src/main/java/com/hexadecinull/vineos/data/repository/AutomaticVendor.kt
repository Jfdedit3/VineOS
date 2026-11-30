package com.hexadecinull.vineos.data.repository

import android.content.Context
import android.net.Uri
import android.os.StatFs
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Only accepts exact pinned OTA system archive hashes, never a guessed vendor. */
internal object AutomaticVendor {
    private const val MAX_SYSTEM = 16L * 1024 * 1024 * 1024
    private const val MAX_VENDOR = 1024L * 1024 * 1024
    private const val RESERVE = 256L * 1024 * 1024

    private suspend fun fingerprint(context: Context, uri: Uri, progress: (String) -> Unit): Pair<String, Long> {
        val digest = MessageDigest.getInstance("SHA-256")
        var count = 0L
        var last = 0L
        context.contentResolver.openInputStream(uri)?.buffered(256 * 1024)?.use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                count += n
                check(count <= MAX_SYSTEM) { "System file too large" }
                digest.update(buffer, 0, n)
                if (count - last >= 16L * 1024 * 1024) {
                    progress("Identifying system: " + count / 1048576 + " MiB")
                    last = count
                }
            }
        } ?: error("Cannot open system file")
        return digest.digest().joinToString("") { "%02x".format(it) } to count
    }

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.number(key: String) = getValue(key).jsonPrimitive.long

    suspend fun resolve(context: Context, http: OkHttpClient, system: Uri, version: String, api: Int,
                        progress: (String) -> Unit): Uri {
        progress("Identifying system archive")
        val (hash, size) = fingerprint(context, system, progress)
        val pairs = context.assets.open("vendor-pairs.json").bufferedReader().use {
            Json.parseToJsonElement(it.readText()).jsonArray
        }
        val pair = pairs.map { it.jsonObject }.firstOrNull {
            it.string("systemSha") == hash && it.number("systemSize") == size &&
                it.string("version") == version && it.number("api") == api.toLong()
        } ?: error("No verified matching vendor for this system/version. Select the original ARM64 Waydroid system ZIP and correct Android version, or import both images manually.")
        val expected = pair.string("vendorSha")
        val expectedSize = pair.number("vendorSize")
        check(Regex("[0-9a-f]{64}").matches(expected) && expectedSize in 1..MAX_VENDOR)
        val url = pair.string("vendorUrl")
        check(url.startsWith("https://sourceforge.net/projects/waydroid/files/images/") ||
              url.startsWith("https://sourceforge.net/projects/waydroid-atv/files/images/"))
        val direct = url.replace("https://sourceforge.net/projects/", "https://downloads.sourceforge.net/project/")
            .replace("/files/images/", "/images/").removeSuffix("/download")
        val dir = File(context.filesDir, "vendor-cache").also { check(it.isDirectory || it.mkdirs()) }
        val dest = File(dir, "$expected.zip")
        val temp = File(dir, "$expected.part")
        if (dest.isFile && dest.length() == expectedSize &&
            fingerprint(context, Uri.fromFile(dest), progress).first == expected) {
            progress("Using verified cached vendor")
            return Uri.fromFile(dest)
        }
        dest.delete()
        check(StatFs(dir.path).availableBytes > expectedSize + RESERVE) { "Not enough free storage for vendor" }
        val client = http.newBuilder().callTimeout(10, TimeUnit.MINUTES)
            .readTimeout(45, TimeUnit.SECONDS).build()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val request = Request.Builder().url(direct).build()
            var count = 0L
            var last = 0L
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Vendor download HTTP " + response.code }
                response.body.byteStream().use { input ->
                    temp.outputStream().buffered(256 * 1024).use { output ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            count += n
                            check(count <= expectedSize) { "Vendor size mismatch" }
                            digest.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                            if (count - last >= 1024L * 1024) {
                                progress("Downloading matching vendor: " + count * 100 / expectedSize + "%")
                                last = count
                            }
                        }
                    }
                }
            }
            check(count == expectedSize && digest.digest().joinToString("") { "%02x".format(it) } == expected) {
                "Vendor SHA-256 or size mismatch"
            }
            check(temp.renameTo(dest)) { "Cannot save vendor" }
            return Uri.fromFile(dest)
        } finally {
            temp.delete()
        }
    }
}
