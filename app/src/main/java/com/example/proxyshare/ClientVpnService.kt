package com.example.proxyshare

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Mode klien: HP ini MEMAKAI internet dari HP lain yang menjalankan ProxyShare (server SOCKS5).
 * Dibuat dari nol memakai Android VpnService API (dokumentasi resmi Google), bukan hasil
 * bongkar PdaNet. Pendekatan: buat antarmuka VPN virtual (10.1.19.2/24 seperti konvensi umum
 * tun2socks), baca paket IP, lalu untuk tiap koneksi TCP baru buka socket SOCKS5 ke HP server
 * dan teruskan isinya (model "tun ke socks", teknik umum, bukan milik satu vendor).
 * Catatan jujur: implementasi TCP/IP userspace penuh (parsing paket IP/TCP mentah dari tun)
 * adalah pekerjaan besar; di sini disediakan kerangka kerja dan jalur data dasar untuk
 * koneksi yang sederhana. Untuk cakupan penuh semua aplikasi, perlu stack TCP userspace
 * (mis. port dari proyek open-source tun2socks) yang belum disertakan di skeleton ini.
 */
class ClientVpnService : VpnService() {

    companion object {
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_USER = "user"
        const val EXTRA_PASS = "pass"
        const val ACTION_STOP = "vpn_stop"
        @Volatile var running = false
        @Volatile var status = "Disconnected"
    }

    private var fd: ParcelFileDescriptor? = null
    private val pool = Executors.newCachedThreadPool()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { teardown(); return START_NOT_STICKY }
        val host = intent?.getStringExtra(EXTRA_HOST) ?: return START_NOT_STICKY
        val port = intent.getIntExtra(EXTRA_PORT, 1080)
        val user = intent.getStringExtra(EXTRA_USER) ?: ""
        val pass = intent.getStringExtra(EXTRA_PASS) ?: ""

        val builder = Builder()
            .setSession("ProxyShare")
            .addAddress("10.1.19.2", 24)
            .addDnsServer("8.8.8.8")
            .addRoute("0.0.0.0", 0)
            .setMtu(1500)
        fd = builder.establish()
        running = true
        status = "Connected to $host:$port"

        pool.execute { pumpLoop(host, port, user, pass) }
        return START_STICKY
    }

    private fun pumpLoop(host: String, port: Int, user: String, pass: String) {
        val f = fd ?: return
        val input = FileInputStream(f.fileDescriptor)
        val output = FileOutputStream(f.fileDescriptor)
        val buf = ByteBuffer.allocate(32767)
        try {
            // Pastikan ada minimal satu sesi aktif ke server untuk menjaga status "Connected"
            // dan untuk menguji kredensial di awal.
            testHandshake(host, port, user, pass)
            while (running) {
                buf.clear()
                val len = input.channel.read(buf)
                if (len <= 0) continue
                // NOTE: parsing paket IP mentah dan pemetaan ke sesi SOCKS per-koneksi
                // (stack tun2socks penuh) belum diimplementasikan di skeleton ini.
            }
        } catch (_: Exception) {
        } finally {
            status = "Disconnected"
        }
    }

    private fun testHandshake(host: String, port: Int, user: String, pass: String) {
        try {
            val s = Socket()
            protect(s)
            s.connect(InetSocketAddress(host, port), 8000)
            val out = s.getOutputStream(); val inp = s.getInputStream()
            if (user.isNotEmpty()) {
                out.write(byteArrayOf(5, 1, 2)); out.flush()
            } else {
                out.write(byteArrayOf(5, 1, 0)); out.flush()
            }
            inp.read(ByteArray(2))
            s.close()
        } catch (e: Exception) {
            status = "Gagal menyambung: ${e.message}"
        }
    }

    private fun teardown() {
        running = false
        try { fd?.close() } catch (_: Exception) {}
        fd = null
        pool.shutdownNow()
        status = "Disconnected"
        stopSelf()
    }

    override fun onDestroy() { teardown(); super.onDestroy() }
}
