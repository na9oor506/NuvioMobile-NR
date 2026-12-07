package com.nuvio.app.core.network.dpi

import android.content.Context
import android.util.Log
import com.nuvio.app.core.network.IPv4FirstDns

import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.SocketFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * In-process Smart DPI + DoH engine adapted from DpiSuite's ByeDPI + LearnedSites design.
 *
 * - Uses system/IPv4FirstDns() normally with zero overhead for unblocked sites.
 * - Automatically falls back to DoH (Cloudflare/Google) when ISP DNS blocks/poisons a host.
 * - On DPI connection resets/timeouts, automatically probes ByeDPI strategies in-process,
 *   saves the working strategy per host in `smart_dpi_learned.json`, and retries the request
 *   through the local SOCKS5 ByeDPI proxy without needing any external app or VPN service.
 */
object SmartDpiManager {
    private const val TAG = "SmartDpiManager"
    private const val LEARNED_FILE = "smart_dpi_learned.json"
    private const val FAILURE_COOLDOWN_MS = 5 * 60 * 1000L

    private val STRATEGIES = listOf(
        "-o1 -a1 -r-5+se",
        "-o1 -a1 -At,r,s,c -s1 -s5+s -s10+s -s15+s -s20+s -r1+s -a1",
        "-d1 -s1+s -d3+s -s6+s -d9+s -s12+s -d15+s -s20+s -d25+s -s30+s -d35+s -a1",
        "-s1 -q1 -Y -Ar -s5 -o1+s -At -f-1 -r1+s -As -s1 -o1+s -s-1 -An -b+500",
        "-o1 -a1 -At,r,s,c -f-1 -a1 -At,r,s,c -d1+sm -a1",
        "-d1 -Mh -a1",
        "-s1 -Mh,d,r -a1",
        "-o1 -d1 -Mh,d -a1"
    )

    data class LearnedDpiEntry(
        val host: String,
        val strategy: String?,
        val dnsBlocked: Boolean,
        val updatedAt: Long
    )

    private data class LearnedHost(
        val strategy: String? = null,
        val dnsBlocked: Boolean = false,
        val updatedAt: Long = System.currentTimeMillis()
    )

    fun learnedEntriesSnapshot(): List<LearnedDpiEntry> =
        learnedHosts.entries
            .map { (host, v) -> LearnedDpiEntry(host, v.strategy, v.dnsBlocked, v.updatedAt) }
            .sortedByDescending { it.updatedAt }

    fun learnedCount(): Int = learnedHosts.size

    @Synchronized
    fun clearAllLearned() {
        learnedHosts.clear()
        failedCooldowns.clear()
        appFilesDir?.let { File(it, LEARNED_FILE).delete() }
    }

    private val learnedHosts = ConcurrentHashMap<String, LearnedHost>()
    private val failedCooldowns = ConcurrentHashMap<String, Long>()
    private val hostLocks = ConcurrentHashMap<String, Any>()
    private val proxyRwLock = ReentrantReadWriteLock()
    private val probeLock = Any()

    @Volatile
    private var appFilesDir: File? = null

    @Volatile
    private var activeStrategy: String? = null

    @Volatile
    private var activePort: Int = 0

    @Volatile
    private var proxyThread: Thread? = null

    @Volatile
    private var lastSuccessfulStrategy: String? = null

    val dns: SmartDpiDns by lazy {
        SmartDpiDns(primary = IPv4FirstDns()) { host ->
            recordDnsBlocked(host)
        }
    }

    @Synchronized
    fun init(context: Context) {
        if (appFilesDir != null) return
        appFilesDir = context.applicationContext.filesDir
        loadLearnedHosts()
    }

    private fun normalizeKey(host: String): String {
        val clean = SmartDpiDns.normalizeHost(host)
        return if (clean.startsWith("www.") && clean.indexOf('.', 4) > 0) {
            clean.substring(4)
        } else {
            clean
        }
    }

