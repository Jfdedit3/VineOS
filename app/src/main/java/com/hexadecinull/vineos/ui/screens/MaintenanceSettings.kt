package com.hexadecinull.vineos.ui.screens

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
    var release by remember { mutableStateOf<Maintenance.Release?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf("Checking GitHub releases…") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var diagnosticStatus by remember { mutableStateOf("") }
    suspend fun check() {
        busy = true
        try {
            release = Maintenance.checkUpdate()
            status = release?.let { "Release available: ${it.tag}" } ?: "No matching newer release found"
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            status = e.message ?: "Could not check updates"
        } finally {
            busy = false
        }
    }
    LaunchedEffect(Unit) { check() }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            scope.launch {
                diagnosticStatus = "Exporting…"
                try {
                    Maintenance.exportDiagnostics(context, uri)
                    diagnosticStatus = "Diagnostics exported"
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    diagnosticStatus = e.message ?: "Export failed"
                }
            }
        }
    }
    SettingsSection(title = "Updates") {
        Column(Modifier.padding(16.dp)) {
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
                                apk = Maintenance.downloadUpdate(context, available) { progress = it }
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
    SettingsSection(title = "Diagnostics") {
        Column(Modifier.padding(16.dp)) {
            Text(remember(context) { Maintenance.hostReport(context) })
            Text("ZIP includes device information and app logs. Review before sharing.")
            Button(onClick = { export.launch("vineos-diagnostics.zip") }) { Text("Export diagnostic ZIP") }
            if (diagnosticStatus.isNotBlank()) Text(diagnosticStatus)
        }
    }
}
