package com.example.proxyshare

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

/** Server SOCKS5 (hanya perintah CONNECT). Koneksi keluar dibuat oleh HP itu sendiri. */
class ProxyService : Service() {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val EXTRA_PORT = "port"
        const val EXTRA_ALL = "all"
        @Volatile var running = false
    }

    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServer(); stopForeground(true); stopSelf()
            return START_NOT_STICKY
        }
        val port = intent?.getIntExtra(EXTRA_PORT, 1080) ?: 1080
        val all = intent?.getBooleanExtra(EXTRA_ALL, false) ?: false
        startForeground(1, buildNotification(port))
        startServer(port, all)
        return START_STICKY
    }

    private fun buildNotification(port: Int): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("proxy", "Proxy", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "proxy")
        else Notification.Builder(this)
        return b.setContentTitle("ProxyShare aktif")
            .setContentText("SOCKS5 berjalan di port $port")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()
    }

    private fun startServer(port: Int, all: Boolean) {
        stopServer()
        pool.execute {
            try {
                val addr = if (all) InetAddress.getByName("0.0.0.0")
                else InetAddress.getByName("127.0.0.1")
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(addr, port))
                server = ss
                running = true
                while (!ss.isClosed) {
                    val c = ss.accept()
                    pool.execute { handle(c) }
                }
            } catch (_: Exception) {
            } finally {
                running = false
            }
        }
    }

    private fun stopServer() {
        try { server?.close() } catch (_: Exception) {}
        server = null
        running = false
    }

    override fun onDestroy() {
        stopServer()
        pool.shutdownNow()
        super.onDestroy()
    }

    private fun readFully(i: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = i.read(buf, off, n - off)
            if (r < 0) throw java.io.IOException("EOF")
            off += r
        }
        return buf
    }

    private fun handle(client: Socket) {
        var remote: Socket? = null
        try {
            client.soTimeout = 15000
            val cin = client.getInputStream()
            val cout = client.getOutputStream()

            // Handshake
            val head = readFully(cin, 2)
            if (head[0].toInt() != 5) return
            readFully(cin, head[1].toInt() and 0xFF)
            cout.write(byteArrayOf(5, 0)); cout.flush()

            // Request
            val req = readFully(cin, 4)
            if (req[0].toInt() != 5 || req[1].toInt() != 1) {
                cout.write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0)); return
            }
            val host = when (req[3].toInt()) {
                1 -> InetAddress.getByAddress(readFully(cin, 4)).hostAddress
                3 -> String(readFully(cin, readFully(cin, 1)[0].toInt() and 0xFF))
                4 -> InetAddress.getByAddress(readFully(cin, 16)).hostAddress
                else -> { cout.write(byteArrayOf(5, 8, 0, 1, 0, 0, 0, 0, 0, 0)); return }
            }
            val pb = readFully(cin, 2)
            val port = ((pb[0].toInt() and 0xFF) shl 8) or (pb[1].toInt() and 0xFF)

            try {
                remote = Socket()
                remote.connect(InetSocketAddress(host, port), 10000)
            } catch (e: Exception) {
                cout.write(byteArrayOf(5, 4, 0, 1, 0, 0, 0, 0, 0, 0)); return
            }
            cout.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); cout.flush()
            client.soTimeout = 0

            val r = remote
            pool.execute { pipe(r.getInputStream(), cout, client, r) }
            pipe(cin, r.getOutputStream(), client, r)
        } catch (_: Exception) {
        } finally {
            try { client.close() } catch (_: Exception) {}
            try { remote?.close() } catch (_: Exception) {}
        }
    }

    private fun pipe(i: InputStream, o: OutputStream, a: Socket, b: Socket) {
        val buf = ByteArray(16384)
        try {
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                o.write(buf, 0, n); o.flush()
            }
        } catch (_: Exception) {
        } finally {
            try { a.close() } catch (_: Exception) {}
            try { b.close() } catch (_: Exception) {}
        }
    }
}
