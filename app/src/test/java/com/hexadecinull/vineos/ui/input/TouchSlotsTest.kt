package com.hexadecinull.vineos.ui.input

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TouchSlotsTest {
    private val slots = TouchSlots()

    @Test
    fun remainingFingerKeepsSlotAfterOtherFingerLifts() {
        val first = TouchSlots.Contact(7, 0.2f, 0.3f)
        val second = TouchSlots.Contact(21, 0.7f, 0.8f)
        slots.update(listOf(first, second))
        val frame = slots.update(listOf(second))
        assertEquals(-1f, frame[0], 0f)
        assertEquals(0.7f, frame[2], 0f)
        assertEquals(0.8f, frame[3], 0f)
    }

    @Test
    fun cancelReleasesAllSlotsAndClampsCoordinates() {
        val frame = slots.update(listOf(TouchSlots.Contact(9, -0.5f, 1.5f)))
        assertEquals(0f, frame[0], 0f)
        assertEquals(1f, frame[1], 0f)
        assertArrayEquals(FloatArray(20) { -1f }, slots.update(emptyList()), 0f)
    }

    @Test
    fun supportsTenContacts() {
        val contacts = (0..10).map { TouchSlots.Contact(it, it / 10f, 0.5f) }
        val frame = slots.update(contacts)
        assertEquals(20, frame.size)
        assertEquals(0.9f, frame[18], 0f)
        val next = slots.update(contacts.subList(1, 10))
        assertEquals(-1f, next[0], 0f)
        assertEquals(0.1f, next[2], 0f)
    }
}
