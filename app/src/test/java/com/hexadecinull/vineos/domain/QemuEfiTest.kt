package com.hexadecinull.vineos.domain

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Test

class QemuEfiTest {
    @Test
    fun detectsSmallQcow2With64MiBVirtualSize() {
        val file = File.createTempFile("efi-vars", ".fd")
        try {
            RandomAccessFile(file, "rw").use {
                it.setLength(334848)
                it.writeInt(0x514649fb)
                it.writeInt(3)
                it.seek(24)
                it.writeLong(64L * 1024 * 1024)
            }
            assertEquals("qcow2", QemuEfi.flashFormat(file))
            assertEquals(334848L, file.length())
        } finally {
            file.delete()
        }
    }

    @Test
    fun detectsRaw64MiBFlash() {
        val file = File.createTempFile("efi-raw", ".fd")
        try {
            RandomAccessFile(file, "rw").use { it.setLength(64L * 1024 * 1024) }
            assertEquals("raw", QemuEfi.flashFormat(file))
        } finally {
            file.delete()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTruncatedRawWithoutChangingIt() {
        val file = File.createTempFile("efi-short", ".fd")
        try {
            RandomAccessFile(file, "rw").use { it.setLength(334848) }
            QemuEfi.flashFormat(file)
        } finally {
            file.delete()
        }
    }
}
