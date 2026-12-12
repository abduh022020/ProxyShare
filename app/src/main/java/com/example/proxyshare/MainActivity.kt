package com.example.proxyshare

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.*
import java.net.NetworkInterface

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var portInput: EditText
    private lateinit var allBox: CheckBox
    private lateinit var btn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        portInput = EditText(this).apply { setText("1080"); hint = "Port" }
        allBox = CheckBox(this).apply {
            text = "Izinkan perangkat lain di jaringan (0.0.0.0)"
        }
        btn = Button(this)
        status = TextView(this).apply { setPadding(0, pad, 0, 0) }
        root.addView(portInput); root.addView(allBox); root.addView(btn); root.addView(status)
        setContentView(root)

        btn.setOnClickListener {
            if (ProxyService.running) {
                startService(Intent(this, ProxyService::class.java).setAction(ProxyService.ACTION_STOP))
            } else {
                val i = Intent(this, ProxyService::class.java)
                    .setAction(ProxyService.ACTION_START)
                    .putExtra(ProxyService.EXTRA_PORT, portInput.text.toString().toIntOrNull() ?: 1080)
                    .putExtra(ProxyService.EXTRA_ALL, allBox.isChecked)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            }
            btn.postDelayed({ refresh() }, 600)
        }
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        btn.text = if (ProxyService.running) "Hentikan proxy" else "Mulai proxy"
        val ips = try {
            NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
                .filter { !it.isLoopbackAddress && it.hostAddress?.contains(':') == false }
                .joinToString("\n") { it.hostAddress ?: "" }
        } catch (_: Exception) { "" }
        status.text = if (ProxyService.running)
            "Aktif.\nAlamat HP:\n$ips\n\nPakai sebagai SOCKS5 proxy."
        else "Tidak aktif."
    }
}
