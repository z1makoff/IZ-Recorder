package com.izrecorder.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val src by lazy { tmp.newFolder("src") }
    private val dst by lazy { tmp.newFolder("dst") }
    private fun dir(root: File) = { s: Section -> File(root, s.dir).apply { mkdirs() } }

    private fun recording(id: String, section: Section = Section.DICTAPHONE, audio: ByteArray? = ByteArray(50_000) { it.toByte() }): Recording {
        val r = Recording(
            id = id, section = section, audioFile = "$id.ogg", createdAt = 123, title = "Заметка",
            status = Status.DONE, segments = listOf(Segment(0, 900, "Привет, мир")),
        )
        if (audio != null) File(dir(src)(section), r.audioFile).writeBytes(audio)
        return r
    }

    private fun zip(vararg rs: Recording): ByteArray = ByteArrayOutputStream().also { out ->
        BackupArchive.write(out, rs.toList()) { File(dir(src)(it.section), it.audioFile) }
    }.toByteArray()

    private fun restore(bytes: ByteArray, existing: Set<String> = emptySet(), saved: MutableList<Recording> = mutableListOf()): List<Recording> {
        BackupArchive.read(ByteArrayInputStream(bytes), { it in existing }, dir(dst), { saved += it })
        return saved
    }

    @Test fun roundTrip() {
        val a = recording("20260101_120000")
        val b = recording("20260101_120001", Section.INBOX)
        assertEquals(listOf(a, b), restore(zip(a, b)))
        assertArrayEquals(File(src, "dictaphone/${a.audioFile}").readBytes(), File(dst, "dictaphone/${a.audioFile}").readBytes())
    }

    @Test fun existingRecordingsAreNotTouched() {
        val a = recording("a")
        val old = File(dir(dst)(Section.DICTAPHONE), a.audioFile).apply { writeText("старое") }
        assertTrue(restore(zip(a), setOf("a")).isEmpty())
        assertEquals("старое", old.readText())
    }

    @Test fun transcriptSurvivesMissingAudio() {
        val a = recording("a", audio = null)
        assertEquals(listOf(a), restore(zip(a)))
    }

    @Test fun truncatedCopyKeepsOnlyCompleteRecordings() {
        val noise = ByteArray(50_000).also { java.util.Random(1).nextBytes(it) }
        val a = recording("a", audio = noise)
        val b = recording("b", audio = noise)
        val full = zip(a, b)
        val saved = mutableListOf<Recording>()
        assertThrows(IOException::class.java) { restore(full.copyOf(full.size - 20_000), saved = saved) }
        assertEquals(listOf(a), saved)
        assertEquals(listOf("a.ogg"), File(dst, "dictaphone").list()!!.toList())
    }

    @Test fun pathsOutsideFolderAreIgnored() {
        val evil = recording("a", audio = null).copy(audioFile = "a./../../evil.ogg")
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                fun put(name: String, data: String) { z.putNextEntry(ZipEntry(name)); z.write(data.toByteArray()); z.closeEntry() }
                put("izrecorder-backup.txt", "")
                put("dictaphone/a.json", evil.toJson().toString())
                put("dictaphone/a./../../evil.ogg", "x")
            }
        }.toByteArray()
        assertTrue(restore(bytes).isEmpty())
        assertFalse(File(dst, "evil.ogg").exists())
    }

    @Test fun foreignZipIsRejected() {
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { it.putNextEntry(ZipEntry("photo.jpg")); it.closeEntry() }
        }.toByteArray()
        assertThrows(IOException::class.java) { restore(bytes) }
    }
}
