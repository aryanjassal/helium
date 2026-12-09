package com.elementite.helium.data.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

class EpubFixtureIntegrityTest {
    @Test
    fun `baseline is a valid EPUB container without local bookmark state`() {
        withFixture("alice-valid.epub") { archive ->
            val entries = archive.entries().toList()
            assertEquals("mimetype", entries.first().name)
            assertEquals(ZipEntry.STORED, entries.first().method)
            assertEquals(
                "application/epub+zip",
                archive.getInputStream(entries.first()).bufferedReader().use { it.readText() },
            )
            assertNotNull(archive.getEntry(PACKAGE))
            assertNotNull(archive.getEntry(COVER))
            assertNotNull(archive.getEntry(CHAPTER_SIX))
            assertFalse(entries.any { it.name == "META-INF/calibre_bookmarks.txt" })
        }
    }

    @Test
    fun `damaged fixtures remove progressively more required content`() {
        withFixture("alice-missing-cover.epub") { archive ->
            assertNotNull(archive.getEntry(PACKAGE))
            assertFalse(archive.has(COVER))
            assertTrue(archive.has(CHAPTER_SIX))
        }
        withFixture("alice-missing-spine.epub") { archive ->
            assertNotNull(archive.getEntry(PACKAGE))
            assertFalse(archive.has(COVER))
            assertFalse(archive.has(CHAPTER_SIX))
        }
        withFixture("alice-missing-package.epub") { archive ->
            assertFalse(archive.has(PACKAGE))
            assertFalse(archive.has(COVER))
            assertFalse(archive.has(CHAPTER_SIX))
            assertTrue(archive.has("META-INF/container.xml"))
        }
    }

    private fun withFixture(name: String, block: (ZipFile) -> Unit) {
        val resource = checkNotNull(javaClass.classLoader?.getResource("epubs/$name"))
        ZipFile(resource.toURI().path).use(block)
    }

    private fun ZipFile.has(path: String) = getEntry(path) != null

    private companion object {
        const val PACKAGE = "OEBPS/content.opf"
        const val COVER = "OEBPS/3809243430796983855_cover.jpg"
        const val CHAPTER_SIX = "OEBPS/8761230412384829988_11-h-6.htm.xhtml"
    }
}
