package com.hexadecinull.vineos.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hexadecinull.vineos.domain.BootLogSource
import com.hexadecinull.vineos.ui.viewmodel.VMDisplayViewModel
import kotlinx.coroutines.delay

@Composable
internal fun BootConsole(
    instanceId: String,
    vm: VMDisplayViewModel,
    onHide: () -> Unit,
    onLeave: () -> Unit,
) {
    var source by remember(instanceId) { mutableStateOf(BootLogSource.ENGINE) }
    var paused by remember(instanceId) { mutableStateOf(false) }
    var follow by remember(instanceId) { mutableStateOf(true) }
    var logs by remember(instanceId, source) { mutableStateOf("") }
    val scroll = rememberScrollState()
    val context = LocalContext.current
    LaunchedEffect(instanceId, source, paused, vm.status) {
        if (!paused) {
            do {
                logs = vm.readBootConsole(instanceId, source)
                if (vm.isActive) delay(1000)
            } while (vm.isActive)
        }
    }
    LaunchedEffect(scroll.maxValue, follow) {
        if (follow && scroll.maxValue != Int.MAX_VALUE) scroll.scrollTo(scroll.maxValue)
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF101416))
            .windowInsetsPadding(WindowInsets.displayCutout).padding(10.dp),
    ) {
        Text("Live boot console", color = Color.White, style = MaterialTheme.typography.titleMedium)
        Text(vm.instanceName.ifBlank { "Android" } + " · " + vm.status.name,
            color = Color(0xFF9FD3AC), style = MaterialTheme.typography.bodySmall)
        vm.errorText?.let { Text(it, color = Color(0xFFFFB4AB), style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            BootLogSource.entries.forEach { item ->
                TextButton(onClick = { source = item; paused = false }) {
                    Text(if (source == item) "[" + item.label + "]" else item.label, color = Color.White)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { paused = !paused }) { Text(if (paused) "Resume" else "Pause") }
            TextButton(onClick = { follow = !follow }) { Text(if (follow) "Follow: on" else "Follow: off") }
            TextButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("VineOS boot log", logs))
            }, enabled = logs.isNotBlank()) { Text("Copy") }
        }
        HorizontalDivider()
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(vertical = 8.dp)) {
            SelectionContainer {
                Text(
                    logs.ifBlank {
                        if (vm.isActive) "Waiting for " + source.label + " logs…"
                        else "No " + source.label + " logs available."
                    },
                    color = Color(0xFFC7E9CD),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                )
            }
        }
        Text(if (paused) "Display paused · guest continues" else "Live · refresh every second · recent log entries",
            color = Color.LightGray, fontSize = 10.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onHide) { Text("Android screen") }
            if (vm.isActive) {
                TextButton(onClick = vm::stopInstance) { Text("Stop") }
            }
            TextButton(onClick = onLeave) { Text("Back") }
        }
    }
}
