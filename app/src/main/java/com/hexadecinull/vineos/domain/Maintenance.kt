package com.hexadecinull.vineos.domain

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.FileProvider
import com.hexadecinull.vineos.BuildConfig
import com.hexadecinull.vineos.native.VineRuntime
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

internal object Maintenance {
    private val client = OkHttpClient()
    private const val API = "https://api.github.com/repos/Jfdedit3/VineOS/releases?per_page=10"
    private const val MAX_APK_SIZE = 512L * 1024 * 1024

    data class Release(val tag: String, val url: String, val size: Long)

    suspend fun checkUpdate(): Release? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(API).header("Accept", "application/vnd.github+json").build()
        val releases = client.newCall(request).execute().use {
            check(it.isSuccessful) { "GitHub HTTP ${it.code}" }
            JSONArray(it.body.string())
        }
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            if (release.optBoolean("draft")) continue
            val tag = release.getString("tag_name")
            val assets = release.getJSONArray("assets")
            for (j in 0 until assets.length()) {
                val asset = assets.getJSONObject(j)
                val name = asset.getString("name")
                val debug = name.endsWith("-debug.apk")
                if (!name.startsWith("VineOS-") || !name.endsWith(".apk") || debug != BuildConfig.DEBUG) continue
                if (tag.removePrefix("v") == BuildConfig.VERSION_NAME.removeSuffix("-debug")) return@withContext null
                val url = asset.getString("browser_download_url")
                if (!url.startsWith("https://github.com/Jfdedit3/VineOS/releases/download/")) continue
                return@withContext Release(tag, url, asset.optLong("size"))
            }
        }
        null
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
                check(total <= MAX_APK_SIZE) { "APK too large" }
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

    fun hostReport(context: Context): String = buildString {
        val pm = context.packageManager
        val activity = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        appendLine("VineOS ${BuildConfig.VERSION_NAME}")
        appendLine("Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("Kernel: ${System.getProperty("os.version")}")
        appendLine("CPU cores: ${Runtime.getRuntime().availableProcessors()}")
        appendLine("OpenGL ES: ${activity.deviceConfigurationInfo.glEsVersion}")
        appendLine("Vulkan advertised: ${pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)}")
        appendLine("KVM device accessible: ${File("/dev/kvm").canRead() && File("/dev/kvm").canWrite()}")
        appendLine("Uinput device accessible: ${File("/dev/uinput").canWrite()}")
        appendLine("Loop-control accessible: ${File("/dev/loop-control").canWrite()}")
        appendLine("Free storage bytes: ${context.filesDir.usableSpace}")
        appendLine("Host feature detection is not proof of guest acceleration or boot support.")
    }

    suspend fun exportDiagnostics(context: Context, uri: Uri, extra: String = "") = withContext(Dispatchers.IO) {
        val namespace = runCatching { VineRuntime.probeHostNamespaces() }.getOrElse { "Probe unavailable: ${it.message}" }
        val report = hostReport(context) + "\nNamespace probe: $namespace\n" + extra
        val logs = runCatching {
            val process = ProcessBuilder("logcat", "-d", "--pid=${Process.myPid()}", "-t", "500")
                .redirectErrorStream(true).start()
            try {
                process.inputStream.bufferedReader().use { it.readText().take(512_000) }
            } finally {
                process.destroy()
            }
        }.getOrElse { "Logcat unavailable: ${it.message}" }
        val stream = requireNotNull(context.contentResolver.openOutputStream(uri, "wt"))
        ZipOutputStream(stream).use { zip ->
            for ((name, value) in listOf("host.txt" to report, "app-logcat.txt" to logs)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
