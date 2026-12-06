package com.nuvio.app.features.plugins

import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

private val HTTP_CODE = Regex("""(?i)\b(?:http|code|status)\D{0,12}([45]\d\d)\b""")

internal actual fun classifyPluginFailure(error: Throwable): Pair<PluginRunReason, Int?> {
    var current: Throwable? = error
    while (current != null) {
        val msg = current.message.orEmpty()
        if (msg.contains("timeout", ignoreCase = true) || msg.contains("timed out", ignoreCase = true)) {
            return PluginRunReason.TIMEOUT to null
        }
        HTTP_CODE.find(msg)?.let { return PluginRunReason.HTTP to it.groupValues[1].toInt() }
        current = current.cause?.takeIf { it !== current }
    }
    return PluginRunReason.ERROR to null
}

internal actual fun currentTimeMs(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