    private fun findLearnedStrategy(host: String): String? {
        var h = normalizeKey(host)
        while (true) {
            learnedHosts[h]?.strategy?.takeIf { it.isNotBlank() }?.let { return it }
            val dot = h.indexOf('.')
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return null
            h = h.substring(dot + 1)
        }
    }

    private fun recordDnsBlocked(host: String) {
        val key = normalizeKey(host)
        val prev = learnedHosts[key]
        learnedHosts[key] = LearnedHost(
            strategy = prev?.strategy,
            dnsBlocked = true,
            updatedAt = System.currentTimeMillis()
        )
        saveLearnedHosts()
    }

    private fun recordDpiStrategy(host: String, strategy: String) {
        val key = normalizeKey(host)
        val prev = learnedHosts[key]
        learnedHosts[key] = LearnedHost(
            strategy = strategy,
            dnsBlocked = prev?.dnsBlocked == true,
            updatedAt = System.currentTimeMillis()
        )
        lastSuccessfulStrategy = strategy
        failedCooldowns.remove(key)
        saveLearnedHosts()
    }

    private fun clearDpiStrategy(host: String) {
        val key = normalizeKey(host)
        val prev = learnedHosts[key] ?: return
        if (prev.dnsBlocked) {
            learnedHosts[key] = prev.copy(strategy = null, updatedAt = System.currentTimeMillis())
        } else {
            learnedHosts.remove(key)
        }
        saveLearnedHosts()
    }

    private fun loadLearnedHosts() {
        val file = appFilesDir?.let { File(it, LEARNED_FILE) } ?: return
        if (!file.exists()) return
        try {
            val json = JSONObject(file.readText())
            val keys = json.keys()
            while (keys.hasNext()) {
                val host = keys.next()
                val obj = json.optJSONObject(host) ?: continue
                val strategy = obj.optString("strategy").takeIf { it.isNotBlank() }
                val dnsBlocked = obj.optBoolean("dnsBlocked", false)
                val updatedAt = obj.optLong("updatedAt", 0L)
                learnedHosts[host] = LearnedHost(strategy, dnsBlocked, updatedAt)
                if (dnsBlocked) {
                    dns.markDnsBlocked(host)
                }
            }
            Log.i(TAG, "Loaded ${learnedHosts.size} learned DPI/DNS hosts")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load $LEARNED_FILE: ${e.message}")
        }
    }

    @Synchronized
    private fun saveLearnedHosts() {
        val file = appFilesDir?.let { File(it, LEARNED_FILE) } ?: return
        try {
            val json = JSONObject()
            for ((host, entry) in learnedHosts) {
                val obj = JSONObject()
                if (!entry.strategy.isNullOrBlank()) obj.put("strategy", entry.strategy)
                if (entry.dnsBlocked) obj.put("dnsBlocked", true)
                obj.put("updatedAt", entry.updatedAt)
                json.put(host, obj)
            }
            file.writeText(json.toString())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save $LEARNED_FILE: ${e.message}")
        }
    }

