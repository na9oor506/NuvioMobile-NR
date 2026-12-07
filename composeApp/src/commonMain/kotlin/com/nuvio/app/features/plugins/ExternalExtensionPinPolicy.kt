package com.nuvio.app.features.plugins

internal enum class ExternalExtensionPinDecision {
    ALLOW_FIRST_INSTALL,
    ALLOW_MATCH,
    ALLOW_VERSION_BUMP,
    REJECT_HASH_MISMATCH,
}

/**
 * Pure policy deciding whether a downloaded external `.cs3` binary can be installed
 * given the previously pinned SHA-256 and version.
 */
internal fun evaluateExternalExtensionPin(
    previousSha256: String?,
    previousVersion: Int?,
    newSha256: String,
    expectedVersion: Int?,
): ExternalExtensionPinDecision {
    if (previousSha256 == null) return ExternalExtensionPinDecision.ALLOW_FIRST_INSTALL
    if (previousSha256 == newSha256) return ExternalExtensionPinDecision.ALLOW_MATCH
    val isVersionBump = expectedVersion != null && previousVersion != null && expectedVersion > previousVersion
    return if (isVersionBump) {
        ExternalExtensionPinDecision.ALLOW_VERSION_BUMP
    } else {
        ExternalExtensionPinDecision.REJECT_HASH_MISMATCH
    }
}
