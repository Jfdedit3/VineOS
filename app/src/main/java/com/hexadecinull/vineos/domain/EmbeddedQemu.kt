package com.hexadecinull.vineos.domain

import android.content.Context
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.view.KeyEvent
import android.view.Surface
import com.hexadecinull.vineos.data.models.VMInstance
import java.io.File
import java.util.concurrent.TimeUnit

internal class EmbeddedQemu(private val context: Context, private val instance: VMInstance) {
    private val directory = File(instance.storagePath)
    private val socketFile = File(context.cacheDir, "q-${instance.id.take(12)}")
    private val log = File(directory, "qemu.log")
    private val accelerationLog = StringBuffer()
    private val startedAt = android.os.SystemClock.elapsedRealtime()

    @Volatile private var backend = "Not initialized"
    private val guestLog = File(directory, "serial.log")
    private val cores = QemuBootConfig.cores(instance.cpuCores, Runtime.getRuntime().availableProcessors())

    @Volatile private var process: Process? = null

    @Volatile private var client: QemuRfb? = null

    @Volatile var stopping = false
        private set

    @Volatile var surface: Surface? = null

    @Volatile var fps = 5

    @Volatile var stage = "Preparing QEMU"
        private set

    fun run(onReady: () -> Unit) {
        check(!stopping) { "Instance stopped" }
        stage = "Checking native engine and firmware"
        val libraries = File(context.applicationInfo.nativeLibraryDir)
        val legacyX86 = File(directory, "x86.flag").isFile
        val binary = File(libraries, if (legacyX86) "libqemu_system_x86_64.so" else "libqemu_system_aarch64.so")
        check(binary.isFile && binary.canExecute()) { "Required QEMU engine is missing from this APK" }
        val assetFolder = if (legacyX86) "qemu-x86" else "qemu"
        val firmwareDir = File(context.filesDir, "$assetFolder-firmware")
        synchronized(firmwareLock) { copyAssets(assetFolder, firmwareDir) }
        val firmwareName = if (legacyX86) "bios-256k.bin" else "edk2-aarch64-code.fd"
        val firmware = firmwareDir.walkTopDown().firstOrNull { it.name == firmwareName && it.isFile }
        checkNotNull(firmware) { "Required guest firmware is missing" }
        stage = "Checking EFI variable disk format"
        val isoGuest = File(directory, "vda.raw").isFile
        val windows = File(directory, "windows.flag").isFile
        val vars = File(directory, "efi_vars.fd")
        if (isoGuest && !legacyX86 && !vars.exists()) {
            val template = firmwareDir.walkTopDown().firstOrNull { it.name == "edk2-arm-vars.fd" && it.isFile }
            checkNotNull(template) { "ARM UEFI variable firmware is missing" }
            template.copyTo(vars)
        }
        val efiFormat = if (legacyX86) "" else QemuEfi.flashFormat(vars)
        val graphics = File(libraries, "libqemu_graphics_aarch64.so")
        val kvm = File("/dev/kvm")
        val canKvm = !legacyX86 && kvm.canRead() && kvm.canWrite()
        val vulkan = context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)
        val renderNode = File("/dev/dri").listFiles().orEmpty().firstOrNull {
            it.name.startsWith("renderD") && it.canRead() && it.canWrite()
        }
        accelerationLog.append("GBM render node: ${renderNode?.absolutePath ?: "not accessible"}\n")
        accelerationLog.append("KVM node accessible: $canKvm; Android Vulkan feature: $vulkan; graphics engine: ${graphics.isFile}\n")
        val modes = buildList {
            for (hardware in if (canKvm) listOf(true, false) else listOf(false)) {
                if (!legacyX86 && !windows && graphics.canExecute() && renderNode != null) {
                    add(Triple(graphics, hardware, "Venus"))
                    add(Triple(graphics, hardware, "VirGL"))
                }
                add(Triple(binary, hardware, "2D"))
            }
        }
        var connection: LocalSocket? = null
        var running: Process? = null
        try {
            for ((engine, hardware, gpu) in modes) {
                check(!stopping) { "Instance stopped" }
                socketFile.delete()
                backend = "${if (hardware) "KVM" else "TCG"} / $gpu"
                stage = "Starting $backend"
                accelerationLog.append("Trying $backend\n")
                val command = mutableListOf(engine.absolutePath, "-L", firmware.parentFile!!.absolutePath)
                if (legacyX86) {
                    command += listOf("-machine", "pc", "-cpu", "max", "-accel", "tcg,thread=multi,tb-size=256")
                } else if (hardware) {
                    command += listOf("-machine", "virt,gic-version=3", "-cpu", "host", "-accel", "kvm")
                } else {
                    command += listOf("-machine", "virt", "-cpu", "max,pauth-impdef=on", "-accel", "tcg,thread=multi,tb-size=256")
                }
                command += listOf(
                    "-m",
                    instance.ramMb.coerceIn(1024, 4096).toString(),
                    "-smp",
                    (if (legacyX86) cores.coerceAtMost(2) else cores).toString(),
                )
                if (!legacyX86) {
                    command += listOf(
                        "-drive",
                        "if=pflash,unit=0,file=${firmware.absolutePath},format=raw,readonly=on",
                        "-drive",
                        "if=pflash,unit=1,file=efi_vars.fd,format=$efiFormat",
                    )
                }
                if (legacyX86) {
                    command += listOf(
                        "-bios",
                        firmware.absolutePath,
                        "-drive",
                        "file=vda.raw,format=raw,if=ide,index=0",
                        "-drive",
                        "file=installer.iso,format=raw,if=ide,index=2,media=cdrom,readonly=on",
                        "-boot",
                        "order=cd,menu=on",
                    )
                } else if (windows) {
                    command += listOf(
                        "-drive",
                        "file=vda.raw,if=none,id=vda,format=raw",
                        "-device",
                        "nvme,drive=vda,serial=vineos,bootindex=0",
                        "-drive",
                        "file=installer.iso,if=none,id=installer,format=raw,media=cdrom,readonly=on",
                    )
                } else if (isoGuest) {
                    command += listOf(
                        "-device",
                        "virtio-blk-pci,drive=vda,bootindex=0",
                        "-drive",
                        "file=vda.raw,if=none,id=vda,format=raw",
                        "-device",
                        "virtio-scsi-pci,id=scsi0",
                        "-device",
                        "scsi-cd,bus=scsi0.0,drive=installer,bootindex=1",
                        "-drive",
                        "file=installer.iso,if=none,id=installer,format=raw,media=cdrom,readonly=on",
                    )
                } else {
                    command += listOf(
                        "-device",
                        "virtio-blk-pci,drive=vda,bootindex=0",
                        "-drive",
                        "file=vda.qcow2,if=none,id=vda,format=qcow2",
                        "-device",
                        "virtio-blk-pci,drive=vdb,bootindex=1",
                        "-drive",
                        "file=vdb.qcow2,if=none,id=vdb,format=qcow2",
                    )
                }
                val gpuDevice = when {
                    legacyX86 -> "VGA"
                    windows -> "ramfb"
                    gpu == "Venus" -> "virtio-gpu-gl-pci,hostmem=512M,blob=true,venus=true"
                    gpu == "VirGL" -> "virtio-gpu-gl-pci"
                    else -> "virtio-gpu-pci"
                }
                if (windows) {
                    command += listOf("-device", "qemu-xhci,id=win-usb", "-device", "usb-storage,bus=win-usb.0,drive=installer,bootindex=1")
                }
                val displayMode = if (gpu == "2D") "none" else "egl-headless,rendernode=${renderNode?.absolutePath}"
                command += listOf(
                    "-device", gpuDevice, "-device", "qemu-xhci,id=usb-bus",
                    "-device", "usb-tablet,bus=usb-bus.0", "-device", "usb-kbd,bus=usb-bus.0",
                    "-device", "usb-mouse,bus=usb-bus.0", "-device", "virtio-serial",
                    "-device", "virtio-rng-pci", "-display", displayMode,
                    "-vnc", "unix:${socketFile.absolutePath}", "-monitor", "none", "-serial", "file:serial.log",
                )
                command += if (legacyX86) {
                    listOf("-nic", "none")
                } else {
                    listOf("-device", "virtio-net-pci,netdev=net0", "-netdev", "user,id=net0")
                }
                val builder = ProcessBuilder(command).directory(directory).redirectErrorStream(true).redirectOutput(log)
                builder.environment()["LD_LIBRARY_PATH"] = libraries.absolutePath
                builder.environment()["HOME"] = directory.absolutePath
                builder.environment()["TMPDIR"] = context.cacheDir.absolutePath
                try {
                    val candidateProcess = builder.start()
                    process = candidateProcess
                    running = candidateProcess
                    for (attempt in 0 until 300) {
                        if (stopping || !candidateProcess.isAlive) break
                        val candidate = LocalSocket()
                        try {
                            candidate.connect(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
                            connection = candidate
                            break
                        } catch (_: Exception) {
                            candidate.close()
                            Thread.sleep(100)
                        }
                    }
                    if (connection != null && candidateProcess.isAlive && !stopping) {
                        accelerationLog.append("Started $backend; GPU hardware rendering not independently verified\n")
                        break
                    }
                } catch (e: Exception) {
                    accelerationLog.append("Launch error: ${e.message}\n")
                }
                connection?.close()
                connection = null
                running?.let {
                    if (it.isAlive) {
                        it.destroy()
                        if (!it.waitFor(2, TimeUnit.SECONDS)) {
                            it.destroyForcibly()
                            check(it.waitFor(5, TimeUnit.SECONDS)) { "QEMU did not exit; refusing to reopen disks" }
                        }
                    }
                }
                accelerationLog.append("Failed $backend: ${tail(log, 4096)}\n")
                process = null
                running = null
            }
            check(!stopping) { "Instance stopped" }
            val active = checkNotNull(running) { "No QEMU backend could start" }
            val socket = checkNotNull(connection) { "QEMU display socket did not start" }
            socket.soTimeout = 15000
            val display = QemuRfb(socket, { surface }, { fps })
            client = display
            stage = "Connecting guest display"
            display.run(onReady) { stage = it }
            if (!stopping) {
                if (!active.isAlive && active.exitValue() == 0) return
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
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 0xff0d
            KeyEvent.KEYCODE_TAB -> 0xff09
            KeyEvent.KEYCODE_DEL -> 0xff08
            KeyEvent.KEYCODE_ESCAPE -> 0xff1b
            KeyEvent.KEYCODE_DPAD_UP -> 0xff52
            KeyEvent.KEYCODE_DPAD_DOWN -> 0xff54
            KeyEvent.KEYCODE_DPAD_LEFT -> 0xff51
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0xff53
            KeyEvent.KEYCODE_SPACE -> 0x20
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 0x61 + keycode - KeyEvent.KEYCODE_A
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 0x30 + keycode - KeyEvent.KEYCODE_0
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
        appendLine("ROM: ${instance.androidVersionDisplay}; ID: ${instance.romId}")
        val elapsed = (android.os.SystemClock.elapsedRealtime() - startedAt) / 1000
        appendLine("Session elapsed: $elapsed seconds")
        client?.let {
            appendLine("RFB updates: ${it.receivedFrames}; raw pixel bytes: ${it.receivedBytes}")
        }
        appendLine("QEMU process alive: ${process?.isAlive == true}")
        val actualCores = if (File(directory, "x86.flag").isFile) cores.coerceAtMost(2) else cores
        val ram = instance.ramMb.coerceIn(1024, 4096)
        appendLine("Guest RAM: $ram MiB; configured cores: ${instance.cpuCores}; actual vCPUs: $actualCores")
        appendLine("Selected acceleration: $backend; display cap: $fps FPS")
        appendLine(accelerationLog.toString())
        appendLine("QEMU output:")
        appendLine(tail(log))
        val recent = tail(guestLog, 256 * 1024)
        appendLine("Guest boot failure clues (last 256 KiB):")
        appendLine(QemuBootConfig.failureClues(recent))
        if (File(directory, "vda.qcow2").isFile) {
            appendLine("Slow boot: GRUB Settings > Low performance optimizations > Enable; disable boot animation.")
            appendLine("For framework crashes, select Settings > Serial console function > Logcat on next boot.")
        }
        appendLine("Guest serial output:")
        append(recent.takeLast(12000).ifBlank { "(No serial data; guest console may not be enabled.)" })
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