    private fun isDpiFailure(error: Throwable): Boolean {
        return generateSequence(error) { it.cause }.any { t ->
            t is SocketException ||
                t is EOFException ||
                t is SSLHandshakeException ||
                t is SocketTimeoutException ||
                t is SSLException ||
                (t.message?.lowercase()?.let { msg ->
                    msg.contains("reset") || msg.contains("eof") ||
                        msg.contains("closed") || msg.contains("timed out") ||
                        msg.contains("handshake") || msg.contains("abort")
                } == true)
        }
    }

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    private fun ensureProxyRunning(strategy: String): Int? {
        proxyRwLock.read {
            val currentThread = proxyThread
            if (currentThread?.isAlive == true && activeStrategy == strategy && activePort > 0 && isPortOpen(activePort)) {
                return activePort
            }
        }
        return proxyRwLock.write {
            val currentThread = proxyThread
            if (currentThread?.isAlive == true && activeStrategy == strategy && activePort > 0 && isPortOpen(activePort)) {
                return@write activePort
            }

            stopProxyLocked()

            val port = runCatching { findFreePort() }.getOrNull() ?: return@write null
            val args = mutableListOf(
                "ciadpi",
                "--ip", "127.0.0.1",
                "--port", port.toString(),
                "-c", "1024",
                "-b", "65536"
            )
            args.addAll(strategy.trim().split(Regex("\\s+")).filter { it.isNotEmpty() })

            val t = Thread({
                try {
                    ByeDpiNative.start(args.toTypedArray())
                } catch (e: Throwable) {
                    Log.e(TAG, "ByeDPI exited with error: ${e.message}")
                }
            }, "nuvio-byedpi").apply {
                isDaemon = true
            }
            proxyThread = t
            activeStrategy = strategy
            activePort = port
            t.start()

            val deadline = System.currentTimeMillis() + 2500L
            while (System.currentTimeMillis() < deadline && t.isAlive) {
                if (isPortOpen(port)) {
                    Log.d(TAG, "ByeDPI listening on 127.0.0.1:$port with strategy: $strategy")
                    return@write port
                }
                try {
                    Thread.sleep(40)
                } catch (_: InterruptedException) {
                    break
                }
            }
            stopProxyLocked()
            null
        }
    }

    private fun stopProxyLocked() {
        val t = proxyThread
        if (t != null && t.isAlive) {
            ByeDpiNative.stop()
            try {
                t.join(800)
            } catch (_: InterruptedException) {
            }
        }
        proxyThread = null
        activeStrategy = null
        activePort = 0
        val staleClients = activeClients.values.toList()
        activeClients.clear()
        staleClients.forEach { client ->
            runCatching { client.connectionPool.evictAll() }
            runCatching { client.dispatcher.executorService.shutdown() }
        }
    }

