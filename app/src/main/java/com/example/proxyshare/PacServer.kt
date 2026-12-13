package com.example.proxyshare

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.Executors

/**
 * Server HTTP mini khusus menyajikan berkas proxy.pac, supaya komputer cukup mengarahkan
 * "automatic proxy configuration URL" ke http://<ip-hp>:<port>/proxy.pac lalu semua trafik
 * browser otomatis lewat proxy ProxyShare (HTTP/SOCKS di port lain).
 */
class PacServer(private val httpPort: Int, private val proxyHost: String, private val proxyPort: Int) {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start() {
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress("0.0.0.0", httpPort))
        server = ss
        pool.execute {
            try {
                while (!ss.isClosed) {
                    val c = ss.accept()
                    pool.execute {
                        try {
                            c.getInputStream().bufferedReader().readLine()
                            val body = pac()
                            c.getOutputStream().write(
                                ("HTTP/1.1 200 OK\r\n" +
                                 "Content-Type: application/x-ns-proxy-autoconfig\r\n" +
                                 "Content-Length: ${body.toByteArray().size}\r\n" +
                                 "Connection: close\r\n\r\n" + body).toByteArray()
                            )
                        } catch (_: Exception) {
                        } finally {
                            try { c.close() } catch (_: Exception) {}
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun pac(): String = """
        function FindProxyForURL(url, host) {
            if (isPlainHostName(host) || isInNet(host, "127.0.0.0", "255.0.0.0")) {
                return "DIRECT";
            }
            return "PROXY $proxyHost:$proxyPort; DIRECT";
        }
    """.trimIndent()

    fun stop() {
        try { server?.close() } catch (_: Exception) {}
        pool.shutdownNow()
    }
}
