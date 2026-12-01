package com.hexadecinull.vineos.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hexadecinull.vineos.domain.Maintenance
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun MaintenanceSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("update_channel", 0) }
    var channel by remember { mutableStateOf(
        runCatching { Maintenance.Channel.valueOf(prefs.getString("channel", "") ?: "") }
            .getOrElse { if (com.hexadecinull.vineos.BuildConfig.VERSION_NAME.endsWith("-ananbox-experimental"))
                Maintenance.Channel.EXPERIMENTAL else Maintenance.Channel.ROOTLESS }
    ) }
    var build by remember { mutableStateOf<Maintenance.BuildArtifact?>(null) }
    var release by remember { mutableStateOf<Maintenance.Release?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf("Checking GitHub releases…") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val selected = build
        if (uri != null && selected != null && !busy) {
            scope.launch {
                busy = true
                try {
                    apk = Maintenance.importBuild(context, uri, selected)
                    status = "APK verified. Ready to install."
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    status = e.message ?: "Import failed"
                } finally { busy = false }
            }
        }
    }
    suspend fun check() {
        busy = true
        try {
            release = null
            build = null
            apk = null
            var releaseError: String? = null
            if (channel == Maintenance.Channel.ROOTLESS) {
                try { release = Maintenance.checkUpdate() }
                catch (e: Exception) {
                    if (e is CancellationException) throw e
                    releaseError = e.message
                }
            }
            if (release == null) {
                build = Maintenance.checkBuild(channel)
            }
            status = release?.let { "Release available: " + it.tag }
                ?: build?.let { "Build available: " + it.version + " (code " + it.code + ")" }
                ?: (releaseError?.let { "Release check failed: " + it + ". No newer Actions build found." }
                    ?: "No matching newer build found")
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            status = e.message ?: "Could not check updates"
        } finally {
            busy = false
        }
    }
    LaunchedEffect(channel) { check() }
    SettingsSection(title = "Updates") {
        Column(Modifier.padding(16.dp)) {
            Text("Installed: ${com.hexadecinull.vineos.BuildConfig.VERSION_NAME}")
            Text("Update channel: " + channel.title)
            for (choice in Maintenance.Channel.entries) {
                Button(enabled = !busy && choice != channel, onClick = {
                    release = null
                    build = null
                    apk = null
                    channel = choice
                    prefs.edit().putString("channel", choice.name).apply()
                }) { Text(choice.title) }
            }
            Text(status)
            Button(onClick = { scope.launch { check() } }, enabled = !busy) { Text("Check for updates") }
            val available = release
            if (available != null && apk == null) {
                Button(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            progress = 0f
                            try {
                                apk = Maintenance.downloadUpdate(context, available) { value ->
                                    scope.launch { progress = value }
                                }
                                status = "APK verified. Ready to install."
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                status = e.message ?: "Download failed"
                            } finally {
                                busy = false
                                progress = null
                            }
                        }
                    },
                ) { Text("Download update") }
            }
            val artifact = build
            if (artifact != null && apk == null) {
                Text("GitHub Actions build. GitHub may ask you to sign in. Download the ZIP, then import it here; no manual extraction needed.")
                Button(enabled = !busy, onClick = {
                    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(artifact.url))) }
                    catch (e: Exception) { status = e.message ?: "Cannot open GitHub" }
                }) { Text("Download build from GitHub") }
                Button(enabled = !busy, onClick = {
                    picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/vnd.android.package-archive", "application/octet-stream", "*/*"))
                }) { Text("Import downloaded ZIP / APK") }
            }
            progress?.let { value ->
                LinearProgressIndicator(progress = { value }, modifier = Modifier.fillMaxWidth())
                Text("${(value * 100).toInt()}%")
            }
            apk?.let { file ->
                Button(onClick = {
                    try {
                        if (!Maintenance.install(context, file)) status = "Allow installs from VineOS, then tap Install again."
                    } catch (e: Exception) {
                        status = e.message ?: "Installer unavailable"
                    }
                }) { Text("Install verified APK") }
            }
        }
    }
}
