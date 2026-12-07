package com.nuvio.app.core.network.dpi

import android.util.Base64
import android.util.Log
import com.nuvio.app.core.network.IPv4FirstDns

import okhttp3.Dns
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Smart DNS resolver that uses the configured DNS (IPv4FirstDns()) first, and automatically falls back
 * to direct-IP DNS-over-HTTPS (Cloudflare 1.1.1.1 / Google 8.8.8.8) when a domain is poisoned
 * or blocked by ISP DNS (UnknownHostException). Remembers DNS-blocked hosts in-memory so
 * subsequent lookups skip the poisoned system DNS immediately.
 */
class SmartDpiDns(
    private val primary: Dns = IPv4FirstDns(),
    private val onDnsBlockedLearned: ((String) -> Unit)? = null
) : Dns {

    private data class CacheEntry(val addresses: List<InetAddress>, val expiresAtMs: Long)

    private val dohCache = ConcurrentHashMap<String, CacheEntry>()
    private val dnsBlockedHosts = ConcurrentHashMap.newKeySet<String>()
    private val rnd = SecureRandom()

    fun markDnsBlocked(host: String) {
        dnsBlockedHosts.add(normalizeHost(host))
    }

    override fun lookup(hostname: String): List<InetAddress> {
        if (isLocalName(hostname)) return primary.lookup(hostname)
        val key = normalizeHost(hostname)

        if (key in dnsBlockedHosts) {
            resolveDoh(key)?.let { return it }
        }

        val systemResult = try {
            primary.lookup(hostname)
        } catch (_: UnknownHostException) {
            emptyList()
        }

        val ipv4First = systemResult.sortedBy { if (it is Inet4Address) 0 else 1 }
        if (ipv4First.isNotEmpty() && !isPoisonedAddress(ipv4First)) {
            return ipv4First
        }

        val dohAddresses = resolveDoh(key)
        if (!dohAddresses.isNullOrEmpty()) {
            if (dnsBlockedHosts.add(key)) {
                Log.i(TAG, "DNS block detected for $key â€” learned DoH resolution (${dohAddresses.first().hostAddress})")
                onDnsBlockedLearned?.invoke(key)
            }
            return dohAddresses
        }

        if (ipv4First.isNotEmpty()) return ipv4First
        throw UnknownHostException("Unable to resolve $hostname via system DNS or DoH")
    }

    private fun isPoisonedAddress(addresses: List<InetAddress>): Boolean {
        return addresses.all { addr ->
            val ip = addr.hostAddress ?: return@all true
            ip == "0.0.0.0" || ip == "::" || ip == "127.0.0.1" || ip == "::1"
        }
    }

    fun resolveDoh(host: String): List<InetAddress>? {
        val key = normalizeHost(host)
        val now = System.currentTimeMillis()
        dohCache[key]?.let { if (it.expiresAtMs > now) return it.addresses }

        val providers = listOf(
            DohProvider("cloudflare-dns.com", "/dns-query", listOf("1.1.1.1", "1.0.0.1")),
            DohProvider("dns.google", "/dns-query", listOf("8.8.8.8", "8.8.4.4"))
        )

        for (provider in providers) {
            val (ips, ttl) = queryProvider(provider, key, 1)
            if (ips.isNotEmpty()) {
                val addrs = ips.mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
                if (addrs.isNotEmpty()) {
                    val ttlMs = ttl.coerceIn(60, 600) * 1000L
                    dohCache[key] = CacheEntry(addrs, now + ttlMs)
                    return addrs
                }
            }
        }
        return null
    }

    private data class DohProvider(val host: String, val path: String, val serverIps: List<String>)

    private fun queryProvider(provider: DohProvider, host: String, qtype: Int): Pair<List<String>, Int> {
        val id = rnd.nextInt(0x10000)
        val queryBytes = buildDnsQuery(id, host, qtype)
        val encoded = Base64.encodeToString(queryBytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val fullPath = "${provider.path}?dns=$encoded"
        val queue = LinkedBlockingQueue<Pair<List<String>, Int>>()

        for (ip in provider.serverIps) {
            Thread {
                queue.add(fetchDoh(ip, fullPath, provider.host, id, qtype))
            }.apply {
                isDaemon = true
                start()
            }
        }

        repeat(provider.serverIps.size) {
            val res = queue.poll(4500, TimeUnit.MILLISECONDS) ?: return emptyList<String>() to 0
            val filtered = res.first.filter { it != "0.0.0.0" && it != "::" && it != "127.0.0.1" }
            if (filtered.isNotEmpty()) return filtered to res.second
        }
        return emptyList<String>() to 0
    }

    private fun fetchDoh(ip: String, path: String, dohHost: String, id: Int, qtype: Int): Pair<List<String>, Int> {
        return try {
            val conn = URL("https://$ip$path").openConnection(Proxy.NO_PROXY) as HttpsURLConnection
            conn.hostnameVerifier = HostnameVerifier { _, session ->
                HttpsURLConnection.getDefaultHostnameVerifier().verify(dohHost, session)
            }
            conn.sslSocketFactory = SniSocketFactory(dohHost)
            conn.setRequestProperty("Host", dohHost)
            conn.setRequestProperty("Accept", "application/dns-message")
            conn.connectTimeout = 3500
            conn.readTimeout = 3500
            try {
                if (conn.responseCode == 200) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    parseDnsResponse(bytes, id, qtype)
                } else {
                    emptyList<String>() to 0
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            emptyList<String>() to 0
        }
    }

    private class SniSocketFactory(private val sniHost: String) : SSLSocketFactory() {
        private val base = getDefault() as SSLSocketFactory
        override fun getDefaultCipherSuites(): Array<String> = base.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = base.supportedCipherSuites
        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
            setSni(base.createSocket(s, sniHost, port, autoClose))
        override fun createSocket(host: String, port: Int): Socket = setSni(base.createSocket(host, port))
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            setSni(base.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: InetAddress, port: Int): Socket = setSni(base.createSocket(host, port))
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            setSni(base.createSocket(address, port, localAddress, localPort))

        private fun setSni(socket: Socket): Socket {
            if (socket is SSLSocket) {
                val params: SSLParameters = socket.sslParameters
                params.serverNames = listOf(SNIHostName(sniHost))
                socket.sslParameters = params
            }
            return socket
        }
    }

    private fun buildDnsQuery(id: Int, host: String, qtype: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val hdr = ByteBuffer.allocate(12)
        hdr.putShort(id.toShort())
        hdr.putShort(0x0100.toShort()) // standard query, recursion desired
        hdr.putShort(1) // QDCOUNT
        hdr.putShort(0) // ANCOUNT
        hdr.putShort(0) // NSCOUNT
        hdr.putShort(0) // ARCOUNT
        out.write(hdr.array())

        for (label in host.trimEnd('.').split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        val tail = ByteBuffer.allocate(4)
        tail.putShort(qtype.toShort())
        tail.putShort(1) // IN class
        out.write(tail.array())
        return out.toByteArray()
    }

    private fun parseDnsResponse(bytes: ByteArray, expectedId: Int, qtype: Int): Pair<List<String>, Int> {
        if (bytes.size < 12) return emptyList<String>() to 0
        val buf = ByteBuffer.wrap(bytes)
        val id = buf.short.toInt() and 0xFFFF
        if (id != expectedId) return emptyList<String>() to 0
        buf.short // flags
        val qdCount = buf.short.toInt() and 0xFFFF
        val anCount = buf.short.toInt() and 0xFFFF
        buf.short; buf.short // ns, ar

        repeat(qdCount) {
            skipName(buf)
            if (buf.remaining() < 4) return emptyList<String>() to 0
            buf.short; buf.short
        }

        val ips = mutableListOf<String>()
        var minTtl = 300
        repeat(anCount) {
            skipName(buf)
            if (buf.remaining() < 10) return ips to minTtl
            val type = buf.short.toInt() and 0xFFFF
            buf.short // class
            val ttl = buf.int
            val rdLength = buf.short.toInt() and 0xFFFF
            if (buf.remaining() < rdLength) return ips to minTtl
            val rdata = ByteArray(rdLength)
            buf.get(rdata)
            if (type == qtype && ((qtype == 1 && rdLength == 4) || (qtype == 28 && rdLength == 16))) {
                runCatching { InetAddress.getByAddress(rdata).hostAddress }.getOrNull()?.let { ip ->
                    ips.add(ip)
                    if (ttl in 1 until minTtl) minTtl = ttl
                }
            }
        }
        return ips to minTtl
    }

    private fun skipName(buf: ByteBuffer) {
        while (buf.hasRemaining()) {
            val len = buf.get().toInt() and 0xFF
            if (len == 0) return
            if ((len and 0xC0) == 0xC0) {
                if (buf.hasRemaining()) buf.get()
                return
            }
            val skip = minOf(len, buf.remaining())
            buf.position(buf.position() + skip)
        }
    }

    companion object {
        private const val TAG = "SmartDpiDns"
        fun normalizeHost(host: String): String {
            val trimmed = host.trim()
            val stripped = when {
                trimmed.startsWith("[") -> trimmed.substringAfter("[").substringBefore("]")
                trimmed.count { it == ':' } == 1 -> trimmed.substringBefore(':')
                else -> trimmed
            }
            return stripped.trimEnd('.').lowercase()
        }
    }
}

internal fun isLocalName(host: String): Boolean {
    val h = host.trim().lowercase().trimEnd('.')
    if (h == "localhost" || h.endsWith(".local") || h.endsWith(".internal") || h == "::1" || h == "[::1]") {
        return true
    }
    return isPrivateOrLoopbackIpv4Literal(h)
}

private fun isPrivateOrLoopbackIpv4Literal(host: String): Boolean {
    val parts = host.split('.')
    if (parts.size != 4) return false
    val octets = parts.map { it.toIntOrNull() ?: return false }
    if (octets.any { it !in 0..255 }) return false
    val a = octets[0]
    val b = octets[1]
    return when {
        a == 127 -> true
        a == 10 -> true
        a == 172 && b in 16..31 -> true
        a == 192 && b == 168 -> true
        a == 169 && b == 254 -> true
        else -> false
    }
}
