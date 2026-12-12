package com.example.proxyshare

import android.net.Network
import android.util.Base64
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class ProxyConfig(
    val port: Int,
    val allowOthers: Boolean,
    val user: String,
    val pass: String
) {
    val authRequired: Boolean get() = pass.isNotEmpty()
}

object Stats {
    val up = AtomicLong()
    val down = AtomicLong()
    val conns = AtomicInteger()
    fun reset() { up.set(0); down.set(0); conns.set(0) }
}

/**
 * Satu port melayani dua protokol (dideteksi dari byte pertama):
 *  - SOCKS5: CONNECT (TCP) dan UDP ASSOCIATE (UDP: DNS, game, VoIP), dengan/tanpa user+password
 *  - HTTP/HTTPS proxy: CONNECT dan permintaan HTTP biasa, dengan/tanpa Basic auth
 * Semua koneksi keluar dibuat oleh HP. Jika netProvider() mengembalikan Network seluler,
 * soket diikat ke jaringan itu (walau HP sedang tersambung Wi-Fi).
 */
class ProxyServer(private val cfg: ProxyConfig, private val netProvider: () -> Network?) {

    private val pool = Executors.newCachedThreadPool()
    @Volatile private var server: ServerSocket? = null

    fun start() {
        val addr = InetAddress.getByName(if (cfg.allowOthers) "0.0.0.0" else "127.0.0.1")
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(addr, cfg.port))
        server = ss
        pool.execute {
            try {
                while (!ss.isClosed) {
                    val c = ss.accept()
                    pool.execute { handle(c) }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun stop() {
        try { server?.close() } catch (_: Exception) {}
        pool.shutdownNow()
    }

    // ---------- util ----------

    private fun closeQ(s: Socket) { try { s.close() } catch (_: Exception) {} }

    private fun readN(i: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var o = 0
        while (o < n) {
            val r = i.read(b, o, n - o)
            if (r < 0) throw EOFException()
            o += r
        }
        return b
    }

    private fun resolve(host: String): InetAddress {
        val n = netProvider()
        return if (n != null) n.getAllByName(host).first() else InetAddress.getByName(host)
    }

    private fun connectRemote(host: String, port: Int): Socket {
        val s = Socket()
        try {
            val addr = resolve(host)
            netProvider()?.bindSocket(s)
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(addr, port), 10000)
            return s
        } catch (e: Exception) {
            closeQ(s)
            throw e
        }
    }

    private fun pump(i: InputStream, o: OutputStream, a: Socket, b: Socket, down: Boolean) {
        val buf = ByteArray(32768)
        try {
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                o.write(buf, 0, n)
                o.flush()
                if (down) Stats.down.addAndGet(n.toLong()) else Stats.up.addAndGet(n.toLong())
            }
        } catch (_: Exception) {
        } finally {
            closeQ(a); closeQ(b)
        }
    }

    private fun relay(client: Socket, cin: InputStream, cout: OutputStream, remote: Socket) {
        pool.execute { pump(remote.getInputStream(), cout, client, remote, true) }
        pump(cin, remote.getOutputStream(), client, remote, false)
    }

    // ---------- koneksi masuk ----------

    private fun handle(client: Socket) {
        Stats.conns.incrementAndGet()
        try {
            client.tcpNoDelay = true
            client.soTimeout = 20000
            val cin = BufferedInputStream(client.getInputStream(), 8192)
            val cout = client.getOutputStream()
            cin.mark(1)
            val first = cin.read()
            if (first < 0) return
            cin.reset()
            if (first == 5) socks(client, cin, cout) else http(client, cin, cout)
        } catch (_: Exception) {
        } finally {
            closeQ(client)
            Stats.conns.decrementAndGet()
        }
    }

    // ---------- SOCKS5 ----------

    private fun reply(out: OutputStream, code: Int, addr: ByteArray = ByteArray(4), port: Int = 0) {
        val m = ByteArray(10)
        m[0] = 5; m[1] = code.toByte(); m[2] = 0; m[3] = 1
        System.arraycopy(addr, 0, m, 4, 4)
        m[8] = (port shr 8).toByte(); m[9] = port.toByte()
        out.write(m); out.flush()
    }

    private fun readAddr(cin: InputStream, atyp: Int): Pair<String, Int>? {
        val host: String = when (atyp) {
            1 -> InetAddress.getByAddress(readN(cin, 4)).hostAddress ?: return null
            3 -> String(readN(cin, readN(cin, 1)[0].toInt() and 0xFF))
            4 -> InetAddress.getByAddress(readN(cin, 16)).hostAddress ?: return null
            else -> return null
        }
        val pb = readN(cin, 2)
        return Pair(host, ((pb[0].toInt() and 0xFF) shl 8) or (pb[1].toInt() and 0xFF))
    }

    private fun socks(client: Socket, cin: InputStream, cout: OutputStream) {
        val h = readN(cin, 2)
        val methods = readN(cin, h[1].toInt() and 0xFF)
        if (cfg.authRequired) {
            if (!methods.contains(2.toByte())) { cout.write(byteArrayOf(5, -1)); return }
            cout.write(byteArrayOf(5, 2)); cout.flush()
            val v = readN(cin, 2)
            val u = String(readN(cin, v[1].toInt() and 0xFF))
            val pl = readN(cin, 1)[0].toInt() and 0xFF
            val p = String(readN(cin, pl))
            if (u != cfg.user || p != cfg.pass) { cout.write(byteArrayOf(1, 1)); return }
            cout.write(byteArrayOf(1, 0))
        } else {
            cout.write(byteArrayOf(5, 0))
        }
        cout.flush()

        val req = readN(cin, 4)
        val cmd = req[1].toInt()
        val target = readAddr(cin, req[3].toInt())
        if (target == null) { reply(cout, 8); return }

        when (cmd) {
            1 -> {
                val r = try { connectRemote(target.first, target.second) }
                catch (e: Exception) { reply(cout, 5); return }
                reply(cout, 0)
                client.soTimeout = 0
                relay(client, cin, cout, r)
            }
            3 -> udpAssociate(client, cin, cout)
            else -> reply(cout, 7)
        }
    }

    private fun udpAssociate(client: Socket, cin: InputStream, cout: OutputStream) {
        val inSock = DatagramSocket(0, client.localAddress)   // bicara dengan klien
        val outSock = DatagramSocket()                        // bicara dengan internet
        try {
            netProvider()?.let { try { it.bindSocket(outSock) } catch (_: Exception) {} }
            val bnd = (client.localAddress as? Inet4Address)?.address ?: ByteArray(4)
            reply(cout, 0, bnd, inSock.localPort)
            client.soTimeout = 0
            val peer = AtomicReference<SocketAddress?>(null)

            pool.execute {
                try {
                    val buf = ByteArray(65535)
                    val p = DatagramPacket(buf, buf.size)
                    while (true) {
                        p.length = buf.size
                        inSock.receive(p)
                        if (p.address != client.inetAddress) continue
                        peer.set(p.socketAddress)
                        if (p.length < 10 || buf[2].toInt() != 0) continue
                        val dst: InetAddress
                        var off: Int
                        when (buf[3].toInt()) {
                            1 -> { dst = InetAddress.getByAddress(buf.copyOfRange(4, 8)); off = 8 }
                            4 -> { dst = InetAddress.getByAddress(buf.copyOfRange(4, 20)); off = 20 }
                            3 -> {
                                val l = buf[4].toInt() and 0xFF
                                dst = resolve(String(buf, 5, l)); off = 5 + l
                            }
                            else -> continue
                        }
                        val port = ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)
                        off += 2
                        outSock.send(DatagramPacket(buf, off, p.length - off, dst, port))
                        Stats.up.addAndGet((p.length - off).toLong())
                    }
                } catch (_: Exception) {
                }
            }

            pool.execute {
                try {
                    val buf = ByteArray(65535)
                    val p = DatagramPacket(buf, buf.size)
                    while (true) {
                        p.length = buf.size
                        outSock.receive(p)
                        val to = peer.get() ?: continue
                        val a = p.address.address
                        val hl = 4 + a.size + 2
                        val data = ByteArray(hl + p.length)
                        data[3] = (if (a.size == 4) 1 else 4).toByte()
                        System.arraycopy(a, 0, data, 4, a.size)
                        data[4 + a.size] = (p.port shr 8).toByte()
                        data[5 + a.size] = p.port.toByte()
                        System.arraycopy(buf, 0, data, hl, p.length)
                        inSock.send(DatagramPacket(data, data.size, to))
                        Stats.down.addAndGet(p.length.toLong())
                    }
                } catch (_: Exception) {
                }
            }

            // Asosiasi UDP hidup selama koneksi TCP kontrol terbuka
            try { while (cin.read() >= 0) { } } catch (_: Exception) {}
        } finally {
            inSock.close()
            outSock.close()
        }
    }

