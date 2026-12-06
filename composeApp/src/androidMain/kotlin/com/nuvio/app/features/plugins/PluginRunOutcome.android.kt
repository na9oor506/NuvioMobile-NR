package com.nuvio.app.features.plugins

import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

private val HTTP_CODE = Regex("""(?i)\b(?:http|code|status)\D{0,12}([45]\d\d)\b""")

internal actual fun classifyPluginFailure(error: Throwable): Pair<PluginRunReason, Int?> {
    var current: Throwable? = error
    while (current != null) {
        if (current is LinkageError) return PluginRunReason.NEWER_LIBRARY to null
        when (current) {
            is InterruptedIOException -> return PluginRunReason.TIMEOUT to null
            is UnknownHostException, is ConnectException, is SSLException -> return PluginRunReason.UNREACHABLE to null
        }
        HTTP_CODE.find(current.message.orEmpty())?.let {
            return PluginRunReason.HTTP to it.groupValues[1].toInt()
        }
        current = current.cause?.takeIf { it !== current }
    }
    return PluginRunReason.ERROR to null
}

internal actual fun currentTimeMs(): Long = System.currentTimeMillis()
