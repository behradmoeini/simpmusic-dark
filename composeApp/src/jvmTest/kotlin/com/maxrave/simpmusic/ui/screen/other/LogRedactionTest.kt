package com.maxrave.simpmusic.ui.screen.other

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** None of the values here are real: they only have the shape of the things they stand for. */
class LogRedactionTest {
    private fun assertGone(
        secret: String,
        line: String,
    ) {
        val out = redactLog(line)
        assertFalse(secret in out, "\"$secret\" is still in: $out")
    }

    @Test
    fun headersGoWhole() {
        assertGone("abc123", "Authorization: SAPISIDHASH 17000_abc123")
        assertGone("xyz789", "I/Net: Cookie: SID=abc; HSID=xyz789; other=1")
        assertGone("xyz789", """{"cookie":"SOMETHING=xyz789; b=2"}""")
        assertGone("mykey1", "x-goog-api-key: mykey1")
    }

    @Test
    fun cookiesByName() {
        assertGone("AQDsecret", "got sp_dc=AQDsecret; path=/")
        assertGone("secretvalue", "__Secure-3PAPISID=secretvalue")
        assertGone("hiddenvalue", ".youtube.com\tTRUE\t/\tTRUE\t1800000000\tPREF\thiddenvalue")
    }

    @Test
    fun bearerAndPrefixedKeys() {
        assertGone("BQDabcdef", "sent Bearer BQDabcdef-12_3")
        for (key in listOf(
            "sk-or-v1-0123456789abcdef0123",
            "sk-ant-api03-ABCdef0123456789",
            "gsk_0123456789abcdefABCDEF",
            "xai-0123456789abcdefABCDEF",
            "AIzaSyA0123456789abcdefghij_KLMNOP-q",
            "ghp_0123456789abcdefghijABCDEFGHIJ",
            "hf_abcdefghijABCDEFGHIJ0123",
            "Qm3kZ9xW2vT7rB5nL8pJ4hG6fD1sAyUe",
        )) {
            assertGone(key.takeLast(12), "W/Ai: 401 for key $key, giving up")
        }
        assertGone("c2lnbmF0dXJl", "token eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.c2lnbmF0dXJl")
    }

    @Test
    fun signedUrls() {
        val video =
            "https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1700000000&ei=EIVALUE&ip=203.0.113.7&id=o-IDVALUE" +
                "&itag=251&mime=audio%2Fwebm&n=NVALUE&pot=POTVALUE&sig=AJf%3DSIGVALUE&lsig=LSIGVALUE"
        for (secret in listOf("EIVALUE", "203.0.113.7", "IDVALUE", "NVALUE", "POTVALUE", "SIGVALUE")) assertGone(secret, video)
        assertTrue("itag=251" in redactLog(video))
        assertGone("PATHSIG", "https://manifest.googlevideo.com/api/manifest/hls_playlist/ip/203.0.113.7/sig/PATHSIG/file/index.m3u8")
        assertGone("AMZSIG", "https://x.s3.amazonaws.com/a.apk?X-Amz-Credential=c&X-Amz-Signature=AMZSIG")
        assertGone("CFSIG", "https://cdn.example/a.mp3?Policy=p&Signature=CFSIG&Key-Pair-Id=K1")
        assertGone("ENCODED", "next=https%3A%2F%2Fcdn.example%2Fa%3Fsig%3DENCODED")
        assertGone("CODEVALUE", "simpmusic://callback?code=CODEVALUE&state=s")
    }

    @Test
    fun namedFields() {
        assertGone("REFRESH", """{"refresh_token":"REFRESH","expires_in":3600}""")
        assertGone("LASTFMTOKEN", "Session(name=me, sessionKey=LASTFMTOKEN)")
        assertGone("hunter2", "password: hunter2")
        assertGone("hunter2", "proxy http://me:hunter2@proxy.example:8080")
    }

    @Test
    fun peopleAndPlaces() {
        assertEquals("signed in as [email] ok", redactLog("signed in as some.one+music@mail.example.com ok"))
        assertGone("some.one", "account=some.one%40mail.example.com")
        assertGone("alice", "wrote /Users/alice/.simpmusic/logs/app.log")
        assertGone("alice", """wrote C:\Users\alice\AppData""")
    }

    /** What the log is for has to survive. */
    @Test
    fun ordinaryLinesAreLeftAlone() {
        for (line in listOf(
            "2026-12-24T07:02:31.802Z I/Stream: dQw4w9WgXcQ itag 251 in 840 ms, HTTP code=403",
            "I/ForkUpdate: build 151, commit c8821308121e855bc59a94b238a0bf4449c5658e",
            "    at com.maxrave.simpmusic.ui.screen.other.AppLogScreenKt.AppLogScreen(AppLogScreen.kt:141)",
            "W/Queue: playlist PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf was empty",
            "E/Http: https://music.youtube.com/watch?v=dQw4w9WgXcQ timed out",
        )) {
            assertEquals(line, redactLog(line))
        }
    }

    @Test
    fun aLineThatCannotBeCheckedIsLeftOut() {
        val out =
            redactLines("first\nsecret\nlast") { line ->
                if (line == "secret") throw StackOverflowError() else line
            }
        assertEquals("first\n$LINE_LEFT_OUT\nlast", out)
    }

    @Test
    fun veryLongLinesAreCut() {
        assertTrue(redactLog("a b ".repeat(20_000)).length <= MAX_LOG_LINE_CHARS)
        assertTrue(redactLog("x".repeat(50_000)).length <= MAX_LOG_LINE_CHARS)
    }
}
