/*
 * SPDX-FileCopyrightText: 2026 Phone Hub
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.phonehub

import android.app.Activity
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

/**
 * Phone Hub: the phone as a second screen of the laptop, over the USB cable.
 *
 * The laptop (scripts/phonehub/display.py) serves 127.0.0.1:<port> through `adb reverse`:
 * it sends a raw HEVC Annex-B stream; we send back 8-byte touch packets
 * (action, pointer id, x 0..65535, y 0..65535, pressure), big endian.
 * Started by the laptop:
 *   am start -n ro.necta.phonehub/org.kde.kdeconnect.phonehub.DisplayActivity --ei port 17330 --ei w 2400 --ei h 1080
 * Protected by android.permission.DUMP (only ADB/system can start it). Back closes it.
 */
class DisplayActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var surfaceView: SurfaceView
    private lateinit var stats: TextView

    @Volatile
    private var running = false
    private var acknowledge = false
    private var socket: Socket? = null
    private var codec: MediaCodec? = null
    private val touchQueue = LinkedBlockingQueue<ByteArray>(256)
    private var videoWidth = 2400
    private var videoHeight = 1080

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        videoWidth = intent.getIntExtra("w", videoWidth)
        videoHeight = intent.getIntExtra("h", videoHeight)
        acknowledge = intent.getBooleanExtra("ack", false)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val attributes = window.attributes
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // Ask for the panel's fastest mode at the current resolution (120 Hz)
        @Suppress("DEPRECATION")
        val display = windowManager.defaultDisplay
        val current = display.mode
        display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate }
            ?.let { attributes.preferredDisplayModeId = it.modeId }
        window.attributes = attributes

        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        surfaceView.setOnTouchListener { view, event -> onSurfaceTouch(view, event) }
        stats = TextView(this).apply {
            setTextColor(Color.WHITE)
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
            textSize = 12f
            setPadding(32, 16, 32, 16)
            text = "Phone Hub: waiting for the laptop…"
        }
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
        root.addView(stats, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        setContentView(root)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            holder.surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
        }
        running = true
        val port = intent.getIntExtra("port", DEFAULT_PORT)
        val surface = holder.surface
        thread(name = "PhoneHubDisplay") { stream(port, surface) }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) = shutdown()

    // Leaving the screen ends the session: the laptop removes its virtual monitor
    override fun onStop() {
        super.onStop()
        shutdown()
        finish()
    }

    private fun shutdown() {
        running = false
        try {
            socket?.close()
        } catch (_: IOException) {
        }
    }

    private fun onSurfaceTouch(view: View, event: MotionEvent): Boolean {
        val action = event.actionMasked
        fun send(code: Int, index: Int) {
            val x = (event.getX(index) / view.width).coerceIn(0f, 1f)
            val y = (event.getY(index) / view.height).coerceIn(0f, 1f)
            val packet = ByteBuffer.allocate(8)
                .put(code.toByte())
                .put(event.getPointerId(index).toByte())
                .putShort((x * 65535).toInt().toShort())
                .putShort((y * 65535).toInt().toShort())
                .putShort((event.getPressure(index).coerceIn(0f, 1f) * 255).toInt().toShort())
                .array()
            touchQueue.offer(packet)
        }
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> send(0, event.actionIndex)
            MotionEvent.ACTION_MOVE -> for (i in 0 until event.pointerCount) send(1, i)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> send(2, event.actionIndex)
            MotionEvent.ACTION_CANCEL -> for (i in 0 until event.pointerCount) send(2, i)
        }
        return true
    }

    private fun connect(port: Int): Socket? {
        for (attempt in 0 until 40) {
            if (!running) return null
            try {
                return Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress("127.0.0.1", port), 1000)
                }
            } catch (e: IOException) {
                Thread.sleep(150)
            }
        }
        return null
    }

    private fun stream(port: Int, surface: Surface) {
        try {
            val s = connect(port) ?: return
            socket = s
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, videoWidth, videoHeight)
            format.setInteger(MediaFormat.KEY_PRIORITY, 0)
            format.setInteger(MediaFormat.KEY_OPERATING_RATE, 240)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            // Qualcomm decoders: hand frames out at once, in decode order (ignored elsewhere)
            format.setInteger("vendor.qti-ext-dec-low-latency.enable", 1)
            format.setInteger("vendor.qti-ext-dec-picture-order.enable", 1)
            val decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
            codec = decoder
            decoder.configure(format, surface, null, 0)
            decoder.start()
            thread(name = "PhoneHubDisplayOut") { drain(decoder) }
            thread(name = "PhoneHubDisplayTouch") { sendTouches(s.getOutputStream()) }
            readStream(s.getInputStream(), decoder)
        } catch (e: Exception) {
            Log.w(TAG, "Display stream ended", e)
        } finally {
            running = false
            try {
                socket?.close()
            } catch (_: IOException) {
            }
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            codec?.release()
            codec = null
            runOnUiThread { finish() }
        }
    }

    /** Fluidity test: tells the laptop which frame just reached the screen */
    private fun sendAck(frame: Int) {
        touchQueue.offer(
            ByteBuffer.allocate(8).put(9.toByte()).put(0.toByte())
                .putInt(frame).putShort(0.toShort()).array()
        )
    }

    private fun sendTouches(out: OutputStream) {
        try {
            while (running) {
                val packet = touchQueue.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                out.write(packet)
                out.flush()
            }
        } catch (_: Exception) {
        }
    }

    private fun drain(decoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var frames = 0
        var since = System.nanoTime()
        var reports = 0
        try {
            while (running) {
                var index = decoder.dequeueOutputBuffer(info, 10_000)
                if (index >= 0) {
                    var pts = info.presentationTimeUs
                    // Behind? Show only the newest frame, do not queue up delay
                    while (true) {
                        val next = decoder.dequeueOutputBuffer(info, 0)
                        if (next < 0) break
                        decoder.releaseOutputBuffer(index, false)
                        index = next
                        pts = info.presentationTimeUs
                    }
                    decoder.releaseOutputBuffer(index, System.nanoTime())
                    frames++
                    if (acknowledge) sendAck((pts / FRAME_US).toInt())
                }
                val now = System.nanoTime()
                if (now - since >= 1_000_000_000L) {
                    val fps = frames * 1_000_000_000.0 / (now - since)
                    Log.i(TAG, "decoded %.1f fps".format(fps))
                    val text = "Phone Hub · %.0f fps · Back = close".format(fps)
                    // The overlay shows only for the first seconds
                    val show = reports++ < 6
                    runOnUiThread {
                        stats.text = text
                        stats.visibility = if (show) View.VISIBLE else View.GONE
                    }
                    frames = 0
                    since = now
                }
            }
        } catch (_: IllegalStateException) {
        }
    }

    /** Splits the Annex-B stream into access units (one frame each) and feeds the decoder */
    private fun readStream(input: InputStream, decoder: MediaCodec) {
        var data = ByteArray(4 shl 20)
        var length = 0
        var scanned = 0
        var unitHasPicture = false
        var pts = 0L
        val chunk = ByteArray(64 * 1024)
        while (running) {
            val n = input.read(chunk)
            if (n < 0) return
            if (length + n > data.size) data = data.copyOf(maxOf(data.size * 2, length + n))
            System.arraycopy(chunk, 0, data, length, n)
            length += n

            var i = scanned
            // 3 bytes of start code + 2 of NAL header + 1 of slice header must be available
            while (i + 5 < length) {
                if (data[i].toInt() != 0 || data[i + 1].toInt() != 0 || data[i + 2].toInt() != 1) {
                    i++
                    continue
                }
                val type = (data[i + 3].toInt() shr 1) and 0x3F
                val picture = type < 32
                val firstSlice = picture && (data[i + 5].toInt() and 0x80) != 0
                val startsUnit = firstSlice || type in 32..35 || type == 39
                if (startsUnit && unitHasPicture) {
                    val end = if (i > 0 && data[i - 1].toInt() == 0) i - 1 else i
                    queue(decoder, data, end, pts)
                    pts += FRAME_US
                    System.arraycopy(data, end, data, 0, length - end)
                    length -= end
                    i -= end
                    unitHasPicture = false
                }
                if (picture) unitHasPicture = true
                i += 3
            }
            scanned = i
        }
    }

    private fun queue(decoder: MediaCodec, data: ByteArray, size: Int, pts: Long) {
        while (running) {
            val index = decoder.dequeueInputBuffer(10_000)
            if (index < 0) continue
            val buffer = decoder.getInputBuffer(index) ?: return
            if (size > buffer.capacity()) {
                Log.w(TAG, "Frame too large: $size")
                decoder.queueInputBuffer(index, 0, 0, pts, 0)
                return
            }
            buffer.clear()
            buffer.put(data, 0, size)
            decoder.queueInputBuffer(index, 0, size, pts, 0)
            return
        }
    }

    companion object {
        private const val TAG = "PhoneHub/Display"
        const val DEFAULT_PORT = 17330
        private const val FRAME_US = 8333L // presentation time step; frame number = pts / FRAME_US
    }
}
