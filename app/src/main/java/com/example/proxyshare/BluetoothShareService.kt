package com.example.proxyshare

import android.app.*
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Server Bluetooth RFCOMM. Perangkat lain memasangkan (pairing) lalu menyambung ke UUID ini;
 * setelah tersambung, data yang lewat socket Bluetooth diteruskan ke ProxyServer lokal
 * (127.0.0.1:port proxy) persis seperti klien TCP biasa. Jadi ini "proxy lewat Bluetooth",
 * bukan jaringan PAN/IP penuh (PAN profile tidak tersedia untuk aplikasi pihak ketiga).
 */
class BluetoothShareService : Service() {

    companion object {
        const val ACTION_START = "bt_start"
        const val ACTION_STOP = "bt_stop"
        const val EXTRA_PROXY_PORT = "proxy_port"
        val APP_UUID: UUID = UUID.fromString("8ce255c0-200a-11e0-ac64-0800200c9a66")
        @Volatile var status: String = "Bluetooth Not Ready"
    }

    private var serverSocket: BluetoothServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServer(); stopForeground(true); stopSelf(); return START_NOT_STICKY
        }
        val proxyPort = intent?.getIntExtra(EXTRA_PROXY_PORT, 1080) ?: 1080
        startForeground(3, notif("Bluetooth Ready"))
        status = "Bluetooth Ready"
        pool.execute { listenLoop(proxyPort) }
        return START_STICKY
    }

    private fun listenLoop(proxyPort: Int) {
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter() ?: run {
                status = "Bluetooth tidak tersedia di perangkat ini"; return
            }
            val ss = adapter.listenUsingInsecureRfcommWithServiceRecord("ProxyShare", APP_UUID)
            serverSocket = ss
            while (true) {
                val sock = ss.accept()
                pool.execute { handle(sock, proxyPort) }
            }
        } catch (e: Exception) {
            status = "Bluetooth dihentikan: ${e.message}"
        }
    }

    private fun handle(sock: BluetoothSocket, proxyPort: Int) {
        status = "Connected (Bluetooth)"
        var local: java.net.Socket? = null
        try {
            local = java.net.Socket("127.0.0.1", proxyPort)
            val a = sock.inputStream; val b = sock.outputStream
            val c = local.getInputStream(); val d = local.getOutputStream()
            val t = Thread { pump(a, d) }
            t.start()
            pump(c, b)
            t.join()
        } catch (_: Exception) {
        } finally {
            try { sock.close() } catch (_: Exception) {}
            try { local?.close() } catch (_: Exception) {}
            status = "Bluetooth Ready"
        }
    }

    private fun pump(i: InputStream, o: OutputStream) {
        val buf = ByteArray(8192)
        try {
            while (true) {
                val n = i.read(buf); if (n < 0) break
                o.write(buf, 0, n); o.flush()
            }
        } catch (_: Exception) {}
    }

    private fun stopServer() {
        try { serverSocket?.close() } catch (_: Exception) {}
        pool.shutdownNow()
        status = "Bluetooth Not Ready"
    }

    private fun notif(text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("bt", "Bluetooth", NotificationManager.IMPORTANCE_LOW))
        }
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "bt") else Notification.Builder(this)
        @Suppress("DEPRECATION")
        return b.setContentTitle("ProxyShare – Bluetooth").setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true).build()
    }

    override fun onDestroy() { stopServer(); super.onDestroy() }
}
