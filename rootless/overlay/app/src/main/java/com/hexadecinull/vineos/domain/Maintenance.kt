package com.hexadecinull.vineos.domain

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.hexadecinull.vineos.BuildConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

internal object Maintenance {
    private val client = OkHttpClient()
    private const val API = "https://api.github.com/repos/Jfdedit3/VineOS/releases?per_page=100"
    private const val MAX_APK_SIZE = 512L * 1024 * 1024

    data class Release(val tag: String, val url: String, val size: Long, val digest: String, val version: Long)

    suspend fun checkUpdate(): Release? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(API).header("Accept", "application/vnd.github+json").build()
        val releases = client.newCall(request).execute().use {
            check(it.isSuccessful) { "GitHub HTTP ${it.code}" }
            JSONArray(it.body.string())
        }
        val tagPattern = Regex("""rootless-v(\d+)\.(\d+)\.(\d+)-[0-9a-f]{7,40}""")
        fun versionNumber(major: String, minor: String, patch: String): Long {
            val parts = listOf(major, minor, patch).map { it.toLongOrNull() ?: return -1 }
            if (parts.any { it !in 0..9999 }) return -1
            return parts[0] * 100000000 + parts[1] * 10000 + parts[2]
        }
        val installed = BuildConfig.VERSION_NAME.substringBefore("-").split(".")
        check(installed.size == 3) { "Invalid installed version" }
        val current = versionNumber(installed[0], installed[1], installed[2])
        var best: Release? = null
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft")) continue
            val tag = release.getString("tag_name")
            val match = tagPattern.matchEntire(tag) ?: continue
            val (major, minor, patch) = match.destructured
            val version = versionNumber(major, minor, patch)
            if (version <= current || version <= (best?.version ?: -1L)) continue
            val assets = release.getJSONArray("assets")
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                if (asset.optString("state") != "uploaded") continue
                if (asset.getString("name") != "VineRootless-$major.$minor.$patch-debug.apk") continue
                val url = asset.getString("browser_download_url")
                if (!url.startsWith("https://github.com/Jfdedit3/VineOS/releases/download/$tag/")) continue
                val size = asset.optLong("size")
                val digest = asset.optString("digest")
                if (size !in 1..MAX_APK_SIZE || !Regex("sha256:[0-9a-f]{64}").matches(digest)) continue
                best = Release(tag, url, size, digest.removePrefix("sha256:"), version)
            }
        }
        best
    }

    @Suppress("DEPRECATION")
    suspend fun downloadUpdate(context: Context, release: Release, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").also { it.mkdirs() }
        val partial = File(dir, "update.part.apk")
        val apk = File(dir, "update.apk")
        try {
            val request = Request.Builder().url(release.url).build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful && response.request.url.isHttps) { "APK download failed" }
                val body = response.body
                val total = body.contentLength().takeIf { it > 0 } ?: release.size
                check(total == release.size && total in 1..MAX_APK_SIZE) { "Invalid APK size" }
                var written = 0L
                var lastPercent = -1
                body.byteStream().use { input ->
                    partial.outputStream().buffered(256 * 1024).use { output ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            written += n
                            check(written <= MAX_APK_SIZE) { "APK too large" }
                            output.write(buf, 0, n)
                            if (total > 0) {
                                val percent = (written * 100 / total).toInt().coerceIn(0, 100)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    progress(percent / 100f)
                                }
                            }
                        }
                    }
                }
                check(total <= 0 || written == total) { "Incomplete APK" }
            }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            partial.inputStream().buffered().use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == release.digest) { "APK SHA-256 mismatch" }
            val pm = context.packageManager
            val flags = PackageManager.GET_SIGNATURES
            val installed = pm.getPackageInfo(context.packageName, flags)
            val candidate = requireNotNull(pm.getPackageArchiveInfo(partial.absolutePath, flags)) { "Invalid APK" }
            check(candidate.packageName == context.packageName) { "APK package does not match" }
            check(candidate.signatures?.isNotEmpty() == true && candidate.signatures!!.toSet() == installed.signatures?.toSet()) {
                "APK signature does not match installed app"
            }
            val currentCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
            val newCode = if (Build.VERSION.SDK_INT >= 28) candidate.longVersionCode else candidate.versionCode.toLong()
            check(newCode > currentCode) { "APK is not newer than installed version" }
            if (apk.exists()) check(apk.delete()) { "Cannot replace previous update" }
            check(partial.renameTo(apk)) { "Cannot finalize APK" }
            apk
        } finally {
            partial.delete()
        }
    }

    fun install(context: Context, apk: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
            )
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
        return true
    }

}
