package com.maxrave.simpmusic.recommendation

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class RecommenderFilesBackupTest {
    @Test
    fun `files come back from a backup, and only into their own folder`() {
        val root = Files.createTempDirectory("recommender").toFile()
        try {
            val from = File(root, "from").apply { mkdirs() }
            val to = File(root, "to").apply { mkdirs() }
            File(from, "hidden.json").writeText("[1]")
            File(from, "offered.json.tmp").writeText("half")
            val zipped = ByteArrayOutputStream()
            ZipOutputStream(zipped).use { zip ->
                RecommenderFiles.backupEntries(from.path).forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry("recommender/../outside.json"))
                zip.write("no".toByteArray())
                zip.closeEntry()
            }
            ZipInputStream(ByteArrayInputStream(zipped.toByteArray())).use { zip ->
                generateSequence { zip.nextEntry }.forEach { if (RecommenderFiles.owns(it.name)) RecommenderFiles.restore(it.name, zip.readBytes(), to.path) }
            }
            assertEquals(listOf("hidden.json"), to.list().orEmpty().toList())
            assertEquals("[1]", File(to, "hidden.json").readText())
            assertEquals(setOf("from", "to"), root.list().orEmpty().toSet())
        } finally {
            root.deleteRecursively()
        }
    }
}
