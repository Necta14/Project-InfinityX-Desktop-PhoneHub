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
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect_tp.R
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.concurrent.thread

/**
 * Phone Hub: the phone's storage as an FTP server for the laptop's file manager.
 *
 * Listens on 127.0.0.1 only: the laptop reaches it through `adb forward` (USB or Wi-Fi ADB),
 * so nothing is exposed on the network. One user/password, chosen by the laptop and remembered.
 * Passive mode only, with data ports from a small fixed range (the laptop forwards those too).
 *
 * The server lives in the app's process and runs for as long as a paired laptop is connected
 * (KdeConnect calls [sync] on every device change); the app's own persistent service keeps the
 * process alive, so there is no extra notification.
 */
object PhoneFtp {
    @Volatile
    private var server: ServerSocket? = null
    @Volatile
    private var user = "phone"
    @Volatile
    private var pass = ""
    @Volatile
    var lastActivity = System.currentTimeMillis()
        private set
    /** Started by the laptop over ADB while no paired laptop is connected: [sync] must not stop it. */
    @Volatile
    var heldByService = false
    private val root: File = Environment.getExternalStorageDirectory()
    private lateinit var appContext: Context

    val isRunning: Boolean get() = server != null

    /** True once the laptop has sent its login (first use from the file manager). */
    fun hasCredentials(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("pass", "").orEmpty().isNotEmpty()

    fun setCredentials(context: Context, user: String, pass: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("user", user).putString("pass", pass).apply()
        this.user = user
        this.pass = pass
    }

    fun linked(): Boolean = try {
        KdeConnect.getInstance().devices.values.any { it.isReachable && it.isPaired }
    } catch (_: Exception) {
        false
    }

    /** Server on while a paired laptop is connected, off otherwise. */
    fun sync(context: Context) {
        if (linked()) start(context) else if (!heldByService) stop()
    }

    @Synchronized
    fun start(context: Context): Boolean {
        appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        user = prefs.getString("user", user) ?: user
        pass = prefs.getString("pass", pass) ?: pass
        if (pass.isEmpty()) return false
        if (server != null) return true
        return try {
            val socket = ServerSocket(DEFAULT_PORT, 50, InetAddress.getLoopbackAddress())
            server = socket
            lastActivity = System.currentTimeMillis()
            thread(name = "PhoneHubFtpAccept") { acceptLoop(socket) }
            true
        } catch (e: IOException) {
            Log.e(TAG, "Cannot listen on $DEFAULT_PORT", e)
            false
        }
    }

    @Synchronized
    fun stop() {
        try {
            server?.close()
        } catch (_: IOException) {
        }
        server = null
    }

    private fun acceptLoop(socket: ServerSocket) {
        try {
            while (!socket.isClosed) {
                val client = socket.accept()
                thread(name = "PhoneHubFtpSession") { Session(client).run() }
            }
        } catch (_: IOException) {
        }
    }

    /** One control connection. */
    private class Session(private val control: Socket) {
        private val out: OutputStream = BufferedOutputStream(control.getOutputStream())
        private var authed = false
        private var named = false
        private var cwd = "/"
        private var renameFrom: File? = null
        private var restart = 0L
        private var passive: ServerSocket? = null
        // SimpleDateFormat is not thread-safe: one set per session
        private val recent = SimpleDateFormat("MMM dd HH:mm", Locale.US)
        private val older = SimpleDateFormat("MMM dd  yyyy", Locale.US)
        private val mdtm = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

        private fun reply(code: Int, text: String) {
            out.write("$code $text\r\n".toByteArray(Charsets.UTF_8))
            out.flush()
        }

        /** Virtual absolute path ("/DCIM/x.jpg") for a command argument, ".." resolved inside the root. */
        private fun virtual(arg: String): String {
            val parts = ArrayList<String>()
            val full = if (arg.startsWith("/")) arg else "$cwd/$arg"
            for (part in full.split('/')) {
                when (part) {
                    "", "." -> Unit
                    ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                    else -> parts.add(part)
                }
            }
            return "/" + parts.joinToString("/")
        }

        private fun file(arg: String): File = File(root, virtual(arg))

        fun run() {
            try {
                control.tcpNoDelay = true
                reply(220, "Phone Hub")
                val reader = BufferedReader(InputStreamReader(control.getInputStream(), Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    lastActivity = System.currentTimeMillis()
                    val space = line.indexOf(' ')
                    val command = (if (space < 0) line else line.substring(0, space)).uppercase(Locale.ROOT)
                    val arg = if (space < 0) "" else line.substring(space + 1)
                    if (!handle(command, arg)) break
                }
            } catch (e: Exception) {
                Log.w(TAG, "Session ended", e)
            } finally {
                closePassive()
                try {
                    control.close()
                } catch (_: IOException) {
                }
            }
        }

        /** Returns false to end the session. */
        private fun handle(command: String, arg: String): Boolean {
            when (command) {
                "USER" -> {
                    named = arg == user
                    reply(331, "Password required")
                    return true
                }
                "PASS" -> {
                    authed = named && pass.isNotEmpty() && arg == pass
                    if (authed) reply(230, "Logged in") else reply(530, "Login incorrect")
                    return true
                }
                "QUIT" -> {
                    reply(221, "Bye")
                    return false
                }
                "FEAT" -> {
                    out.write("211-Features:\r\n UTF8\r\n EPSV\r\n PASV\r\n SIZE\r\n MDTM\r\n REST STREAM\r\n211 End\r\n".toByteArray())
                    out.flush()
                    return true
                }
                "SYST" -> {
                    reply(215, "UNIX Type: L8")
                    return true
                }
                "OPTS", "TYPE", "MODE", "STRU", "NOOP" -> {
                    reply(200, "OK")
                    return true
                }
            }
            if (!authed) {
                reply(530, "Please log in")
                return true
            }
            when (command) {
                "PWD", "XPWD" -> reply(257, "\"${cwd.replace("\"", "\"\"")}\" is the current directory")
                "CWD", "XCWD" -> {
                    val target = virtual(arg)
                    if (File(root, target).isDirectory) {
                        cwd = target
                        reply(250, "OK")
                    } else {
                        reply(550, "No such directory")
                    }
                }
                "CDUP", "XCUP" -> {
                    cwd = virtual("..")
                    reply(250, "OK")
                }
                "PASV" -> openPassive()?.let { reply(227, "Entering Passive Mode (127,0,0,1,${it shr 8},${it and 0xFF})") }
                "EPSV" -> openPassive()?.let { reply(229, "Entering Extended Passive Mode (|||$it|)") }
                "PORT", "EPRT" -> reply(502, "Active mode is not supported")
                "LIST", "NLST" -> list(arg, names = command == "NLST")
                "SIZE" -> file(arg).let { if (it.isFile) reply(213, it.length().toString()) else reply(550, "Not a file") }
                "MDTM" -> file(arg).let {
                    if (it.exists()) reply(213, mdtm.format(Date(it.lastModified()))) else reply(550, "No such file")
                }
                "REST" -> {
                    restart = arg.trim().toLongOrNull() ?: 0L
                    reply(350, "Restarting at $restart")
                }
                "RETR" -> retrieve(file(arg))
                "STOR" -> store(file(arg), append = false)
                "APPE" -> store(file(arg), append = true)
                "DELE" -> file(arg).let { if (it.isFile && it.delete()) reply(250, "Deleted") else reply(550, "Cannot delete") }
                "RMD", "XRMD" -> file(arg).let {
                    if (it.isDirectory && it.delete()) reply(250, "Removed") else reply(550, "Cannot remove directory")
                }
                "MKD", "XMKD" -> file(arg).let {
                    if (it.mkdirs()) reply(257, "\"${virtual(arg).replace("\"", "\"\"")}\" created") else reply(550, "Cannot create directory")
                }
                "RNFR" -> file(arg).let {
                    if (it.exists()) {
                        renameFrom = it
                        reply(350, "Ready for RNTO")
                    } else {
                        reply(550, "No such file")
                    }
                }
                "RNTO" -> {
                    val from = renameFrom
                    renameFrom = null
                    val to = file(arg)
                    if (from != null && from.renameTo(to)) {
                        scan(to)
                        reply(250, "Renamed")
                    } else {
                        reply(553, "Cannot rename")
                    }
                }
                "SITE" -> if (arg.uppercase(Locale.ROOT).startsWith("CHMOD")) reply(200, "OK") else reply(502, "Not implemented")
                "ALLO" -> reply(202, "Not needed")
                "ABOR" -> {
                    closePassive()
                    reply(226, "Aborted")
                }
                else -> reply(502, "Not implemented")
            }
            return true
        }

        private fun closePassive() {
            try {
                passive?.close()
            } catch (_: IOException) {
            }
            passive = null
        }

        /** Opens the data listener on a free port of the forwarded range; null (and 425) when none is free. */
        private fun openPassive(): Int? {
            closePassive()
            for (port in PASSIVE_FIRST..PASSIVE_LAST) {
                try {
                    val socket = ServerSocket(port, 1, InetAddress.getLoopbackAddress())
                    socket.soTimeout = 15_000
                    passive = socket
                    return port
                } catch (_: IOException) {
                }
            }
            reply(425, "No data port available")
            return null
        }

        /** Runs `body` over the data connection, with the 150/226 replies around it. */
        private fun withData(body: (Socket) -> Unit) {
            val listener = passive
            if (listener == null) {
                reply(425, "Use PASV or EPSV first")
                return
            }
            reply(150, "Opening data connection")
            try {
                listener.accept().use { data ->
                    data.sendBufferSize = BUFFER
                    data.receiveBufferSize = BUFFER
                    body(data)
                }
                reply(226, "Transfer complete")
            } catch (e: SocketTimeoutException) {
                reply(425, "No data connection")
            } catch (e: IOException) {
                reply(426, "Transfer aborted")
            } finally {
                closePassive()
                restart = 0L
            }
        }

        private fun list(arg: String, names: Boolean) {
            // "LIST -la /path": options are for a real ls; keep only the path
            val path = arg.split(' ').filter { it.isNotEmpty() && !it.startsWith("-") }.joinToString(" ")
            val target = file(path)
            if (!target.exists()) {
                reply(550, "No such file or directory")
                return
            }
            val entries = if (target.isDirectory) (target.listFiles() ?: emptyArray()) else arrayOf(target)
            withData { data ->
                val writer = BufferedOutputStream(data.getOutputStream(), 64 * 1024)
                val now = System.currentTimeMillis()
                for (entry in entries) {
                    val line = if (names) {
                        entry.name
                    } else {
                        val modified = entry.lastModified()
                        // ls convention: time for the last six months, year otherwise
                        val stamp = (if (now - modified < HALF_YEAR_MS && modified <= now) recent else older).format(Date(modified))
                        val mode = if (entry.isDirectory) "drwxrwxr-x" else "-rw-rw-r--"
                        "$mode 1 phone phone ${if (entry.isDirectory) 4096 else entry.length()} $stamp ${entry.name}"
                    }
                    writer.write((line + "\r\n").toByteArray(Charsets.UTF_8))
                }
                writer.flush()
            }
        }

        private fun retrieve(source: File) {
            if (!source.isFile) {
                reply(550, "Not a file")
                return
            }
            val offset = restart
            withData { data ->
                FileInputStream(source).use { input ->
                    if (offset > 0) input.channel.position(offset)
                    val output = data.getOutputStream()
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        lastActivity = System.currentTimeMillis()
                    }
                    output.flush()
                }
            }
        }

        private fun store(target: File, append: Boolean) {
            val offset = restart
            target.parentFile?.mkdirs()
            withData { data ->
                RandomAccessFile(target, "rw").use { file ->
                    when {
                        append -> file.seek(file.length())
                        offset > 0 -> file.seek(offset)
                        else -> file.setLength(0)
                    }
                    val input = BufferedInputStream(data.getInputStream(), BUFFER)
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        file.write(buffer, 0, n)
                        lastActivity = System.currentTimeMillis()
                    }
                }
            }
            scan(target)
        }

        /** New photos and music should show up in the gallery / players right away. */
        private fun scan(target: File) {
            MediaScannerConnection.scanFile(appContext, arrayOf(target.absolutePath), null, null)
        }
    }

    const val TAG = "PhoneHub/Ftp"
    private const val PREFS = "phonehub_ftp"
    const val CHANNEL = "phonehub_ftp"
    const val NOTIFICATION_ID = 4712
    private const val BUFFER = 256 * 1024
    const val IDLE_MS = 20 * 60 * 1000L
    private const val HALF_YEAR_MS = 182L * 24 * 3600 * 1000
    const val DEFAULT_PORT = 17340
    const val PASSIVE_FIRST = 17341
    const val PASSIVE_LAST = 17348
    const val ACTION_STOP = "ro.necta.phonehub.STOP_FTP"
}

