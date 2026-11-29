package com.hexadecinull.vineos.domain

import java.io.File
import java.util.zip.ZipFile

/** The container backend needs a complete root filesystem, not a ranchu system partition. */
internal object RomInstaller {
    fun prepare(archive: File, instanceDir: File) {
        require(archive.isFile) { "ROM file is missing" }
        val dest = File(instanceDir, "rootfs.img")
        val partial = File(instanceDir, "rootfs.img.part")
        try {
            ZipFile(archive).use { zip ->
                val entry = requireNotNull(zip.getEntry("rootfs.img")) {
                    "This container backend needs rootfs.img in the VROM; ranchu images require a VM backend"
                }
                require(!entry.isDirectory && entry.size > 0) { "Invalid rootfs.img" }
                require(entry.size <= instanceDir.usableSpace) { "Not enough free storage for ROM" }
                zip.getInputStream(entry).use { input ->
                    partial.outputStream().buffered(1024 * 1024).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            require(total <= entry.size) { "ROM image exceeds declared size" }
                            output.write(buffer, 0, read)
                        }
                        require(total == entry.size) { "Incomplete root filesystem" }
                    }
                }
            }
            check(!dest.exists() && partial.renameTo(dest)) { "Could not finalize root filesystem" }
        } finally {
            partial.delete()
        }
    }
}
