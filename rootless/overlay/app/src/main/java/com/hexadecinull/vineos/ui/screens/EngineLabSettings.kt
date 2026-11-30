package com.hexadecinull.vineos.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private data class ExternalEngine(
    val name: String,
    val packageName: String,
    val description: String,
    val officialUrl: String,
)

private val externalEngines = listOf(
    ExternalEngine(
        "Twoyi", "io.twoyi",
        "Android 8.1 · open-source app, discontinued. ROM not fully open-source. Android 16 host compatibility is unverified.",
        "https://github.com/twoyi/twoyi/releases/tag/0.5.4",
    ),
    ExternalEngine(
        "VMOS", "com.vmos.virtual",
        "Proprietary Android-on-Android runtime. External comparison only.",
        "https://play.google.com/store/apps/details?id=com.vmos.virtual",
    ),
    ExternalEngine(
        "Virtual Master", "com.clone.android.dual.space",
        "Proprietary Android-on-Android runtime. External comparison only.",
        "https://play.google.com/store/apps/details?id=com.clone.android.dual.space",
    ),
)

@Composable
fun EngineLabSettings() {
    val context = LocalContext.current
    var feedback by remember { mutableStateOf<String?>(null) }
    SettingsSection(title = "Virtualization engines") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Waydroid / Wayondroid", style = MaterialTheme.typography.titleMedium)
            Text("Default · Built into VineOS. All existing instances continue to use this engine.",
                style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text("Experimental engine lab", style = MaterialTheme.typography.titleMedium)
            Text("Test independent Android runtimes. They require their own installation and ROMs. They do not open or modify VineOS instances. Compatibility is not guaranteed. Stop your VineOS guest before running another runtime.",
                style = MaterialTheme.typography.bodySmall)
            externalEngines.forEach { engine ->
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(engine.name, style = MaterialTheme.typography.titleMedium)
                        Text(engine.description, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                feedback = runCatching {
                                    val launch = context.packageManager.getLaunchIntentForPackage(engine.packageName)
                                    if (launch == null) {
                                        "${engine.name} is not installed or has no launcher. Use Official download."
                                    } else {
                                        context.startActivity(launch)
                                        null
                                    }
                                }.getOrElse { "Could not open ${engine.name}: ${it.javaClass.simpleName}" }
                            }) { Text("Open installed") }
                            TextButton(onClick = {
                                feedback = runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(engine.officialUrl)))
                                    null
                                }.getOrElse { "Could not open official download." }
                            }) { Text("Official download") }
                        }
                    }
                }
            }
            feedback?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
