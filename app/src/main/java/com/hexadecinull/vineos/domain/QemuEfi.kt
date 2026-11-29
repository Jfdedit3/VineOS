package com.hexadecinull.vineos.domain

import java.io.File
import java.io.RandomAccessFile

internal object QemuEfi {
    private const val FLASH_SIZE = 64L * 1024 * 1024
    private const val QCOW_MAGIC = 0x514649fb

    fun flashFormat(file: File): String {
        require(file.isFile && file.length() >= 32) { "Missing or truncated EFI variable disk" }
        return RandomAccessFile(file, "r").use { image ->
            val format: String
            val size: Long
            if (image.readInt() == QCOW_MAGIC) {
                val version = image.readInt()
                require(version == 2 || version == 3) { "Unsupported QCOW2 EFI version: $version" }
                image.seek(24)
                size = image.readLong()
                format = "qcow2"
            } else {
                size = image.length()
                format = "raw"
            }
            require(size == FLASH_SIZE) { "EFI $format virtual size $size bytes; QEMU requires $FLASH_SIZE bytes" }
            format
        }
    }
}
