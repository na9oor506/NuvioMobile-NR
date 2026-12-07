package com.nuvio.app.features.plugins

import kotlin.test.Test
import kotlin.test.assertEquals

class ExternalExtensionPinPolicyTest {
    @Test
    fun `first install with no previous pin is allowed`() {
        assertEquals(
            ExternalExtensionPinDecision.ALLOW_FIRST_INSTALL,
            evaluateExternalExtensionPin(
                previousSha256 = null,
                previousVersion = null,
                newSha256 = "abc123",
                expectedVersion = 1,
            ),
        )
    }

    @Test
    fun `matching hash is allowed regardless of version`() {
        assertEquals(
            ExternalExtensionPinDecision.ALLOW_MATCH,
            evaluateExternalExtensionPin(
                previousSha256 = "abc123",
                previousVersion = 2,
                newSha256 = "abc123",
                expectedVersion = 2,
            ),
        )
    }

    @Test
    fun `changed hash with higher version is allowed as version bump`() {
        assertEquals(
            ExternalExtensionPinDecision.ALLOW_VERSION_BUMP,
            evaluateExternalExtensionPin(
                previousSha256 = "abc123",
                previousVersion = 2,
                newSha256 = "def456",
                expectedVersion = 3,
            ),
        )
    }

    @Test
    fun `changed hash with same version is rejected`() {
        assertEquals(
            ExternalExtensionPinDecision.REJECT_HASH_MISMATCH,
            evaluateExternalExtensionPin(
                previousSha256 = "abc123",
                previousVersion = 2,
                newSha256 = "def456",
                expectedVersion = 2,
            ),
        )
    }

    @Test
    fun `changed hash with lower version is rejected`() {
        assertEquals(
            ExternalExtensionPinDecision.REJECT_HASH_MISMATCH,
            evaluateExternalExtensionPin(
                previousSha256 = "abc123",
                previousVersion = 3,
                newSha256 = "def456",
                expectedVersion = 2,
            ),
        )
    }

    @Test
    fun `changed hash with legacy pin missing version is rejected`() {
        assertEquals(
            ExternalExtensionPinDecision.REJECT_HASH_MISMATCH,
            evaluateExternalExtensionPin(
                previousSha256 = "abc123",
                previousVersion = null,
                newSha256 = "def456",
                expectedVersion = 3,
            ),
        )
    }

    @Test
    fun `changed hash with null expected version is rejected`() {
        assertEquals(
            ExternalExtensionPinDecision.REJECT_HASH_MISMATCH,
            evaluateExternalExtensionPin(
                previousSha256 = "abc123",
                previousVersion = 2,
                newSha256 = "def456",
                expectedVersion = null,
            ),
        )
    }
}
