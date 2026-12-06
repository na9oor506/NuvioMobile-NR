package com.nuvio.app.core.network.dpi

import androidx.annotation.Keep

/**
 * In-process ByeDPI SOCKS5 proxy native bridge.
 */
@Keep
object ByeDpiNative {
    @Volatile
    private var loaded = false

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        return synchronized(this) {
            if (loaded) return@synchronized true
            try {
                System.loadLibrary("nuvio_byedpi")
                loaded = true
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun start(args: Array<String>): Int {
        if (!ensureLoaded()) return -1
        return jniStartProxy(args)
    }

    fun stop(): Int {
        if (!loaded) return -1
        return jniStopProxy()
    }

    private external fun jniStartProxy(args: Array<String>): Int
    private external fun jniStopProxy(): Int
}
