package com.hexadecinull.vineos.domain

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.view.KeyEvent
import android.view.Surface
import com.hexadecinull.vineos.data.models.VMInstance
import java.io.File

internal class EmbeddedQemu(private val context: Context, private val instance: VMInstance) {
    private val directory = File(instance.storagePath)
    private val socketFile = File(context.cacheDir, "q-${instance.id.take(12)}")
    private val log = File(directory, "qemu.log")
    private val guestLog = File(directory, "serial.log")
    private val cores = QemuBootConfig.cores(instance.cpuCores, Runtime.getRuntime().availableProcessors())

    @Volatile private var process: Process? = null

    @Volatile private var client: QemuRfb? = null

    @Volatile var stopping = false
        private set

    @Volatile var surface: Surface? = null

    @Volatile var fps = 30

    @Volatile var stage = "Preparing QEMU"
        private set

    fun run(onReady: () -> Unit) {
        check(!stopping) { "Instance stopped" }
        stage = "Checking native engine and firmware"
        val libraries = File(context.applicationInfo.nativeLibraryDir)
        val binary = File(libraries, "libqemu_system_aarch64.so")
        check(binary.isFile && binary.canExecute()) { "ARM64 QEMU is missing from this APK" }
        val firmwareDir = File(context.filesDir, "qemu-firmware")
        synchronized(firmwareLock) { copyAssets("qemu", firmwareDir) }
        val firmware = firmwareDir.walkTopDown().firstOrNull { it.name == "edk2-aarch64-code.fd" && it.isFile }
        checkNotNull(firmware) { "ARM64 UEFI firmware is missing" }
        stage = "Checking EFI variable disk format"
        val efiFormat = QemuEfi.flashFormat(File(directory, "efi_vars.fd"))
        socketFile.delete()
        val command = listOf(
            binary.absolutePath, "-L", firmware.parentFile!!.absolutePath,
            "-machine", "virt", "-cpu", "max,pauth-impdef=on", "-accel", "tcg,thread=multi,tb-size=128",
            "-m", instance.ramMb.coerceIn(1024, 4096).toString(),
            "-smp", cores.toString(),
            "-drive", "if=pflash,unit=0,file=${firmware.absolutePath},format=raw,readonly=on",
            "-drive", "if=pflash,unit=1,file=efi_vars.fd,format=$efiFormat",
            "-device", "virtio-blk-pci,drive=vda,bootindex=0",
            "-drive", "file=vda.qcow2,if=none,id=vda,format=qcow2",
            "-device", "virtio-blk-pci,drive=vdb,bootindex=1",
            "-drive", "file=vdb.qcow2,if=none,id=vdb,format=qcow2",
            "-device", "virtio-gpu-pci", "-device", "qemu-xhci,id=usb-bus",
            "-device", "usb-tablet,bus=usb-bus.0", "-device", "usb-kbd,bus=usb-bus.0",
            "-device", "usb-mouse,bus=usb-bus.0", "-device", "virtio-serial",
            "-device", "virtio-rng-pci", "-device", "virtio-net-pci,netdev=net0",
            "-netdev", "user,id=net0", "-display", "none", "-vnc", "unix:${socketFile.absolutePath}",
            "-monitor", "none", "-serial", "file:serial.log",
        )
        val builder = ProcessBuilder(command).directory(directory).redirectErrorStream(true).redirectOutput(log)
        builder.environment()["LD_LIBRARY_PATH"] = libraries.absolutePath
        builder.environment()["HOME"] = directory.absolutePath
        builder.environment()["TMPDIR"] = context.cacheDir.absolutePath
        stage = "Starting QEMU process"
        check(!stopping) { "Instance stopped" }
        val running = builder.start()
        process = running
        stage = "Waiting for display socket"
        try {
            var connection: LocalSocket? = null
            repeat(300) {
                if (connection == null && !stopping) {
                    check(running.isAlive) { "QEMU exited: ${running.exitValue()}" }
                    val candidate = LocalSocket()
                    try {
                        candidate.connect(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
                        connection = candidate
                    } catch (_: Exception) {
                        candidate.close()
                        Thread.sleep(100)
                    }
                }
            }
            check(!stopping) { "Instance stopped" }
            val socket = checkNotNull(connection) { "QEMU display socket did not start" }
            socket.soTimeout = 15000
            val display = QemuRfb(socket, { surface }, { fps })
            client = display
            stage = "Connecting guest display"
            display.run(onReady) { stage = it }
            if (!stopping) {
                if (!running.isAlive && running.exitValue() == 0) return
                error("QEMU display disconnected")
            }
        } finally {
            releaseProcess()
            socketFile.delete()
        }
    }

    fun touch(coordinates: FloatArray) {
        client?.touch(coordinates)
    }

    fun key(keycode: Int, down: Boolean) {
        val symbol = when (keycode) {
            KeyEvent.KEYCODE_BACK -> 0xff1b
            KeyEvent.KEYCODE_HOME -> 0xff50
            KeyEvent.KEYCODE_APP_SWITCH -> 0xff09
            else -> return
        }
        client?.key(symbol, down)
    }

    fun stop() {
        stopping = true
        releaseProcess()
    }

    private fun releaseProcess() {
        client?.close()
        process?.let {
            if (it.isAlive) it.destroy()
        }
    }

    fun diagnostics(): String = buildString {
        appendLine("Stage: $stage")
        appendLine("QEMU process alive: ${process?.isAlive == true}")
        appendLine("Guest RAM: ${instance.ramMb.coerceIn(1024, 4096)} MiB; configured cores: ${instance.cpuCores}; actual vCPUs: $cores")
        appendLine("QEMU output:")
        appendLine(tail(log))
        val recent = tail(guestLog, 256 * 1024)
        appendLine("Guest boot failure clues (last 256 KiB):")
        appendLine(QemuBootConfig.failureClues(recent))
        appendLine("Guest serial output:")
        append(recent.takeLast(12000))
    }

    private fun tail(file: File, maxBytes: Int = 8192): String {
        if (!file.isFile) return "(not available)"
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { input ->
                val size = input.length().coerceAtMost(maxBytes.toLong()).toInt()
                input.seek(input.length() - size)
                val bytes = ByteArray(size)
                input.readFully(bytes)
                String(bytes, Charsets.UTF_8)
            }
        }.getOrDefault("(log unavailable)")
    }

    private companion object {
        val firmwareLock = Any()
    }

    private fun copyAssets(path: String, destination: File) {
        val entries = context.assets.list(path).orEmpty()
        if (entries.isNotEmpty()) {
            destination.mkdirs()
            for (entry in entries) copyAssets("$path/$entry", File(destination, entry))
        } else if (!destination.isFile) {
            destination.parentFile?.mkdirs()
            val partial = File(destination.parentFile, "${destination.name}.part")
            context.assets.open(path).use { input ->
                partial.outputStream().use { input.copyTo(it) }
            }
            check(partial.renameTo(destination)) { "Failed to copy QEMU firmware" }
        }
    }
}
