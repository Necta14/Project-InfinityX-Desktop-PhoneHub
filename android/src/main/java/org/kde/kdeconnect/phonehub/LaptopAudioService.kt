/*
 * SPDX-FileCopyrightText: 2026 Phone Hub
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.phonehub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import org.kde.kdeconnect_tp.R
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Phone Hub: plays the laptop's sound on the phone (e.g. in Bluetooth headphones paired with it).
 *
 * The laptop streams raw PCM (48 kHz, 16-bit, stereo) on 127.0.0.1:<port> through `adb reverse`,
 * so it works over USB or Wi-Fi ADB without opening ports. Started/stopped by the laptop:
 *   am start-foreground-service -n ro.necta.phonehub/org.kde.kdeconnect.phonehub.LaptopAudioService --ei port 17320
 *   am stopservice -n ro.necta.phonehub/org.kde.kdeconnect.phonehub.LaptopAudioService
 * Protected by android.permission.DUMP (only ADB/system can start it). Stopping it from the
 * notification closes the socket, and the laptop gives its sound back to its own speakers.
 */
class LaptopAudioService : Service() {
    @Volatile
    private var running = false
    private var worker: Thread? = null
    private var socket: Socket? = null
    private var focusRequest: AudioFocusRequest? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val port = intent?.getIntExtra("port", DEFAULT_PORT) ?: DEFAULT_PORT
        startInForeground()
        if (!running) {
            running = true
            worker = thread(name = "PhoneHubLaptopAudio") { play(port) }
        }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Laptop sound", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, LaptopAudioService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_volume)
            .setContentTitle("Laptop sound")
            .setContentText("Playing on the phone")
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Stop", stop)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun play(port: Int) {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        // Take audio focus like a media player (other players pause)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener { }
                .build()
            audioManager.requestAudioFocus(focusRequest!!)
        }

        val minBuffer = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer * 2, RATE * 4 / 10)) // ~100 ms
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        try {
            // The laptop starts listening just before starting us: retry for a few seconds
            var s: Socket? = null
            for (attempt in 0 until 25) {
                if (!running) break
                try {
                    s = Socket().apply {
                        tcpNoDelay = true
                        connect(InetSocketAddress("127.0.0.1", port), 1000)
                    }
                    break
                } catch (e: IOException) {
                    Thread.sleep(200)
                }
            }
            socket = s ?: return
            val input = s.getInputStream()
            val buffer = ByteArray(3840) // 20 ms
            track.play()
            while (running) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n > 0) track.write(buffer, 0, n)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Laptop audio stopped", e)
        } finally {
            try { track.stop() } catch (_: Exception) {}
            track.release()
            try { socket?.close() } catch (_: Exception) {}
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            }
            running = false
            stopSelf()
        }
    }

    override fun onDestroy() {
        running = false
        try { socket?.close() } catch (_: Exception) {}
        worker = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PhoneHub/LaptopAudio"
        private const val CHANNEL = "phonehub_laptop_audio"
        private const val NOTIFICATION_ID = 4711
        private const val RATE = 48000
        const val DEFAULT_PORT = 17320
        const val ACTION_STOP = "ro.necta.phonehub.STOP_LAPTOP_AUDIO"
    }
}
