package com.hexadecinull.vineos.domain

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.LocalSocket
import android.view.Surface
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.min
import kotlin.math.roundToInt

/** Minimal RFB 3.8 client over an app-private UNIX socket. Only raw rectangles are requested. */
internal class QemuRfb(private val socket: LocalSocket, private val surface: () -> Surface?, private val fps: () -> Int) {
    private val input = DataInputStream(socket.inputStream.buffered())
    private val output = DataOutputStream(socket.outputStream.buffered())
    private val events = ConcurrentLinkedQueue<ByteArray>()

    @Volatile private var width = 0

    @Volatile private var height = 0
    private var lastX = 0
    private var lastY = 0

    @Volatile private var pointer = floatArrayOf(-1f, -1f)

    @Volatile private var viewport: Viewport? = null

    private data class Viewport(val left: Float, val top: Float, val width: Float, val height: Float)

    private var bitmap: Bitmap? = null
    private var frameSequence = 0L
    private var drawnSequence = -1L
    private var drawnSurface: Surface? = null
    private val writeLock = Any()

    @Volatile private var lastRequestAt = 0L

    @Volatile private var pendingRequest = false

    @Volatile private var closed = false

    @Volatile private var fullFrame = true

    @Volatile private var inputWorker: Thread? = null

    @Volatile var receivedFrames = 0L
        private set

    @Volatile var receivedBytes = 0L
        private set
    private val pixelBytes = ByteArray(4096 * 4 * 16)
    private val pixelBuffer = ByteBuffer.wrap(pixelBytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
    private val pixelColors = IntArray(4096 * 16)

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
            inputWorker = Thread({
                try {
                    while (!closed) {
                        synchronized(writeLock) {
                            sendEvents()
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (pendingRequest && now - lastRequestAt >= 2000) {
                                requestFrame(incremental = false)
                            }
                        }
                        Thread.sleep(25)
                    }
                } catch (_: InterruptedException) {
                    // Session closed.
                } catch (_: Exception) {
                    close()
                }
            }, "qemu-rfb-input").apply { start() }
            onReady()
            var renderedWidth = 0
            var renderedHeight = 0
            var idleFrames = 0
            while (true) {
                synchronized(writeLock) {
                    requestFrame(incremental = !fullFrame)
                    fullFrame = false
                }
                val before = frameSequence
                when (input.readUnsignedByte()) {
                    0 -> {
                        readFrame()
                        pendingRequest = false
                        receivedFrames++
                    }
                    2 -> Unit
                    3 -> {
                        input.readFully(ByteArray(3))
                        val size = input.readInt()
                        check(size in 0..1048576) { "Invalid RFB clipboard" }
                        input.readFully(ByteArray(size))
                    }
                    else -> error("Unsupported RFB message")
                }
                val changed = frameSequence != before
                if (changed || pointer[0] >= 0) {
                    idleFrames = 0
                } else {
                    idleFrames = (idleFrames + 1).coerceAtMost(10)
                }
                if (draw() && (renderedWidth != width || renderedHeight != height)) {
                    renderedWidth = width
                    renderedHeight = height
                    onStage("Guest display active: ${width}x$height. Guest OS may still be booting.")
                }
                val limit = when {
                    surface() == null -> 1
                    idleFrames >= 3 -> min(5, fps())
                    else -> fps().coerceIn(1, 30)
                }
                Thread.sleep((1000 / limit).toLong())
            }
        } finally {
            close()
            inputWorker?.interrupt()
            bitmap?.recycle()
        }
    }

    private fun resize(w: Int, h: Int) {
        check(w in 1..4096 && h in 1..4096) { "Unsupported guest resolution: ${w}x$h" }
        width = w
        height = h
        bitmap?.recycle()
        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        fullFrame = true
        frameSequence++
    }

    private fun requestFrame(incremental: Boolean) {
        pendingRequest = true
        lastRequestAt = android.os.SystemClock.elapsedRealtime()
        output.writeByte(3)
        output.writeByte(if (incremental) 1 else 0)
        output.writeShort(0)
        output.writeShort(0)
        output.writeShort(width)
        output.writeShort(height)
        output.flush()
    }

    private fun readFrame() {
        input.readUnsignedByte()
        val count = input.readUnsignedShort()
        var hasPixels = false
        repeat(count) {
            val x = input.readUnsignedShort()
            val y = input.readUnsignedShort()
            val w = input.readUnsignedShort()
            val h = input.readUnsignedShort()
            when (input.readInt()) {
                -223 -> resize(w, h)
                0 -> {
                    check(x + w <= width && y + h <= height) { "Invalid RFB rectangle" }
                    check(w > 0 && h > 0) { "Empty RFB rectangle" }
                    hasPixels = true
                    var row = 0
                    while (row < h) {
                        val rows = (h - row).coerceAtMost(16)
                        val size = w * rows
                        input.readFully(pixelBytes, 0, size * 4)
                        receivedBytes += size.toLong() * 4
                        pixelBuffer.clear()
                        pixelBuffer.get(pixelColors, 0, size)
                        for (i in 0 until size) pixelColors[i] = pixelColors[i] or 0xff000000.toInt()
                        bitmap?.setPixels(pixelColors, 0, w, x, y + row, w, rows)
                        row += rows
                    }
                }
                else -> error("Unsupported RFB rectangle encoding")
            }
        }
        if (hasPixels) frameSequence++
    }

    private fun draw(): Boolean {
        val target = surface()?.takeIf { it.isValid } ?: return false
        val frame = bitmap ?: return false
        if (drawnSurface === target && drawnSequence == frameSequence) return true
        val canvas = try {
            target.lockCanvas(null)
        } catch (_: Exception) {
            return false
        }
        try {
            canvas.drawColor(Color.BLACK)
            val scale = min(canvas.width.toFloat() / frame.width, canvas.height.toFloat() / frame.height)
            val w = (frame.width * scale).roundToInt().coerceAtLeast(1)
            val h = (frame.height * scale).roundToInt().coerceAtLeast(1)
            val left = (canvas.width - w) / 2
            val top = (canvas.height - h) / 2
            viewport = Viewport(
                left.toFloat() / canvas.width,
                top.toFloat() / canvas.height,
                w.toFloat() / canvas.width,
                h.toFloat() / canvas.height,
            )
            canvas.drawBitmap(frame, null, Rect(left, top, left + w, top + h), null)
        } finally {
            target.unlockCanvasAndPost(canvas)
        }
        drawnSurface = target
        drawnSequence = frameSequence
        return true
    }

    fun touch(coordinates: FloatArray) {
        val index = coordinates.indices.step(2).firstOrNull {
            it + 1 < coordinates.size && coordinates[it] >= 0 && coordinates[it + 1] >= 0
        }
        val old = pointer
        val area = viewport
        val next = if (index == null || area == null) {
            floatArrayOf(-1f, -1f)
        } else {
            val x = (coordinates[index] - area.left) / area.width
            val y = (coordinates[index + 1] - area.top) / area.height
            if (old[0] < 0 && (x !in 0f..1f || y !in 0f..1f)) {
                floatArrayOf(-1f, -1f)
            } else {
                floatArrayOf(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
            }
        }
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
        closed = true
        runCatching { socket.close() }
    }
}
