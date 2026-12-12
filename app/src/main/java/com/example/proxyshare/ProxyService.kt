package com.example.proxyshare

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

class ProxyService : Service() {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val EXTRA_PORT = "port"
        const val EXTRA_ALL = "all"
        const val EXTRA_USER = "user"
        const val EXTRA_PASS = "pass"
        const val EXTRA_CELL = "cell"
        const val EXTRA_TTL = "ttl"
        @Volatile var running = false
        @Volatile var lastError: String? = null

        private const val TTL_ADD =
            "iptables -t mangle -C POSTROUTING -j TTL --ttl-set 64 2>/dev/null || iptables -t mangle -A POSTROUTING -j TTL --ttl-set 64; " +
            "ip6tables -t mangle -C POSTROUTING -j HL --hl-set 64 2>/dev/null || ip6tables -t mangle -A POSTROUTING -j HL --hl-set 64"
        private const val TTL_DEL =
            "iptables -t mangle -D POSTROUTING -j TTL --ttl-set 64; ip6tables -t mangle -D POSTROUTING -j HL --hl-set 64"
    }

    private var server: ProxyServer? = null
    @Volatile private var cellNet: Network? = null
    private var cb: ConnectivityManager.NetworkCallback? = null
    private var wl: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var ttlOn = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        cleanup()
        val port = intent.getIntExtra(EXTRA_PORT, 1080)
        val cfg = ProxyConfig(
            port,
            intent.getBooleanExtra(EXTRA_ALL, false),
            intent.getStringExtra(EXTRA_USER) ?: "",
            intent.getStringExtra(EXTRA_PASS) ?: ""
        )
        val forceCell = intent.getBooleanExtra(EXTRA_CELL, false)
        val rootTtl = intent.getBooleanExtra(EXTRA_TTL, false)

        startForeground(1, buildNotification(port))
        Stats.reset()

        try {
            if (forceCell) requestCellular()
            val s = ProxyServer(cfg) { cellNet }
            s.start()
            server = s
            running = true
            lastError = null
        } catch (e: Exception) {
            lastError = e.message ?: e.toString()
            shutdown()
            return START_NOT_STICKY
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "proxyshare:cpu").also { it.acquire() }
        @Suppress("DEPRECATION")
        wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "proxyshare:wifi")
            .also { it.acquire() }

        if (rootTtl) {
            ttlOn = true
            Thread { su(TTL_ADD) }.start()
        }
        return START_NOT_STICKY
    }

    private fun requestCellular() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { cellNet = network }
            override fun onLost(network: Network) { if (cellNet == network) cellNet = null }
        }
        cb = callback
        cm.requestNetwork(req, callback)
    }

    private fun su(cmd: String) {
        try {
            Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor()
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(port: Int): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel("proxy", "Proxy", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopPi = PendingIntent.getService(
            this, 0,
            Intent(this, ProxyService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "proxy")
        else Notification.Builder(this)
        @Suppress("DEPRECATION")
        return b.setContentTitle("ProxyShare aktif")
            .setContentText("SOCKS5 + HTTP proxy di port $port")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi)
            .setOngoing(true)
            .build()
    }

    private fun cleanup() {
        try { server?.stop() } catch (_: Exception) {}
        server = null
        cb?.let {
            try {
                (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
                    .unregisterNetworkCallback(it)
            } catch (_: Exception) {}
        }
        cb = null
        cellNet = null
        try { wl?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        try { wifiLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        wl = null
        wifiLock = null
        if (ttlOn) { ttlOn = false; Thread { su(TTL_DEL) }.start() }
        running = false
    }

    private fun shutdown() {
        cleanup()
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }
}
