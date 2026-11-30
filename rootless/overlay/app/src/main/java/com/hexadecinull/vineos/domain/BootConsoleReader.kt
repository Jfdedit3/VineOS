package com.hexadecinull.vineos.domain

import java.io.File
import java.io.RandomAccessFile

enum class BootLogSource(val label: String) {
    ANDROID("Android"), KERNEL("Kernel"), ENGINE("Engine")
}

internal object BootConsoleReader {
    fun read(work: File, source: BootLogSource): String {
        val files = when (source) {
            BootLogSource.ANDROID -> listOf(
                "run/guest-boot.log.2", "run/guest-boot.log.1", "run/guest-boot.log",
                "logs/boot-logcat.log", "run/audio-hal.log",
                "run/camera-abi.log", "run/camera-state.log", "run/camera-boot.log.1",
                "run/camera-boot.log", "run/boot-status.log",
            )
            BootLogSource.KERNEL -> listOf("rootfs/dev/kmsg")
            BootLogSource.ENGINE -> listOf(
                "logs/prepare.log", "logs/init.log", "logs/binderd.log",
                "logs/vine_wl.log", "logs/vine_pulse.log", "logs/vine_kumquat.log",
            )
        }
        val limit = 48 * 1024 / files.size
        val root = runCatching { work.canonicalFile }.getOrNull() ?: return ""
        return buildString {
            for (relative in files) {
                val file = File(root, relative)
                val tail = runCatching {
                    if (file.canonicalFile != file || !file.isFile) return@runCatching ""
                    RandomAccessFile(file, "r").use { input ->
                        val length = input.length()
                        val size = length.coerceAtMost(limit.toLong()).toInt()
                        if (size == 0) return@use ""
                        input.seek(length - size)
                        val bytes = ByteArray(size)
                        val n = input.read(bytes)
                        if (n <= 0) "" else String(bytes, 0, n, Charsets.UTF_8)
                    }
                }.getOrDefault("")
                if (tail.isNotBlank()) {
                    appendLine("--- $relative")
                    appendLine(tail)
                }
            }
        }.trimEnd()
    }
}
