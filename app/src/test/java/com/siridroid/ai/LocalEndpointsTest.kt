package com.siridroid.ai

import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalEndpointsTest {
    @Test
    fun privateAndLoopbackIpv4AreLocal() {
        assertTrue(isLocalNetworkHost("192.168.1.100"))
        assertTrue(isLocalNetworkHost("10.1.2.3"))
        assertTrue(isLocalNetworkHost("127.0.0.1"))
        assertTrue(isLocalNetworkHost("172.16.0.1"))
        assertTrue(isLocalNetworkHost("172.31.255.255"))
        assertTrue(isLocalNetworkHost("169.254.1.1"))
        assertFalse(isLocalNetworkHost("172.15.0.1"))
        assertFalse(isLocalNetworkHost("172.32.0.1"))
        assertFalse(isLocalNetworkHost("8.8.8.8"))
        assertFalse(isLocalNetworkHost("1.1.1.1"))
        assertFalse(isLocalNetworkHost("256.1.1.1"))
    }

    @Test
    fun localNamesAreLocalAndPublicNamesAreNot() {
        assertTrue(isLocalNetworkHost("localhost"))
        assertTrue(isLocalNetworkHost("ollama"))
        assertTrue(isLocalNetworkHost("ollama.local"))
        assertFalse(isLocalNetworkHost("api.openai.com"))
        assertFalse(isLocalNetworkHost("text.pollinations.ai"))
        assertFalse(isLocalNetworkHost("generativelanguage.googleapis.com"))
    }

    @Test
    fun privateIpv6IsLocal() {
        assertTrue(isLocalNetworkHost("::1"))
        assertTrue(isLocalNetworkHost("fe80::1"))
        assertTrue(isLocalNetworkHost("fd12:3456::1"))
        assertTrue(isLocalNetworkHost("::ffff:192.168.0.5"))
        assertFalse(isLocalNetworkHost("2001:4860:4860::8888"))
        assertFalse(isLocalNetworkHost("::ffff:8.8.8.8"))
    }

    @Test
    fun endpointPolicyAllowsHttpsAndLocalHttpOnly() {
        assertEndpointAllowed("https://api.openai.com/v1/chat/completions")
        assertEndpointAllowed("http://192.168.1.100:11434/v1/chat/completions")
        assertEndpointAllowed("http://localhost:11434/v1/chat/completions")
        assertEndpointAllowed("http://ollama.local:11434/v1/chat/completions")
        assertThrowsIo("http://api.openai.com/v1/chat/completions")
        assertThrowsIo("http://8.8.8.8/v1/chat/completions")
        assertThrowsIo("ftp://192.168.1.100/v1")
    }

    private fun assertThrowsIo(endpoint: String) {
        try {
            assertEndpointAllowed(endpoint)
        } catch (e: IOException) {
            return
        }
        throw AssertionError("Expected IOException for $endpoint")
    }
}
