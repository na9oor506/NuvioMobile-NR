package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamItem
import kotlin.concurrent.Volatile

/**
 * Per-playback display mode override when the user picks Dolby Vision vs HDR10/HDR
 * for a hybrid DV+HDR stream before playback starts.
 */
object PlaybackDisplayModeOverride {
    @Volatile
    var forceHdrForNextPlay: Boolean = false
}

private val HYBRID_DV_RE = Regex("""(?i)(\bdv\b|dovi|dolby[.\s-]*vision|dv\+hdr|dv\.hdr)""")
private val HYBRID_HDR_RE = Regex("""(?i)\b(hdr10\+|hdr10plus|hdr10|hdr|hlg)\b""")

fun StreamItem.isHybridDvAndHdr(): Boolean {
    val text = "${name.orEmpty()} ${title.orEmpty()} ${description.orEmpty()} ${behaviorHints.filename.orEmpty()}"
    return HYBRID_DV_RE.containsMatchIn(text) && HYBRID_HDR_RE.containsMatchIn(text)
}
