package com.example.proxyshare

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {

    private lateinit var portIn: EditText
    private lateinit var userIn: EditText
    private lateinit var passIn: EditText
    private lateinit var allBox: CheckBox
    private lateinit var cellBox: CheckBox
    private lateinit var ttlBox: CheckBox
    private lateinit var btn: Button
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val sp = getSharedPreferences("cfg", MODE_PRIVATE)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        portIn = EditText(this).apply {
            hint = "Port"; setText(sp.getString("port", "1080"))
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        userIn = EditText(this).apply { hint = "Username (opsional)"; setText(sp.getString("user", "")) }
        passIn = EditText(this).apply {
            hint = "Password (kosong = tanpa login)"; setText(sp.getString("pass", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        allBox = CheckBox(this).apply {
            text = "Izinkan perangkat lain di jaringan (Wi-Fi/hotspot/USB tether)"
            isChecked = sp.getBoolean("all", false)
        }
        cellBox = CheckBox(this).apply {
            text = "Paksa lewat data seluler (walau HP tersambung Wi-Fi)"
            isChecked = sp.getBoolean("cell", false)
        }
        ttlBox = CheckBox(this).apply {
            text = "Mode root: set TTL 64 (untuk hotspot/tethering bawaan Android)"
            isChecked = sp.getBoolean("ttl", false)
        }
        btn = Button(this)
        val battBtn = Button(this).apply { text = "Matikan optimasi baterai" }
        status = TextView(this).apply { setPadding(0, pad, 0, 0) }

        listOf(portIn, userIn, passIn, allBox, cellBox, ttlBox, btn, battBtn, status)
            .forEach { root.addView(it) }
        setContentView(ScrollView(this).apply { addView(root) })

        battBtn.setOnClickListener {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName"))
                )
            }
        }

        btn.setOnClickListener {
            if (ProxyService.running) {
                startService(Intent(this, ProxyService::class.java).setAction(ProxyService.ACTION_STOP))
            } else {
                val port = portIn.text.toString().toIntOrNull() ?: 1080
                sp.edit()
                    .putString("port", port.toString())
                    .putString("user", userIn.text.toString())
                    .putString("pass", passIn.text.toString())
                    .putBoolean("all", allBox.isChecked)
                    .putBoolean("cell", cellBox.isChecked)
                    .putBoolean("ttl", ttlBox.isChecked)
                    .apply()
                val i = Intent(this, ProxyService::class.java)
                    .setAction(ProxyService.ACTION_START)
                    .putExtra(ProxyService.EXTRA_PORT, port)
                    .putExtra(ProxyService.EXTRA_ALL, allBox.isChecked)
                    .putExtra(ProxyService.EXTRA_USER, userIn.text.toString())
                    .putExtra(ProxyService.EXTRA_PASS, passIn.text.toString())
                    .putExtra(ProxyService.EXTRA_CELL, cellBox.isChecked)
                    .putExtra(ProxyService.EXTRA_TTL, ttlBox.isChecked)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            }
        }
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { handler.removeCallbacks(tick); super.onPause() }

    private fun fmt(b: Long): String = when {
        b < 1024 -> "$b B"
        b < 1048576 -> "%.1f KB".format(b / 1024.0)
        b < 1073741824L -> "%.1f MB".format(b / 1048576.0)
        else -> "%.2f GB".format(b / 1073741824.0)
    }

    private fun addresses(): String = try {
        (NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList())
            .filter { it.isUp && !it.isLoopback }
            .flatMap { ni ->
                ni.inetAddresses.toList().filter { it is Inet4Address }
                    .map { "${ni.name}: ${it.hostAddress}" }
            }.joinToString("\n")
    } catch (_: Exception) { "" }

    private fun refresh() {
        val on = ProxyService.running
        btn.text = if (on) "Hentikan proxy" else "Mulai proxy"
        val err = ProxyService.lastError
        status.text = if (on) {
            "AKTIF (SOCKS5 + HTTP di port ${portIn.text})\n\n" +
                "Alamat HP:\n${addresses()}\n\n" +
                "Koneksi aktif: ${Stats.conns.get()}\n" +
                "Upload: ${fmt(Stats.up.get())}\nDownload: ${fmt(Stats.down.get())}"
        } else {
            "Tidak aktif." + (if (err != null) "\nError terakhir: $err" else "")
        }
    }
}
