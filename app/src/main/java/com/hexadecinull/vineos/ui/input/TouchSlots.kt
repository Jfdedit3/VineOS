package com.hexadecinull.vineos.ui.input

/** Converts a full host touch frame into ten stable guest slots. */
internal class TouchSlots {
    data class Contact(val id: Int, val x: Float, val y: Float)

    private val ids = IntArray(10) { -1 }

    fun update(contacts: List<Contact>): FloatArray {
        val byId = contacts.associateBy { it.id }
        for (slot in ids.indices) {
            if (ids[slot] !in byId) ids[slot] = -1
        }
        for (contact in contacts) {
            if (contact.id < 0 || contact.id in ids) continue
            val slot = ids.indexOf(-1)
            if (slot < 0) break
            ids[slot] = contact.id
        }
        val frame = FloatArray(20) { -1f }
        for (slot in ids.indices) {
            val contact = byId[ids[slot]] ?: continue
            if (!contact.x.isFinite() || !contact.y.isFinite()) continue
            frame[slot * 2] = contact.x.coerceIn(0f, 1f)
            frame[slot * 2 + 1] = contact.y.coerceIn(0f, 1f)
        }
        return frame
    }
}
