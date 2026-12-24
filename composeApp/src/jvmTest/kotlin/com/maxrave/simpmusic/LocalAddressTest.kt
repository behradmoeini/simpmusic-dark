package com.maxrave.simpmusic

import com.maxrave.domain.utils.httpsUnlessLocal
import com.maxrave.domain.utils.isLocalHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalAddressTest {
    @Test
    fun `a server on this device or at home keeps plain http`() {
        for (url in listOf(
            "http://localhost:11434/v1/",
            "http://127.0.0.1:8080",
            "http://192.168.1.20:1234/v1",
            "http://10.0.0.5",
            "http://172.20.1.1/v1",
            "http://100.100.4.2/v1",
            "http://nas:3000/v1",
            "http://ollama.local/v1",
            "http://[::1]:8080/v1",
            "http://[fe80::1]/v1",
        )) {
            assertEquals(url, httpsUnlessLocal(url))
        }
    }

    @Test
    fun `any other server is asked over https`() {
        assertEquals("https://api.example.com/v1/", httpsUnlessLocal("http://api.example.com/v1/"))
        assertEquals("https://8.8.8.8/v1", httpsUnlessLocal("HTTP://8.8.8.8/v1"))
        assertEquals("https://172.32.0.1", httpsUnlessLocal("http://172.32.0.1"))
        assertEquals("https://localhost@evil.example/v1", httpsUnlessLocal("http://localhost@evil.example/v1"))
        assertEquals("https://192.168.1.1.example.com/v1", httpsUnlessLocal("http://192.168.1.1.example.com/v1"))
        assertEquals("https://[2001:db8::1]/v1", httpsUnlessLocal("http://[2001:db8::1]/v1"))
    }

    @Test
    fun `https and an empty setting are left alone`() {
        assertEquals("https://api.example.com/v1", httpsUnlessLocal("https://api.example.com/v1"))
        assertEquals("", httpsUnlessLocal(""))
    }

    @Test
    fun `names that only look local are not`() {
        assertFalse(isLocalHost("notlocal.example"))
        assertFalse(isLocalHost("999.1.1.1"))
        assertFalse(isLocalHost(""))
        assertTrue(isLocalHost("Printer.LOCAL"))
    }
}