    private fun isPortOpen(port: Int): Boolean {
        return try {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 150) }
            true
        } catch (_: Exception) {
            false
        }
    }

    private class Socks5SocketFactory(
        private val proxyPort: Int,
        private val dns: Dns
    ) : SocketFactory() {
        override fun createSocket(): Socket = Socks5Socket(proxyPort, dns)
        override fun createSocket(host: String, port: Int): Socket =
            createSocket().apply { connect(InetSocketAddress.createUnresolved(host, port), 15_000) }
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            createSocket(host, port)
        override fun createSocket(host: InetAddress, port: Int): Socket =
            createSocket().apply { connect(InetSocketAddress(host, port), 15_000) }
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            createSocket(address, port)
    }

    private class Socks5Socket(
        private val proxyPort: Int,
        private val dns: Dns
    ) : Socket() {
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            val inet = endpoint as? InetSocketAddress
                ?: throw IOException("Unsupported SocketAddress: $endpoint")
            val targetPort = inet.port
            val resolvedAddr = inet.address
                ?: dns.lookup(inet.hostString).let { addrs ->
                    addrs.firstOrNull { it is Inet4Address } ?: addrs.first()
                }
            val addrBytes = resolvedAddr.address

            super.connect(InetSocketAddress("127.0.0.1", proxyPort), timeout.coerceAtLeast(3000))
            val prevSoTimeout = soTimeout
            soTimeout = timeout.coerceAtLeast(3000)
            try {
                val out = getOutputStream()
                val inp = getInputStream()
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()

                val auth = ByteArray(2)
                readFully(inp, auth)
                if (auth[0] != 0x05.toByte() || auth[1] != 0x00.toByte()) {
                    throw IOException("SOCKS5 auth rejected: ${auth[0]}/${auth[1]}")
                }

                val atyp: Byte = if (addrBytes.size == 4) 0x01 else 0x04
                val req = ByteArray(4 + addrBytes.size + 2)
                req[0] = 0x05
                req[1] = 0x01
                req[2] = 0x00
                req[3] = atyp
                System.arraycopy(addrBytes, 0, req, 4, addrBytes.size)
                req[4 + addrBytes.size] = ((targetPort shr 8) and 0xFF).toByte()
                req[5 + addrBytes.size] = (targetPort and 0xFF).toByte()
                out.write(req)
                out.flush()

                val reply = ByteArray(4)
                readFully(inp, reply)
                if (reply[0] != 0x05.toByte() || reply[1] != 0x00.toByte()) {
                    throw IOException("SOCKS5 connect failed: rep=${reply[1]}")
                }
                val remLen = when (reply[3].toInt() and 0xFF) {
                    1 -> 4 + 2
                    4 -> 16 + 2
                    3 -> {
                        val l = inp.read()
                        if (l < 0) throw EOFException()
                        l + 2
                    }
                    else -> throw IOException("Unknown SOCKS5 atyp: ${reply[3]}")
                }
                if (remLen > 0) {
                    readFully(inp, ByteArray(remLen))
                }
            } finally {
                soTimeout = prevSoTimeout
            }
        }

        private fun readFully(inp: java.io.InputStream, buf: ByteArray) {
            var off = 0
            while (off < buf.size) {
                val n = inp.read(buf, off, buf.size - off)
                if (n < 0) throw EOFException("Unexpected EOF during SOCKS5 handshake")
                off += n
            }
        }
    }

    private fun probeStrategy(host: String, port: Int, strategy: String): Boolean {
        val resolvedPort = ensureProxyRunning(strategy) ?: return false
        return proxyRwLock.read {
            if (activeStrategy != strategy || activePort != resolvedPort) return@read false
            val probeClient = OkHttpClient.Builder()
                .dns(dns)
                .socketFactory(Socks5SocketFactory(resolvedPort, dns))
                .connectTimeout(5000, TimeUnit.MILLISECONDS)
                .readTimeout(5000, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()

            val req = Request.Builder()
                .url("https://$host:$port/")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                .get()
                .build()

            try {
                probeClient.newCall(req).execute().use { resp ->
                    resp.code in 200..499
                }
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun learnStrategyForHost(host: String, port: Int): String? {
        val key = normalizeKey(host)
        val lock = hostLocks.computeIfAbsent(key) { Any() }
        synchronized(lock) {
            findLearnedStrategy(host)?.let { return it }

            val cooldownUntil = failedCooldowns[key]
            if (cooldownUntil != null && System.currentTimeMillis() < cooldownUntil) {
                return null
            }

            if (!ByeDpiNative.ensureLoaded()) {
                Log.w(TAG, "libnuvio_byedpi.so not available; skipping DPI probe for $key")
                return null
            }

            // Ensure DNS resolves (via system or DoH) before probing DPI strategies.
            val canResolve = runCatching { dns.lookup(host).isNotEmpty() }.getOrDefault(false)
            if (!canResolve) {
                failedCooldowns[key] = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
                return null
            }

            val ordered = buildList {
                activeStrategy?.let { add(it) }
                lastSuccessfulStrategy?.let { if (it !in this) add(it) }
                STRATEGIES.forEach { if (it !in this) add(it) }
            }

            synchronized(probeLock) {
                findLearnedStrategy(host)?.let { return it }
                Log.i(TAG, "Probing ${ordered.size} ByeDPI strategies for blocked host: $host")
                for (strategy in ordered) {
                    if (probeStrategy(host, port, strategy)) {
                        Log.i(TAG, "Learned DPI bypass for $key -> $strategy")
                        recordDpiStrategy(host, strategy)
                        return strategy
                    }
                }
            }

            Log.w(TAG, "All DPI bypass strategies failed for $key; cooling down 5m")
            failedCooldowns[key] = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
            return null
        }
    }

    private val activeClients = ConcurrentHashMap<Pair<Int, Long>, OkHttpClient>()

    private fun bypassClientFor(port: Int, readTimeoutSeconds: Long, cookieJar: CookieJar): OkHttpClient {
        val base = activeClients.computeIfAbsent(port to readTimeoutSeconds) {
            OkHttpClient.Builder()
                .dns(dns)
                .socketFactory(Socks5SocketFactory(port, dns))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
        return if (cookieJar === CookieJar.NO_COOKIES) base
        else base.newBuilder().cookieJar(cookieJar).build()
    }

    private val IDEMPOTENT_METHODS = setOf("GET", "HEAD", "PUT", "DELETE", "OPTIONS", "TRACE")

    internal fun isPreSendFailure(error: Throwable): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 6) {
            when (current) {
                is ConnectException,
                is SSLHandshakeException -> return true
                is SocketTimeoutException -> {
                    val msg = current.message.orEmpty()
                    if (msg.contains("connect", ignoreCase = true) ||
                        msg.contains("failed to connect", ignoreCase = true)
                    ) {
                        return true
                    }
                }
            }
            current = current.cause
            depth++
        }
        return false
    }

    internal fun canRetryBypassRequest(
        method: String,
        isOneShotBody: Boolean,
        isPreSendFailure: Boolean,
    ): Boolean {
        if (isOneShotBody) return false
        if (method.uppercase() in IDEMPOTENT_METHODS) return true
        return isPreSendFailure
    }

    private fun canRetryRequest(request: Request, error: Throwable): Boolean =
        canRetryBypassRequest(
            method = request.method,
            isOneShotBody = request.body?.isOneShot() == true,
            isPreSendFailure = isPreSendFailure(error),
        )

    private fun executeViaBypass(
        request: Request,
        strategy: String,
        cookieJar: CookieJar
    ): Response {
        // Fast non-disruptive path: if ByeDPI is already running a working strategy,
        // try it first under readLock before switching strategies and restarting the proxy.
        val currentActivePort = proxyRwLock.read {
            if (proxyThread?.isAlive == true && activePort > 0 && isPortOpen(activePort)) activePort else 0
        }
        if (currentActivePort > 0 && activeStrategy != strategy) {
            try {
                return proxyRwLock.read {
                    bypassClientFor(currentActivePort, 15L, cookieJar).newCall(request).execute()
                }
            } catch (e: IOException) {
                if (!canRetryRequest(request, e)) throw e
                // Fall through to host's dedicated strategy
            }
        }

        val port = ensureProxyRunning(strategy)
            ?: throw IOException("Failed to start ByeDPI proxy for ${request.url.host}")
        return proxyRwLock.read {
            val effectivePort = if (activeStrategy == strategy && activePort > 0) activePort else port
            bypassClientFor(effectivePort, 20L, cookieJar).newCall(request).execute()
        }
    }

    fun interceptor(cookieJar: CookieJar = CookieJar.NO_COOKIES): Interceptor = Interceptor { chain ->
        val request = chain.request()
        val host = request.url.host
        if (!request.url.isHttps || isLocalName(host)) {
            return@Interceptor chain.proceed(request)
        }

        val knownStrategy = findLearnedStrategy(host)
        if (knownStrategy != null) {
            return@Interceptor try {
                executeViaBypass(request, knownStrategy, cookieJar)
            } catch (e: IOException) {
                if (isDpiFailure(e)) {
                    Log.w(TAG, "Saved strategy failed for $host, re-probing...")
                    clearDpiStrategy(host)
                    val newStrategy = learnStrategyForHost(host, request.url.port)
                    if (newStrategy != null && canRetryRequest(request, e)) {
                        return@Interceptor executeViaBypass(request, newStrategy, cookieJar)
                    }
                }
                throw e
            }
        }

        try {
            chain.proceed(request)
        } catch (e: IOException) {
            val dpi = isDpiFailure(e)
            Log.d(TAG, "Direct request failed for $host (dpi=$dpi): ${e.javaClass.simpleName}: ${e.message}")
            if (!dpi) throw e
            val learnedStrategy = learnStrategyForHost(host, request.url.port) ?: throw e
            if (!canRetryRequest(request, e)) throw e
            executeViaBypass(request, learnedStrategy, cookieJar)
        }
    }
}

