package com.example.proxyshare

import android.app.*
import android.content.*
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.IBinder

/**
 * Membuat grup WiFi Direct (HP jadi "group owner"). Perangkat lain menyambung ke jaringan
 * DIRECT-xx-ProxyShare ini, lalu memakai alamat HP sebagai proxy HTTP/SOCKS (ProxyServer),
 * sama seperti mode Wi-Fi biasa, hanya lewat antarmuka P2P, bukan router/hotspot sistem.
 * Catatan: Android tidak mengizinkan aplikasi non-sistem mengatur SSID/password grup P2P
 * di versi modern (dibuat otomatis oleh sistem), jadi "kustomisasi nama" hanya berlaku
 * untuk label yang ditampilkan di aplikasi, bukan SSID asli jaringan.
 */
class WifiDirectService : Service() {

    companion object {
        const val ACTION_START = "wd_start"
        const val ACTION_STOP = "wd_stop"
        @Volatile var groupInfo: WifiP2pGroup? = null
        @Volatile var status: String = "Not available"
    }

    private var manager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION) {
                manager?.requestGroupInfo(channel) { g ->
                    groupInfo = g
                    status = if (g != null) "WiFi Direct Ready: ${g.networkName}" else "Not available"
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopGroup(); stopForeground(true); stopSelf(); return START_NOT_STICKY
        }
        startForeground(2, notif("Menyiapkan WiFi Direct..."))
        manager = getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
        channel = manager?.initialize(this, mainLooper, null)
        registerReceiver(receiver, IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION))
        manager?.createGroup(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                status = "WiFi Direct Ready"
                manager?.requestGroupInfo(channel) { g -> groupInfo = g }
            }
            override fun onFailure(reason: Int) {
                status = "WiFi Direct gagal (kode $reason). HP ini mungkin tidak mendukung mode Group Owner."
            }
        })
        return START_STICKY
    }

    private fun stopGroup() {
        manager?.removeGroup(channel, null)
        groupInfo = null
        status = "Not available"
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
    }

    private fun notif(text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("wd", "WiFi Direct", NotificationManager.IMPORTANCE_LOW))
        }
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "wd") else Notification.Builder(this)
        @Suppress("DEPRECATION")
        return b.setContentTitle("ProxyShare – WiFi Direct")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true).build()
    }

    override fun onDestroy() { stopGroup(); super.onDestroy() }
}
