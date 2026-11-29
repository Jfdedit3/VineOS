package com.hexadecinull.vineos.domain

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.LocalSocket
import android.view.Surface
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.ConcurrentLinkedQueue

/** Minimal RFB 3.8 client over an app-private UNIX socket. Only raw rectangles are requested. */
internal class QemuRfb(private val socket: LocalSocket, private val surface: () -> Surface?, private val fps: () -> Int) {
    private val input = DataInputStream(socket.inputStream.buffered())
    private val output = DataOutputStream(socket.outputStream.buffered())
    private val events = ConcurrentLinkedQueue<ByteArray>()
    private var width = 0
    private var height = 0
    private var lastX = 0
    private var lastY = 0

    @Volatile private var pointer = floatArrayOf(-1f, -1f)

    private var bitmap: Bitmap? = null

    fun run(onReady: () -> Unit, onStage: (String) -> Unit) {
        try {
            val version = ByteArray(12)
            input.readFully(version)
            check(String(version, Charsets.US_ASCII).startsWith("RFB 003.")) { "Invalid RFB server" }
            output.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII))
            output.flush()
            val count = input.readUnsignedByte()
            check(count > 0) { "RFB security handshake failed" }
            val security = ByteArray(count)
            input.readFully(security)
            check(1.toByte() in security) { "Private RFB socket rejected unauthenticated local client" }
            output.writeByte(1)
            output.flush()
            check(input.readInt() == 0) { "RFB authentication failed" }
            output.writeByte(1)
            output.flush()
            resize(input.readUnsignedShort(), input.readUnsignedShort())
            input.readFully(ByteArray(16))
            val nameSize = input.readInt()
            check(nameSize in 0..65536) { "Invalid RFB name" }
            input.readFully(ByteArray(nameSize))
            output.write(byteArrayOf(0, 0, 0, 0, 32, 24, 0, 1, 0, -1, 0, -1, 0, -1, 16, 8, 0, 0, 0, 0))
            output.writeByte(2)
            output.writeByte(0)
            output.writeShort(2)
            output.writeInt(0)
            output.writeInt(-223)
            output.flush()
            onStage("Display connected; waiting for first frame")
            onReady()
            var rendered = false
            while (true) {
                sendEvents()
                requestFrame()
                when (input.readUnsignedByte()) {
                    0 -> readFrame()
                    2 -> Unit
                    3 -> {
                        input.readFully(ByteArray(3))
                        val size = input.readInt()
                        check(size in 0..1048576) { "Invalid RFB clipboard" }
                        input.readFully(ByteArray(size))
                    }
                    else -> error("Unsupported RFB message")
                }
                if (draw() && !rendered) {
                    rendered = true
                    onStage("Guest display active: ${width}x$height. Android may still be booting.")
                }
                Thread.sleep((1000 / fps().coerceIn(1, 30)).toLong())
            }
        } finally {
            bitmap?.recycle()
            close()
        }
    }

    private fun resize(w: Int, h: Int) {
        check(w in 1..4096 && h in 1..4096) { "Unsupported guest resolution: ${w}x$h" }
        width = w
        height = h
        bitmap?.recycle()
        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    private fun requestFrame() {
        output.writeByte(3)
        output.writeByte(0)
        output.writeShort(0)
        output.writeShort(0)
        output.writeShort(width)
        output.writeShort(height)
        output.flush()
    }

    private fun readFrame() {
        input.readUnsignedByte()
        val count = input.readUnsignedShort()
        repeat(count) {
            val x = input.readUnsignedShort()
            val y = input.readUnsignedShort()
            val w = input.readUnsignedShort()
            val h = input.readUnsignedShort()
            when (input.readInt()) {
                -223 -> resize(w, h)
                0 -> {
                    check(x + w <= width && y + h <= height) { "Invalid RFB rectangle" }
                    val row = ByteArray(w * 4)
                    val pixels = IntArray(w)
                    for (dy in 0 until h) {
                        input.readFully(row)
                        for (dx in 0 until w) {
                            val i = dx * 4
                            pixels[dx] = Color.rgb(row[i + 2].toInt() and 255, row[i + 1].toInt() and 255, row[i].toInt() and 255)
                        }
                        bitmap?.setPixels(pixels, 0, w, x, y + dy, w, 1)
                    }
                }
                else -> error("Unsupported RFB rectangle encoding")
            }
        }
    }

    private fun draw(): Boolean {
        val target = surface()?.takeIf { it.isValid } ?: return false
        val frame = bitmap ?: return false
        val canvas = try {
            target.lockCanvas(null)
        } catch (_: Exception) {
            return false
        }
        try {
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(frame, null, Rect(0, 0, canvas.width, canvas.height), null)
        } finally {
            target.unlockCanvasAndPost(canvas)
        }
        return true
    }

    fun touch(coordinates: FloatArray) {
        val index = coordinates.indices.step(2).firstOrNull {
            it + 1 < coordinates.size && coordinates[it] >= 0 && coordinates[it + 1] >= 0
        }
        val next = if (index == null) floatArrayOf(-1f, -1f) else floatArrayOf(coordinates[index], coordinates[index + 1])
        val old = pointer
        pointer = next
        if ((old[0] < 0) != (next[0] < 0)) {
            val x = if (next[0] >= 0) next[0] else old[0]
            val y = if (next[1] >= 0) next[1] else old[1]
            val px = (x * (width - 1)).toInt().coerceAtLeast(0)
            val py = (y * (height - 1)).toInt().coerceAtLeast(0)
            events.add(pointerMessage(next[0] >= 0, px, py))
        }
    }

    private fun pointerMessage(down: Boolean, x: Int, y: Int): ByteArray =
        byteArrayOf(5, if (down) 1 else 0, (x shr 8).toByte(), x.toByte(), (y shr 8).toByte(), y.toByte())

    fun key(symbol: Int, down: Boolean) {
        events.add(
            byteArrayOf(
                4,
                if (down) 1 else 0,
                0,
                0,
                (symbol shr 24).toByte(),
                (symbol shr 16).toByte(),
                (symbol shr 8).toByte(),
                symbol.toByte(),
            ),
        )
    }

    private fun sendEvents() {
        while (true) {
            val event = events.poll() ?: break
            output.write(event)
        }
        val current = pointer
        if (current[0] >= 0) {
            lastX = (current[0] * (width - 1)).toInt().coerceIn(0, width - 1)
            lastY = (current[1] * (height - 1)).toInt().coerceIn(0, height - 1)
            output.write(pointerMessage(true, lastX, lastY))
        }
        output.flush()
    }

    fun close() {
        runCatching { socket.close() }
    }
}