/**
 * The laptop's way in over ADB: hands the login to [PhoneFtp] and starts it.
 *   am start-foreground-service -n ro.necta.phonehub/org.kde.kdeconnect.phonehub.PhoneFtpService \
 *      --es user phone --es pass <token>
 * Protected by android.permission.DUMP (only ADB/system can start it). With a paired laptop
 * connected it finishes at once (the server keeps running in the app). Without one (cable only)
 * it stays in the foreground with a notification and stops after 20 minutes without commands.
 */
class PhoneFtpService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == PhoneFtp.ACTION_STOP) {
            // From the notification: the service is already in the foreground
            PhoneFtp.heldByService = false
            PhoneFtp.sync(this)
            finish()
            return START_NOT_STICKY
        }
        startInForeground()
        val pass = intent?.getStringExtra("pass")
        if (!pass.isNullOrEmpty()) {
            PhoneFtp.setCredentials(this, intent.getStringExtra("user") ?: "phone", pass)
        }
        if (!PhoneFtp.start(this) || PhoneFtp.linked()) {
            finish()
        } else if (!PhoneFtp.heldByService) {
            PhoneFtp.heldByService = true
            thread(name = "PhoneHubFtpIdle") { idleWatch() }
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun idleWatch() {
        while (PhoneFtp.heldByService) {
            Thread.sleep(30_000)
            if (PhoneFtp.linked() || System.currentTimeMillis() - PhoneFtp.lastActivity > PhoneFtp.IDLE_MS) {
                PhoneFtp.heldByService = false
                PhoneFtp.sync(this)
                stopSelf()
                return
            }
        }
    }

    override fun onDestroy() {
        if (PhoneFtp.heldByService) {
            PhoneFtp.heldByService = false
            PhoneFtp.sync(this)
        }
        super.onDestroy()
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(PhoneFtp.CHANNEL, "Files for the laptop", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, PhoneFtpService::class.java).setAction(PhoneFtp.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, PhoneFtp.CHANNEL)
            .setSmallIcon(R.drawable.ic_device_laptop_32dp)
            .setContentTitle("The phone's files")
            .setContentText("The laptop can browse the phone's storage")
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Stop", stop)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(PhoneFtp.NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(PhoneFtp.NOTIFICATION_ID, notification)
        }
    }
}
