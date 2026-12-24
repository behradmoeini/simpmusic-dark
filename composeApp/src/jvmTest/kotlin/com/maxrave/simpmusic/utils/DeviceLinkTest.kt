package com.maxrave.simpmusic.utils

import com.eygraber.uri.Uri
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The owner's TV showed a code the phone's camera opened as "This link is not supported" (2026-12-24). */
class DeviceLinkTest {
    private fun of(link: String) = DeviceLink.of(Uri.parse(link))

    @Test
    fun `a sign-in code opens its sheet with the code in it`() {
        val link = "listen://sign-in?h=192.168.2.49&p=51234&k=abc-_DEF="
        assertEquals(DeviceLink(DeviceLink.Kind.SIGN_IN, link), of(link))
        val old = "simpmusic://login-sync?h=192.168.2.49,100.101.1.2&p=51234&k=abc"
        assertEquals(DeviceLink(DeviceLink.Kind.SIGN_IN, old), of(old))
        assertEquals(DeviceLink.Kind.LIBRARY, of("listen://sync-pair?h=10.0.0.5&p=48517&k=abc")?.kind)
    }

    @Test
    fun `other links are not codes`() {
        assertNull(of("simpmusic://playlist?list=PL1"))
        assertNull(of("https://simpmusic.org/app/watch?v=1"))
        assertNull(of("listen://anything"))
    }

    @Test
    fun `a link that points outside the home network is not followed`() {
        for (host in listOf("8.8.8.8", "evil.example", "192.168.1.5,8.8.8.8", "")) {
            assertNull(assertNotNull(of("listen://sign-in?h=$host&p=1&k=a")).code, host)
        }
        assertTrue(listOf("172.16.0.1", "169.254.3.4", "fe80::1", "fd7a:115c::1").all(DeviceLink::isNearby))
        assertFalse(listOf("172.32.0.1", "100.128.0.1", "2001:db8::1", "1.2.3").any(DeviceLink::isNearby))
    }
}
