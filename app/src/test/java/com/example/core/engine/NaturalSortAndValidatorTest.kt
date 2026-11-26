package com.example.core.engine

import com.example.core.models.SourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NaturalSortAndValidatorTest {

    @Test
    fun `natural sort orders chapter and page numbers numerically`() {
        val input = listOf("page_10.jpg", "page_2.jpg", "page_1.jpg", "page_100.jpg", "page_20.jpg")
        val sorted = NaturalSort.sortBy(input) { it }
        assertEquals(
            listOf("page_1.jpg", "page_2.jpg", "page_10.jpg", "page_20.jpg", "page_100.jpg"),
            sorted
        )
    }

    @Test
    fun `natural sort handles mixed folders and zero padding`() {
        val input = listOf("ch10/002.png", "ch2/010.png", "ch2/001.png", "ch1/005.png")
        val sorted = NaturalSort.sortBy(input) { it }
        assertEquals(
            listOf("ch1/005.png", "ch2/001.png", "ch2/010.png", "ch10/002.png"),
            sorted
        )
    }

    @Test
    fun `file validator detects source kinds accurately`() {
        assertEquals(SourceKind.CBZ, FileValidator.detectSourceKind("chapitre_01.cbz", null))
        assertEquals(SourceKind.CBZ, FileValidator.detectSourceKind("sans_extension", "application/x-cbz"))
        assertEquals(SourceKind.CBZ, FileValidator.detectSourceKind("archive.zip", "application/zip"))
        assertEquals(SourceKind.PDF, FileValidator.detectSourceKind("tome_1.PDF", null))
        assertEquals(SourceKind.IMAGE, FileValidator.detectSourceKind("planche.webp", null))
        assertEquals(SourceKind.IMAGE, FileValidator.detectSourceKind("scan_no_ext", "image/jpeg"))
        assertNull(FileValidator.detectSourceKind("readme.txt", "text/plain"))
    }

    @Test
    fun `safe filename strips illegal characters and replaces spaces`() {
        assertEquals("Chapitre_1_Test", FileValidator.getSafeFilename("Chapitre 1: *Test?"))
    }

    @Test
    fun `formatBytes formats sizes predictably`() {
        assertEquals("512.00 B", FileValidator.formatBytes(512))
        assertEquals("2.00 KB", FileValidator.formatBytes(2048))
        assertEquals("1.50 MB", FileValidator.formatBytes(1572864))
    }
}