    // ---------- HTTP / HTTPS proxy ----------

    private fun readHead(cin: InputStream): String? {
        val sb = ByteArrayOutputStream()
        var m = 0
        while (sb.size() < 65536) {
            val c = cin.read()
            if (c < 0) return null
            sb.write(c)
            m = if ((c == 13 && (m == 0 || m == 2)) || (c == 10 && (m == 1 || m == 3))) m + 1
            else if (c == 13) 1 else 0
            if (m == 4) return sb.toString("ISO-8859-1")
        }
        return null
    }

    private fun authOk(headers: List<String>): Boolean {
        if (!cfg.authRequired) return true
        val line = headers.firstOrNull { it.startsWith("Proxy-Authorization:", ignoreCase = true) }
            ?: return false
        return try {
            val tok = line.substringAfter(":").trim().split(" ")
            tok.size == 2 && tok[0].equals("Basic", true) &&
                String(Base64.decode(tok[1], Base64.DEFAULT)) == "${cfg.user}:${cfg.pass}"
        } catch (_: Exception) {
            false
        }
    }

    private fun httpError(out: OutputStream, status: String, extra: String = "") {
        out.write("HTTP/1.1 $status\r\n${extra}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        out.flush()
    }

    private fun http(client: Socket, cin: BufferedInputStream, cout: OutputStream) {
        val head = readHead(cin) ?: return
        val lines = head.split("\r\n")
        val parts = lines[0].split(" ")
        if (parts.size < 3) return
        val method = parts[0]
        val target = parts[1]
        val ver = parts[2]
        val headers = lines.drop(1).filter { it.isNotEmpty() }

        if (!authOk(headers)) {
            httpError(cout, "407 Proxy Authentication Required",
                "Proxy-Authenticate: Basic realm=\"ProxyShare\"\r\n")
            return
        }

        if (method.equals("CONNECT", true)) {
            val host = target.substringBeforeLast(":").trim('[', ']')
            val port = target.substringAfterLast(":", "443").toIntOrNull() ?: 443
            val r = try { connectRemote(host, port) }
            catch (e: Exception) { httpError(cout, "502 Bad Gateway"); return }
            cout.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
            cout.flush()
            client.soTimeout = 0
            relay(client, cin, cout, r)
            return
        }

        val url = try { URI(target) } catch (_: Exception) { null }
        if (url == null || url.host == null) { httpError(cout, "400 Bad Request"); return }
        val port = if (url.port > 0) url.port else 80
        val path = (url.rawPath.orEmpty().ifEmpty { "/" }) +
            (if (url.rawQuery != null) "?" + url.rawQuery else "")
        val r = try { connectRemote(url.host, port) }
        catch (e: Exception) { httpError(cout, "502 Bad Gateway"); return }

        val sb = StringBuilder("$method $path $ver\r\n")
        for (hd in headers) {
            val name = hd.substringBefore(":").trim().lowercase()
            if (name == "proxy-connection" || name == "proxy-authorization" || name == "connection") continue
            sb.append(hd).append("\r\n")
        }
        sb.append("Connection: close\r\n\r\n")
        r.getOutputStream().write(sb.toString().toByteArray())
        r.getOutputStream().flush()
        client.soTimeout = 0
        relay(client, cin, cout, r)
    }
}
