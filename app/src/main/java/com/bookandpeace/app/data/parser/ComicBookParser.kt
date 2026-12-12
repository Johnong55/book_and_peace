package com.bookandpeace.app.data.parser

import com.bookandpeace.app.data.local.ChapterHeader
import java.io.File
import java.util.zip.ZipFile

/**
 * Natural alphanumeric comparator so comic chapters & pages sort properly:
 * "Chap 1" < "Chap 2" < "Chap 10" < "Chap 100" < "Chap 1158"
 * and "1.jpg" < "2.jpg" < "10.jpg".
 */
object NaturalSortComparator : Comparator<String> {
    private val chunkRegex = Regex("(\\d+|\\D+)")

    override fun compare(a: String?, b: String?): Int {
        val left = a.orEmpty()
        val right = b.orEmpty()
        if (left == right) return 0

        val chunksA = chunkRegex.findAll(left).map { it.value }.toList()
        val chunksB = chunkRegex.findAll(right).map { it.value }.toList()
        val limit = minOf(chunksA.size, chunksB.size)

        for (i in 0 until limit) {
            val partA = chunksA[i]
            val partB = chunksB[i]
            val cmp = if (partA.first().isDigit() && partB.first().isDigit()) {
                compareNumericStrings(partA, partB)
            } else {
                partA.compareTo(partB, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return chunksA.size.compareTo(chunksB.size)
    }

    private fun compareNumericStrings(a: String, b: String): Int {
        val normA = a.trimStart('0').ifEmpty { "0" }
        val normB = b.trimStart('0').ifEmpty { "0" }
        if (normA.length != normB.length) {
            return normA.length.compareTo(normB.length)
        }
        val valCmp = normA.compareTo(normB)
        if (valCmp != 0) return valCmp
        // Tie-break on leading-zero length so "01" vs "1" is deterministic
        return a.length.compareTo(b.length)
    }
}

sealed class ComicPageRef {
    abstract val cacheKey: String

    data class ZipEntryRef(
        val zipPath: String,
        val entryName: String
    ) : ComicPageRef() {
        override val cacheKey: String get() = "cbz::$zipPath::$entryName"
    }

    data class UriOrFileRef(
        val uriOrPath: String
    ) : ComicPageRef() {
        override val cacheKey: String get() = "uri::$uriOrPath"
    }
}

object ComicBookParser {
    private const val CBZ_PREFIX = "[[CBZ:"
    private const val URI_PREFIX = "[[URI:"
    private const val REF_SUFFIX = "]]"
    private const val ZIP_DELIM = "::"

    private val supportedImageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

    fun isImageFileName(name: String): Boolean {
        val clean = name.substringAfterLast('/').trim()
        if (clean.isBlank() || clean.startsWith(".")) return false
        if (name.contains("__MACOSX/", ignoreCase = true)) return false
        val ext = clean.substringAfterLast('.', "").lowercase()
        return ext in supportedImageExtensions
    }

    fun encodeZipRef(zipPath: String, entryName: String): String =
        "$CBZ_PREFIX$zipPath$ZIP_DELIM$entryName$REF_SUFFIX"

    fun encodeUriRef(uriOrPath: String): String =
        "$URI_PREFIX$uriOrPath$REF_SUFFIX"

    fun parseChapterPages(chapterContent: String): List<ComicPageRef> {
        if (chapterContent.isBlank()) return emptyList()
        val result = ArrayList<ComicPageRef>()
        for (rawLine in chapterContent.lines()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            when {
                line.startsWith(CBZ_PREFIX) && line.endsWith(REF_SUFFIX) -> {
                    val inner = line.removePrefix(CBZ_PREFIX).removeSuffix(REF_SUFFIX)
                    val sepIdx = inner.indexOf(ZIP_DELIM)
                    if (sepIdx > 0 && sepIdx + ZIP_DELIM.length < inner.length) {
                        val zipPath = inner.substring(0, sepIdx)
                        val entryName = inner.substring(sepIdx + ZIP_DELIM.length)
                        result.add(ComicPageRef.ZipEntryRef(zipPath, entryName))
                    }
                }

                line.startsWith(URI_PREFIX) && line.endsWith(REF_SUFFIX) -> {
                    val uriOrPath = line.removePrefix(URI_PREFIX).removeSuffix(REF_SUFFIX).trim()
                    if (uriOrPath.isNotBlank()) {
                        result.add(ComicPageRef.UriOrFileRef(uriOrPath))
                    }
                }
            }
        }
        return result
    }
}

object CbzParser {
    private const val MAX_COVER_BYTES = 3 * 1024 * 1024

    /**
     * Zero-unpack CBZ indexer: inspects image entries directly inside the ZIP archive,
     * groups subfolders into naturally-sorted chapters, and stores lightweight [[CBZ:...]]
     * references so even multi-hundred-chapter archives take zero extra unpacked disk space.
     */
    fun parseFile(
        cbzFile: File,
        fallbackTitle: String = cbzFile.nameWithoutExtension
    ): ParsedBook {
        ZipFile(cbzFile).use { zip ->
            val imageEntries = zip.entries().asSequence()
                .filter { !it.isDirectory && ComicBookParser.isImageFileName(it.name) }
                .map { it.name }
                .toList()

            if (imageEntries.isEmpty()) {
                throw IllegalArgumentException("File CBZ/ZIP không chứa ảnh truyện tranh hợp lệ (.jpg, .png, .webp)")
            }

            // Group by parent folder path inside the CBZ archive
            val groupedByFolder = imageEntries.groupBy { entryName ->
                val idx = entryName.lastIndexOf('/')
                if (idx > 0) entryName.substring(0, idx) else ""
            }

            val sortedFolderKeys = groupedByFolder.keys.sortedWith(NaturalSortComparator)
            val chapters = mutableListOf<ParsedChapter>()
            var firstImageEntry: String? = null

            sortedFolderKeys.forEachIndexed { idx, folderKey ->
                val sortedPages = groupedByFolder[folderKey].orEmpty().sortedWith(NaturalSortComparator)
                if (sortedPages.isEmpty()) return@forEachIndexed
                if (firstImageEntry == null) {
                    firstImageEntry = sortedPages.first()
                }
                val chapterTitle = when {
                    sortedFolderKeys.size == 1 && folderKey.isBlank() -> fallbackTitle.ifBlank { "Tập 1" }
                    folderKey.isBlank() -> "Chương ${idx + 1}"
                    else -> folderKey.substringAfterLast('/').ifBlank { "Chương ${idx + 1}" }
                }
                val encodedRefs = sortedPages.joinToString("\n") { entryName ->
                    ComicBookParser.encodeZipRef(cbzFile.absolutePath, entryName)
                }
                chapters.add(ParsedChapter(title = chapterTitle, content = encodedRefs))
            }

            val coverBytes = firstImageEntry?.let { entryName ->
                runCatching {
                    val entry = zip.getEntry(entryName)
                    if (entry != null && entry.size in 1..MAX_COVER_BYTES) {
                        zip.getInputStream(entry).use { it.readBytes() }
                    } else null
                }.getOrNull()
            }

            return ParsedBook(
                title = fallbackTitle.ifBlank { "Sách ảnh" },
                author = "Sách ảnh / Truyện tranh",
                description = "Sách ảnh CBZ gồm ${chapters.size} chương (${imageEntries.size} trang ảnh).",
                language = "vi",
                coverBytes = coverBytes,
                chapters = chapters
            )
        }
    }
}

object QuickChapterFilter {
    /**
     * Filters and optionally reverses a chapter list (designed to stay instantaneous even for 1,000+ chapters).
     * Matches either chapter title substring OR 1-based chapter number (e.g. typing "500" finds Chapter 500).
     */
    fun filter(
        headers: List<ChapterHeader>,
        query: String,
        newestFirst: Boolean
    ): List<Pair<Int, ChapterHeader>> {
        val indexed = headers.mapIndexed { idx, header -> idx to header }
        val ordered = if (newestFirst) indexed.asReversed() else indexed
        val trimmed = query.trim()
        if (trimmed.isBlank()) return ordered

        val numberQuery = trimmed.toIntOrNull()
        return ordered.filter { (idx, header) ->
            val oneBased = (idx + 1).toString()
            header.title.contains(trimmed, ignoreCase = true) ||
                (numberQuery != null && (idx + 1 == numberQuery || oneBased.startsWith(trimmed)))
        }
    }
}
