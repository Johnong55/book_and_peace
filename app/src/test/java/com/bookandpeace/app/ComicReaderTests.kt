package com.bookandpeace.app

import com.bookandpeace.app.data.local.BookSourceType
import com.bookandpeace.app.data.local.ChapterHeader
import com.bookandpeace.app.data.parser.CbzParser
import com.bookandpeace.app.data.parser.ComicBookParser
import com.bookandpeace.app.data.parser.ComicPageRef
import com.bookandpeace.app.data.parser.NaturalSortComparator
import com.bookandpeace.app.data.parser.QuickChapterFilter
import com.bookandpeace.app.data.remote.UrlBookDownloader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ComicReaderTests {

    @Test
    fun naturalSort_ordersChaptersAndPageFilesNumerically() {
        val chapters = listOf("Chap 100", "Chap 2", "Chap 1158", "Chap 10", "Chap 1", "Chap 99")
        val sortedChapters = chapters.sortedWith(NaturalSortComparator)
        assertEquals(
            listOf("Chap 1", "Chap 2", "Chap 10", "Chap 99", "Chap 100", "Chap 1158"),
            sortedChapters
        )

        val pages = listOf("10.jpg", "2.jpg", "003.webp", "1.jpg", "11.png")
        val sortedPages = pages.sortedWith(NaturalSortComparator)
        assertEquals(
            listOf("1.jpg", "2.jpg", "003.webp", "10.jpg", "11.png"),
            sortedPages
        )
    }

    @Test
    fun cbzParser_parsesMultiChapterArchiveNaturallyAndIgnoresMacJunk() {
        val tempCbz = File.createTempFile("comic_series_", ".cbz")
        try {
            ZipOutputStream(FileOutputStream(tempCbz)).use { zip ->
                fun put(name: String, bytes: ByteArray = byteArrayOf(1, 2, 3, 4)) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                put("__MACOSX/Chap 1/._01.jpg")
                put("Chap 10/2.jpg")
                put("Chap 10/1.jpg")
                put("Chap 2/01.webp")
                put("Chap 1/10.jpg")
                put("Chap 1/2.jpg")
                put("Chap 1/1.jpg")
                put("Chap 1/.DS_Store")
            }

            val parsed = CbzParser.parseFile(tempCbz, "Bộ Truyện Mẫu")
            assertEquals("Bộ Truyện Mẫu", parsed.title)
            assertEquals(3, parsed.chapters.size)
            assertEquals("Chap 1", parsed.chapters[0].title)
            assertEquals("Chap 2", parsed.chapters[1].title)
            assertEquals("Chap 10", parsed.chapters[2].title)
            assertNotNull(parsed.coverBytes)

            val ch1Pages = ComicBookParser.parseChapterPages(parsed.chapters[0].content)
            assertEquals(3, ch1Pages.size)
            assertEquals(
                listOf("Chap 1/1.jpg", "Chap 1/2.jpg", "Chap 1/10.jpg"),
                ch1Pages.map { (it as ComicPageRef.ZipEntryRef).entryName }
            )
            assertTrue(BookSourceType.isComic(BookSourceType.LOCAL_CBZ))
            assertTrue(BookSourceType.isComic(BookSourceType.LOCAL_COMIC_FOLDER))
            assertFalse(BookSourceType.isComic(BookSourceType.LOCAL_EPUB))
        } finally {
            tempCbz.delete()
        }
    }

    @Test
    fun cbzParser_rejectsArchiveWithoutValidImages() {
        val tempCbz = File.createTempFile("empty_comic_", ".cbz")
        try {
            ZipOutputStream(FileOutputStream(tempCbz)).use { zip ->
                zip.putNextEntry(ZipEntry("readme.txt"))
                zip.write("No images here".toByteArray())
                zip.closeEntry()
            }
            try {
                CbzParser.parseFile(tempCbz, "Empty")
                fail("Expected IllegalArgumentException for CBZ without images")
            } catch (ex: IllegalArgumentException) {
                assertTrue(ex.message.orEmpty().contains("không chứa ảnh", ignoreCase = true))
            }
        } finally {
            tempCbz.delete()
        }
    }

    @Test
    fun comicPageRefs_encodeAndDecodeBothZipAndUriCleanly() {
        val encoded = listOf(
            ComicBookParser.encodeZipRef("/data/books/comics/a.cbz", "Chap 1/001.jpg"),
            ComicBookParser.encodeUriRef("content://com.android.externalstorage/tree/chap1/002.webp")
        ).joinToString("\n")

        val decoded = ComicBookParser.parseChapterPages(encoded)
        assertEquals(2, decoded.size)
        val first = decoded[0] as ComicPageRef.ZipEntryRef
        assertEquals("/data/books/comics/a.cbz", first.zipPath)
        assertEquals("Chap 1/001.jpg", first.entryName)
        val second = decoded[1] as ComicPageRef.UriOrFileRef
        assertEquals("content://com.android.externalstorage/tree/chap1/002.webp", second.uriOrPath)
    }

    @Test
    fun quickChapterFilter_handles1200ChaptersInstantSearchAndReverseSort() {
        val headers = (1..1200).map { i ->
            ChapterHeader(id = i.toLong(), bookId = 1L, chapterIndex = i - 1, title = "Chap $i: Vụ án số $i")
        }

        val reversed = QuickChapterFilter.filter(headers, "", newestFirst = true)
        assertEquals(1200, reversed.size)
        assertEquals(1199, reversed.first().first)
        assertEquals(0, reversed.last().first)

        val search500 = QuickChapterFilter.filter(headers, "500", newestFirst = false)
        assertTrue(search500.any { it.first == 499 && it.second.title.contains("Chap 500") })

        val search1158 = QuickChapterFilter.filter(headers, "1158", newestFirst = true)
        assertEquals(1, search1158.size)
        assertEquals(1157, search1158.first().first)
    }

    @Test
    fun driveFolderBrowser_extractsIdsAndParsesPublicFolderHtmlNaturally() {
        assertEquals(
            "1hMt-q8apl2pZP_8z49Rr6YIF_yLEp4TY",
            UrlBookDownloader.extractDriveFolderId("http://drive.google.com/drive/folders/1hMt-q8apl2pZP_8z49Rr6YIF_yLEp4TY?usp=sharing")
        )
        assertEquals(
            "1AbCdEfGhIjKlMnOpQrSt",
            UrlBookDownloader.extractDriveFolderId("https://drive.google.com/drive/u/0/folders/1AbCdEfGhIjKlMnOpQrSt")
        )

        val sampleHtml = """
            <html><head><title>Kho Sach Doc</title></head><body>
              <div class="flip-entry" id="entry-file10">
                <a href="https://drive.google.com/file/d/file10/view"><div class="flip-entry-title">Book 10.pdf</div></a>
                <div class="flip-entry-last-modified"><div>8/28/18</div></div>
              </div>
              <div class="flip-entry" id="entry-sub1">
                <a href="https://drive.google.com/drive/folders/sub1"><div class="flip-entry-title">Thư mục con</div></a>
                <div class="flip-entry-last-modified"><div>8/29/18</div></div>
              </div>
              <div class="flip-entry" id="entry-file2">
                <a href="https://drive.google.com/file/d/file2/view"><div class="flip-entry-title">Book 2.cbz</div></a>
                <div class="flip-entry-last-modified"><div>8/28/18</div></div>
              </div>
            </body></html>
        """.trimIndent()

        val listing = UrlBookDownloader.parseDriveFolderHtml("root123", sampleHtml)
        assertEquals("Kho Sach Doc", listing.folderTitle)
        assertEquals(3, listing.items.size)
        // Folder sorted first, then files sorted naturally (Book 2 before Book 10)
        assertTrue(listing.items[0].isFolder)
        assertEquals("Thư mục con", listing.items[0].name)
        assertEquals("Book 2.cbz", listing.items[1].name)
        assertTrue(listing.items[1].isSupportedBook)
        assertEquals("Book 10.pdf", listing.items[2].name)
        assertEquals("https://drive.google.com/file/d/file10/view", listing.items[2].directUrl)
    }
}
