package com.maxrave.simpmusic.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenRouterConnectTest {
    @Test
    fun challengeIsTheRfc7636Example() {
        // RFC 7636, appendix B.
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            OpenRouterConnect.challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun beginCarriesTheCallbackAndAChallenge() {
        val url = OpenRouterConnect.begin()
        assertTrue(url.startsWith("https://openrouter.ai/auth?callback_url=simpmusic%3A%2F%2Fopenrouter-auth&code_challenge="))
        assertTrue(url.endsWith("&code_challenge_method=S256"))
    }

    @Test
    fun codeIsReadFromALinkAFragmentOrAlone() {
        assertEquals("abc-123", OpenRouterConnect.codeFrom("simpmusic://openrouter-auth?code=abc-123"))
        assertEquals("a b", OpenRouterConnect.codeFrom("simpmusic://openrouter-auth?x=1&code=a%20b&y=2"))
        assertEquals("abc", OpenRouterConnect.codeFrom(" abc \n"))
        assertNull(OpenRouterConnect.codeFrom("simpmusic://openrouter-auth"))
        assertNull(OpenRouterConnect.codeFrom(""))
    }

    @Test
    fun aFreeModelIsPickedByPreferenceThenByOrder() {
        assertEquals(
            "google/gemini-x:free",
            OpenRouterConnect.pickFreeModel(listOf("a/paid", "meta/llama-3.3-70b-instruct:free", "google/gemini-x:free")),
        )
        assertEquals("z/other:free", OpenRouterConnect.pickFreeModel(listOf("a/paid", "z/other:free")))
        assertNull(OpenRouterConnect.pickFreeModel(listOf("a/paid")))
    }
}
