package com.hexadecinull.vineos.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QemuBootConfigTest {
    @Test
    fun automaticCoresLeaveHostCapacity() {
        assertEquals(4, QemuBootConfig.cores(0, 8))
        assertEquals(2, QemuBootConfig.cores(0, 4))
        assertEquals(1, QemuBootConfig.cores(0, 1))
    }

    @Test
    fun explicitCoresRespectHostCapacity() {
        assertEquals(3, QemuBootConfig.cores(3, 8))
        assertEquals(4, QemuBootConfig.cores(8, 4))
    }

    @Test
    fun findsCrashBeforeServiceRestart() {
        val serial = "init: Service 'zygote' received SIGKILL\ninit: starting service 'zygote'..."
        assertTrue(QemuBootConfig.failureClues(serial).contains("received SIGKILL"))
    }
}
