package com.hexadecinull.vineos.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun LocalImageImportDialog(
    onDismiss: () -> Unit,
    onImport: (Uri, Uri, String, String, Int) -> Unit,
) {
    var system by remember { mutableStateOf<Uri?>(null) }
    var vendor by remember { mutableStateOf<Uri?>(null) }
    var name by remember { mutableStateOf("") }
    val versions = listOf("7.1.2" to 25, "8.1" to 27, "9" to 28, "10" to 29,
        "11" to 30, "12" to 31, "12L" to 32, "13" to 33, "14" to 34,
        "15" to 35, "16" to 36)
    var selected by remember { mutableStateOf(versions[7]) }
    var expanded by remember { mutableStateOf(false) }
    val sysPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { system = it ?: system }
    val venPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { vendor = it ?: vendor }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Android images") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Choose matching ARM64 Waydroid system and vendor images (.img or separate .zip files). No catalog download needed.")
                OutlinedTextField(value = name, onValueChange = { name = it.take(80) },
                    label = { Text("ROM name") }, singleLine = true)
                Box {
                    OutlinedButton(onClick = { expanded = true }) { Text("Android " + selected.first + " (API " + selected.second + ")") }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        versions.forEach { v ->
                            DropdownMenuItem(text = { Text("Android " + v.first) }, onClick = {
                                selected = v
                                expanded = false
                            })
                        }
                    }
                }
                OutlinedButton(onClick = { sysPicker.launch(arrayOf("*/*")) }) {
                    Text(if (system == null) "Select system.img / ZIP" else "System selected — change")
                }
                OutlinedButton(onClick = { venPicker.launch(arrayOf("*/*")) }) {
                    Text(if (vendor == null) "Select vendor.img / ZIP" else "Vendor selected — change")
                }
                Text("Raw ext4 only. Version and ARM64 architecture are declared by you; successful boot is not guaranteed. Phone recovery ROMs, ISO and GSI alone are not supported.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = system != null && vendor != null && system != vendor && name.isNotBlank(),
                onClick = { onImport(system!!, vendor!!, name.trim(), selected.first, selected.second); onDismiss() }) {
                Text("Import")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
