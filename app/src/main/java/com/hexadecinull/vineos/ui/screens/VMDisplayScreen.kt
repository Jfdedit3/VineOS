package com.hexadecinull.vineos.ui.screens

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Square
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.hexadecinull.vineos.ui.input.TouchSlots
import com.hexadecinull.vineos.ui.viewmodel.VMDisplayViewModel

@Composable
fun VMDisplayScreen(instanceId: String, onBack: () -> Unit, modifier: Modifier = Modifier, vm: VMDisplayViewModel = hiltViewModel()) {
    DisposableEffect(instanceId) {
        vm.attach(instanceId)
        onDispose { vm.detach() }
    }

    var showLogs by remember { mutableStateOf(false) }
    var showKeys by remember { mutableStateOf(true) }
    val clipboard = LocalClipboardManager.current
    if (showLogs) {
        AlertDialog(
            onDismissRequest = { showLogs = false },
            title = { Text("QEMU diagnostics") },
            text = { Text(vm.diagnostics, modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { vm.refreshLogs() }) { Text("Refresh") } },
            dismissButton = {
                TextButton(onClick = { clipboard.setText(AnnotatedString(vm.diagnostics)) }) { Text("Copy") }
            },
        )
    }

    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        GuestSurface(
            onSurfaceReady = { surface -> vm.onSurfaceReady(surface) },
            onSurfaceDestroyed = { vm.onSurfaceDestroyed() },
            onTouch = vm::sendMultitouch,
            onKey = { keycode, down ->
                if (vm.isQemu) {
                    vm.sendKey(keycode, down)
                    true
                } else {
                    false
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        Row(
            modifier = Modifier.align(Alignment.TopCenter).background(Color.Black.copy(alpha = 0.7f))
                .padding(horizontal = 8.dp),
        ) {
            TextButton(onClick = onBack) { Text("Exit", color = Color.White) }
            TextButton(onClick = {
                vm.refreshLogs()
                showLogs = true
            }) { Text("Logs", color = Color.White) }
            TextButton(onClick = vm::stop) { Text("Stop", color = Color.White) }
            if (vm.isQemu) {
                TextButton(onClick = {
                    val nextFps = when (vm.displayFps) {
                        5 -> 15
                        15 -> 30
                        else -> 5
                    }
                    vm.setFps(nextFps)
                }) { Text("${vm.displayFps} FPS", color = Color.White) }
            } else {
                for (fps in listOf(30, 60, 120)) {
                    FilterChip(
                        selected = vm.displayFps == fps,
                        onClick = { vm.setFps(fps) },
                        label = { Text("$fps FPS cap") },
                    )
                }
            }
        }
        vm.displayError?.let { message ->
            Column(modifier = Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(message, color = Color.White, modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
                TextButton(onClick = vm::retry) { Text("Retry") }
            }
        }
        if (vm.isQemu) {
            Text(
                vm.statusText,
                color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 60.dp)
                    .background(Color.Black.copy(alpha = 0.75f)).padding(4.dp),
            )
        }

        Column(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (vm.isQemu) {
                TextButton(
                    onClick = { showKeys = !showKeys },
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.85f), CircleShape),
                ) {
                    Text(if (showKeys) "Hide boot keys" else "Show boot keys", color = Color.White)
                }
                if (showKeys) {
                    BootKeys(onKey = vm::tapKey)
                } else {
                    NavBar(onBack = vm::sendBack, onHome = vm::sendHome, onRecents = vm::sendRecents)
                }
            } else {
                NavBar(onBack = vm::sendBack, onHome = vm::sendHome, onRecents = vm::sendRecents)
            }
        }

        // Booting overlay
        if (vm.isBooting && !vm.isQemu) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Starting instance… First boot may take several minutes.",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun GuestSurface(
    onSurfaceReady: (android.view.Surface) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onTouch: (FloatArray) -> Unit,
    onKey: (Int, Boolean) -> Boolean,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { context ->
            SurfaceView(context).apply {
                val touchSlots = TouchSlots()
                isFocusable = true
                isFocusableInTouchMode = true
                setOnKeyListener { _, keycode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
                        onKey(keycode, event.action == KeyEvent.ACTION_DOWN)
                    } else {
                        false
                    }
                }
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        onSurfaceReady(holder.surface)
                    }
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        onTouch(touchSlots.update(emptyList()))
                        onSurfaceDestroyed()
                    }
                })
                setOnTouchListener { view, event ->
                    val contacts = when (event.actionMasked) {
                        MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> emptyList()
                        MotionEvent.ACTION_DOWN,
                        MotionEvent.ACTION_POINTER_DOWN,
                        MotionEvent.ACTION_MOVE,
                        MotionEvent.ACTION_POINTER_UP,
                        -> {
                            val lifted = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
                            (0 until event.pointerCount).filter { it != lifted }.map { index ->
                                TouchSlots.Contact(
                                    event.getPointerId(index),
                                    event.getX(index) / view.width.coerceAtLeast(1),
                                    event.getY(index) / view.height.coerceAtLeast(1),
                                )
                            }
                        }
                        else -> return@setOnTouchListener true
                    }
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        view.requestFocus()
                        onTouch(touchSlots.update(emptyList()))
                    }
                    onTouch(touchSlots.update(contacts))
                    true
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun BootKeys(onKey: (Int) -> Unit) {
    Column(
        modifier = Modifier.background(Color.Black.copy(alpha = 0.85f), MaterialTheme.shapes.medium).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BootKey("←", KeyEvent.KEYCODE_DPAD_LEFT, onKey)
            BootKey("↑", KeyEvent.KEYCODE_DPAD_UP, onKey)
            BootKey("↓", KeyEvent.KEYCODE_DPAD_DOWN, onKey)
            BootKey("→", KeyEvent.KEYCODE_DPAD_RIGHT, onKey)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BootKey("Esc", KeyEvent.KEYCODE_ESCAPE, onKey)
            BootKey("Tab", KeyEvent.KEYCODE_TAB, onKey)
            BootKey("C", KeyEvent.KEYCODE_C, onKey)
            BootKey("E", KeyEvent.KEYCODE_E, onKey)
            BootKey("Enter ↵", KeyEvent.KEYCODE_ENTER, onKey)
        }
    }
}

@Composable
private fun BootKey(label: String, keycode: Int, onKey: (Int) -> Unit) {
    TextButton(onClick = { onKey(keycode) }) {
        Text(label, color = Color.White)
    }
}

@Composable
private fun NavBar(onBack: () -> Unit, onHome: () -> Unit, onRecents: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.5f), CircleShape)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FloatingActionButton(
            onClick = onBack,
            modifier = Modifier.size(44.dp),
            containerColor = Color.White.copy(alpha = 0.15f),
            contentColor = Color.White,
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Box(modifier = Modifier.size(16.dp))
        FloatingActionButton(
            onClick = onHome,
            modifier = Modifier.size(44.dp),
            containerColor = Color.White.copy(alpha = 0.15f),
            contentColor = Color.White,
        ) {
            Icon(Icons.Filled.Home, contentDescription = "Home")
        }
        Box(modifier = Modifier.size(16.dp))
        FloatingActionButton(
            onClick = onRecents,
            modifier = Modifier.size(44.dp),
            containerColor = Color.White.copy(alpha = 0.15f),
            contentColor = Color.White,
        ) {
            Icon(Icons.Filled.Square, contentDescription = "Recents")
        }
    }
}
