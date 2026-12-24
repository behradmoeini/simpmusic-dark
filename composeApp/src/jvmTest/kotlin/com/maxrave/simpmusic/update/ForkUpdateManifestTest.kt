package com.maxrave.simpmusic.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForkUpdateManifestTest {
    private val commit = "a".repeat(40)
    private val other = "b".repeat(40)
    private val arm = ForkUpdateFile("arm64-v8a", "simpmusic-dark-arm64-v8a-aaaaaaa.apk", 58, "1".repeat(64))
    private val universal = ForkUpdateFile("universal", "simpmusic-dark-universal-aaaaaaa.apk", 85, "2".repeat(64))
    private val manifest = ForkUpdateManifest(commit, build = 200, minimumBuild = 150, files = listOf(arm, universal))

    @Test
    fun `reads what the publish script writes and ignores fields it does not know`() {
        val text =
            """{"commit":"$commit","build":200,"minimumBuild":150,"later":1,"files":[
              {"abi":"arm64-v8a","name":"${arm.name}","size":58,"sha256":"${arm.sha256}"},
              {"abi":"universal","name":"${universal.name}","size":85,"sha256":"${universal.sha256}"}]}"""
        assertEquals(manifest, parseForkUpdateManifest(text))
        assertEquals(manifest, parseForkUpdateManifest(manifest.toText()))
    }

    @Test
    fun `a broken manifest offers nothing`() {
        assertNull(parseForkUpdateManifest("<html>Not found</html>"))
        assertNull(parseForkUpdateManifest("{}"))
        assertNull(parseForkUpdateManifest(manifest.copy(commit = "main").toText()))
        assertNull(parseForkUpdateManifest(manifest.copy(build = 0).toText()))
        assertNull(parseForkUpdateManifest(manifest.copy(files = listOf(arm.copy(sha256 = ""))).toText()))
        assertNull(parseForkUpdateManifest(manifest.copy(files = listOf(arm.copy(name = "../../x.apk"))).toText()))
        assertNotNull(parseForkUpdateManifest(manifest.toText()))
    }

    @Test
    fun `only a build older than the minimum must update`() {
        assertEquals(ForkUpdateNeed.REQUIRED, manifest.needFor(other, 149))
        assertEquals(ForkUpdateNeed.OPTIONAL, manifest.needFor(other, 150))
        assertEquals(ForkUpdateNeed.OPTIONAL, manifest.needFor(other, 199))
    }

    @Test
    fun `the same, a newer and a local build are left alone`() {
        assertEquals(ForkUpdateNeed.NONE, manifest.needFor(commit, 199))
        assertEquals(ForkUpdateNeed.NONE, manifest.needFor(other, 200))
        assertEquals(ForkUpdateNeed.NONE, manifest.needFor(other, 201))
        assertEquals(ForkUpdateNeed.NONE, manifest.needFor("", 10))
        assertEquals(ForkUpdateNeed.NONE, manifest.needFor(other, 0))
        // A minimum set too high never locks out the newest build itself.
        assertEquals(ForkUpdateNeed.NONE, manifest.copy(minimumBuild = 999).needFor(commit, 200))
    }

    @Test
    fun `an update tells everything that changed since the build in use, newest first`() {
        val told =
            manifest.copy(
                notes =
                    listOf(
                        ForkUpdateNote(200, listOf("Charts play to the end", "Faster start")),
                        ForkUpdateNote(198, listOf("Faster start", " New Home rows ", "")),
                        ForkUpdateNote(190, listOf("Older")),
                    ),
            )
        assertEquals(told, parseForkUpdateManifest(told.toText()))
        assertEquals(listOf("Charts play to the end", "Faster start"), told.changesSince(198))
        assertEquals(listOf("Charts play to the end", "Faster start", "New Home rows"), told.changesSince(195))
        // After the update to 198, with 200 out as well: only what 198 brought.
        assertEquals(listOf("Faster start", "New Home rows"), told.changesSince(190, upTo = 198))
        assertEquals(emptyList(), told.changesSince(200))
        assertEquals(emptyList(), manifest.changesSince(100))
    }

    @Test
    fun `each device gets the file it can run`() {
        assertEquals(arm, manifest.fileFor(listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals(universal, manifest.fileFor(listOf("armeabi-v7a")))
        assertNull(manifest.copy(files = listOf(arm)).fileFor(listOf("x86_64")))
    }

    @Test
    fun `asks again only after the interval or when the clock went back`() {
        assertTrue(forkUpdateCheckDue(now = 1_000, lastCheck = 0, interval = 500))
        assertFalse(forkUpdateCheckDue(now = 1_000, lastCheck = 600, interval = 500))
        assertTrue(forkUpdateCheckDue(now = 1_000, lastCheck = 500, interval = 500))
        assertTrue(forkUpdateCheckDue(now = 1_000, lastCheck = 5_000, interval = 500))
    }

    @Test
    fun `a dismissed row stays away for that build and is quiet for a while for the next`() {
        assertTrue(forkUpdateRowDue(build = 200, dismissedBuild = 0, dismissedAt = 0, now = 1_000, quiet = 500))
        assertFalse(forkUpdateRowDue(build = 200, dismissedBuild = 200, dismissedAt = 100, now = 9_000, quiet = 500))
        assertFalse(forkUpdateRowDue(build = 201, dismissedBuild = 200, dismissedAt = 900, now = 1_000, quiet = 500))
        assertTrue(forkUpdateRowDue(build = 201, dismissedBuild = 200, dismissedAt = 100, now = 1_000, quiet = 500))
        // No quiet time, as the app runs it: "Not now" hides its own build, the next one shows at once.
        assertTrue(forkUpdateRowDue(build = 201, dismissedBuild = 200, dismissedAt = 1_000, now = 1_000, quiet = 0))
        assertFalse(forkUpdateRowDue(build = 200, dismissedBuild = 200, dismissedAt = 100, now = 9_000, quiet = 0))
    }
}
