package com.nuvio.app.core.network.dpi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartDpiDnsTest {
    @Test
    fun `isLocalName matches local hostnames and RFC1918 or loopback IPs`() {
        assertTrue(isLocalName("localhost"))
        assertTrue(isLocalName("LOCALHOST."))
        assertTrue(isLocalName("nas.local"))
        assertTrue(isLocalName("service.internal"))
        assertTrue(isLocalName("127.0.0.1"))
        assertTrue(isLocalName("127.0.1.1"))
        assertTrue(isLocalName("::1"))
        assertTrue(isLocalName("[::1]"))
        assertTrue(isLocalName("10.0.0.1"))
        assertTrue(isLocalName("10.255.255.254"))
        assertTrue(isLocalName("172.16.0.1"))
        assertTrue(isLocalName("172.31.255.254"))
        assertTrue(isLocalName("192.168.1.1"))
        assertTrue(isLocalName("169.254.10.20"))
    }

    @Test
    fun `isLocalName rejects public domains starting with private-looking prefixes`() {
        assertFalse(isLocalName("10.example.com"))
        assertFalse(isLocalName("192.168.example.com"))
        assertFalse(isLocalName("172.15.0.1"))
        assertFalse(isLocalName("172.32.0.1"))
        assertFalse(isLocalName("192.169.1.1"))
        assertFalse(isLocalName("8.8.8.8"))
        assertFalse(isLocalName("torrentio.strem.fun"))
        assertFalse(isLocalName("10.0.0.999"))
    }

    @Test
    fun `normalizeHost strips trailing dots, whitespace, port, and lowercases`() {
        assertEquals("example.com", SmartDpiDns.normalizeHost("  Example.COM.:443 "))
        assertEquals("::1", SmartDpiDns.normalizeHost("::1"))
        assertEquals("::1", SmartDpiDns.normalizeHost("[::1]:8080"))
        assertEquals("2001:db8::1", SmartDpiDns.normalizeHost("2001:DB8::1"))
    }

    @Test
    fun `canRetryBypassRequest rejects non-idempotent methods and one-shot bodies`() {
        assertTrue(SmartDpiManager.canRetryBypassRequest("GET", isOneShotBody = false))
        assertTrue(SmartDpiManager.canRetryBypassRequest("HEAD", isOneShotBody = false))
        assertTrue(SmartDpiManager.canRetryBypassRequest("PUT", isOneShotBody = false))
        assertTrue(SmartDpiManager.canRetryBypassRequest("DELETE", isOneShotBody = false))
        assertFalse(SmartDpiManager.canRetryBypassRequest("POST", isOneShotBody = false))
        assertFalse(SmartDpiManager.canRetryBypassRequest("PATCH", isOneShotBody = false))
        assertFalse(SmartDpiManager.canRetryBypassRequest("GET", isOneShotBody = true))
        assertFalse(SmartDpiManager.canRetryBypassRequest("PUT", isOneShotBody = true))
    }
}
