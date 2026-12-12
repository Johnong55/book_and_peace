package com.bookandpeace.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.bookandpeace.app.data.ai.DeepSummaryEntry
import com.bookandpeace.app.data.local.BookDatabase
import com.bookandpeace.app.data.local.BookEntity
import com.bookandpeace.app.data.local.BookSourceType
import com.bookandpeace.app.data.local.BookmarkEntity
import com.bookandpeace.app.data.local.ChapterEntity
import com.bookandpeace.app.data.local.OpdsSourceEntity
import com.bookandpeace.app.data.local.ScriptStatus
import com.bookandpeace.app.data.local.StoryScriptEntity
import com.bookandpeace.app.data.parser.CbzParser
import com.bookandpeace.app.data.parser.ComicBookParser
import com.bookandpeace.app.data.parser.EpubParser
import com.bookandpeace.app.data.parser.LocalBookImporter
import com.bookandpeace.app.data.parser.NaturalSortComparator
import com.bookandpeace.app.data.parser.ParsedBook
import com.bookandpeace.app.data.parser.ParsedChapter
import com.bookandpeace.app.data.parser.PdfParser
import com.bookandpeace.app.data.parser.TxtParser
import com.bookandpeace.app.data.remote.GutendexClient
import com.bookandpeace.app.data.remote.OpdsClient
import com.bookandpeace.app.data.remote.RemoteCatalogBook
import com.bookandpeace.app.data.remote.UrlBookDownloader
import com.bookandpeace.app.data.remote.WikisourceClient
import com.bookandpeace.app.worker.StoryGenerationWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class BookRepository(
    private val context: Context,
    private val db: BookDatabase,
    val wikisourceClient: WikisourceClient,
    val gutendexClient: GutendexClient,
    val opdsClient: OpdsClient,
    val urlBookDownloader: UrlBookDownloader
) {
    val bookDao = db.bookDao()
    val chapterDao = db.chapterDao()
    val bookmarkDao = db.bookmarkDao()
    val storyScriptDao = db.storyScriptDao()
    val opdsSourceDao = db.opdsSourceDao()

    suspend fun ensureInitialDefaults() = withContext(Dispatchers.IO) {
        if (opdsSourceDao.count() == 0) {
            opdsSourceDao.insert(
                OpdsSourceEntity(
                    name = "Standard Ebooks (Kinh điển Thế giới chuẩn đẹp)",
                    url = "https://standardebooks.org/feeds/opds",
                    description = "Kho sách EPUB kinh điển quốc tế được biên tập trình bày cực đẹp, miễn phí Public Domain."
                )
            )
            opdsSourceDao.insert(
                OpdsSourceEntity(
                    name = "Project Gutenberg OPDS",
                    url = "https://m.gutenberg.org/ebooks.opds/",
                    description = "Danh mục OPDS chính thức của hơn 70.000 cuốn sách Public Domain."
                )
            )
        }
    }

    suspend fun importLocalUri(uri: Uri): Long = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(uri) ?: "Sach_ca_nhan"
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val titleFallback = displayName.substringBeforeLast('.')

        var persistedFilePath: String? = null
        val (sourceType, parsed) = when (ext) {
            "cbz", "zip" -> {
                val comicDir = File(context.filesDir, "books/comics").apply { mkdirs() }
                val savedCbz = File(comicDir, "cbz_${System.currentTimeMillis()}.cbz")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    savedCbz.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IllegalArgumentException("Không mở được file sách ảnh CBZ")
                persistedFilePath = savedCbz.absolutePath
                try {
                    BookSourceType.LOCAL_CBZ to CbzParser.parseFile(savedCbz, titleFallback)
                } catch (ex: Exception) {
                    savedCbz.delete()
                    throw ex
                }
            }

            "epub" -> {
                val temp = LocalBookImporter.copyUriToTempFile(context, uri, "epub")
                val mediaDir = File(context.filesDir, "books/media/epub_${System.currentTimeMillis()}")
                try {
                    BookSourceType.LOCAL_EPUB to EpubParser.parseFile(temp, titleFallback, mediaOutputDir = mediaDir)
                } finally {
                    temp.delete()
                }
            }

            "pdf" -> {
                val pdfDir = File(context.filesDir, "books/files").apply { mkdirs() }
                val savedPdf = File(pdfDir, "pdf_${System.currentTimeMillis()}.pdf")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    savedPdf.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IllegalArgumentException("Không mở được file PDF")
                persistedFilePath = savedPdf.absolutePath
                BookSourceType.LOCAL_PDF to PdfParser.parseFile(savedPdf, titleFallback)
            }

            "txt", "md" -> {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: throw IllegalArgumentException("Không đọc được file văn bản")
                BookSourceType.LOCAL_TXT to TxtParser.parseText(text, titleFallback)
            }

            else -> {
                val mime = context.contentResolver.getType(uri).orEmpty()
                when {
                    mime.contains("comicbook", true) || mime.contains("cbz", true) || mime.contains("zip", true) -> {
                        val comicDir = File(context.filesDir, "books/comics").apply { mkdirs() }
                        val savedCbz = File(comicDir, "cbz_${System.currentTimeMillis()}.cbz")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            savedCbz.outputStream().use { output -> input.copyTo(output) }
                        } ?: throw IllegalArgumentException("Không mở được file sách ảnh CBZ")
                        persistedFilePath = savedCbz.absolutePath
                        try {
                            BookSourceType.LOCAL_CBZ to CbzParser.parseFile(savedCbz, titleFallback)
                        } catch (ex: Exception) {
                            savedCbz.delete()
                            throw ex
                        }
                    }

                    mime.contains("epub", true) -> {
                        val temp = LocalBookImporter.copyUriToTempFile(context, uri, "epub")
                        val mediaDir = File(context.filesDir, "books/media/epub_${System.currentTimeMillis()}")
                        try {
                            BookSourceType.LOCAL_EPUB to EpubParser.parseFile(temp, titleFallback, mediaOutputDir = mediaDir)
                        } finally {
                            temp.delete()
                        }
                    }

                    mime.contains("pdf", true) -> {
                        val pdfDir = File(context.filesDir, "books/files").apply { mkdirs() }
                        val savedPdf = File(pdfDir, "pdf_${System.currentTimeMillis()}.pdf")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            savedPdf.outputStream().use { output -> input.copyTo(output) }
                        } ?: throw IllegalArgumentException("Không mở được file PDF")
                        persistedFilePath = savedPdf.absolutePath
                        BookSourceType.LOCAL_PDF to PdfParser.parseFile(savedPdf, titleFallback)
                    }

                    else -> {
                        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: throw IllegalArgumentException("Định dạng file không hỗ trợ ($displayName). Hãy chọn .epub, .pdf, .cbz hoặc .txt")
                        BookSourceType.LOCAL_TXT to TxtParser.parseText(text, titleFallback)
                    }
                }
            }
        }

        val category = if (BookSourceType.isComic(sourceType)) "Sách ảnh / Truyện tranh" else "Sách cá nhân"
        saveParsedBook(
            parsed = parsed,
            category = category,
            sourceType = sourceType,
            sourceRef = uri.toString(),
            localFilePath = persistedFilePath
        )
    }

    /**
     * Imports an entire comic / picture-book folder (supporting 1,000+ chapters) as a single book:
     * - Subfolders of images (e.g. Series/Chap 1, Chap 2, ..., Chap 1158 containing jpg/png/webp)
     * - Multiple .cbz files inside a folder (e.g. Series/Chap 001.cbz, Chap 002.cbz, ...)
     * - A single folder directly containing image files (jpg, png, webp)
     */
    suspend fun importComicFolderUri(treeUri: Uri): Long = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalArgumentException("Không truy cập được thư mục sách ảnh")
        val bookTitle = root.name?.trim().takeIf { !it.isNullOrBlank() } ?: "Bộ sách ảnh"

        val children = root.listFiles()
        val subDirs = children
            .filter { it.isDirectory && !(it.name.orEmpty().startsWith(".")) }
            .sortedWith(compareBy(NaturalSortComparator) { it.name.orEmpty() })
        val directCbzFiles = children
            .filter {
                it.isFile && (
                    it.name.orEmpty().endsWith(".cbz", ignoreCase = true) ||
                        it.name.orEmpty().endsWith(".zip", ignoreCase = true)
                    )
            }
            .sortedWith(compareBy(NaturalSortComparator) { it.name.orEmpty() })
        val directImages = children
            .filter { it.isFile && ComicBookParser.isImageFileName(it.name.orEmpty()) }
            .sortedWith(compareBy(NaturalSortComparator) { it.name.orEmpty() })

        val chapters = mutableListOf<ParsedChapter>()
        var totalPages = 0
        var coverBytes: ByteArray? = null
        var persistedLocalPath: String? = null
        var resolvedSourceType = BookSourceType.LOCAL_COMIC_FOLDER

        // Case 1: Subfolders of chapter images (unlimited chapters, zero copying to internal storage)
        if (subDirs.isNotEmpty()) {
            for (subDir in subDirs) {
                val chapterImages = subDir.listFiles()
                    .filter { it.isFile && ComicBookParser.isImageFileName(it.name.orEmpty()) }
                    .sortedWith(compareBy(NaturalSortComparator) { it.name.orEmpty() })
                if (chapterImages.isEmpty()) continue

                if (coverBytes == null) {
                    coverBytes = readSmallImageBytes(chapterImages.first().uri)
                }
                val encodedPages = chapterImages.joinToString("\n") { img ->
                    ComicBookParser.encodeUriRef(img.uri.toString())
                }
                val chTitle = subDir.name?.trim().takeIf { !it.isNullOrBlank() } ?: "Chương ${chapters.size + 1}"
                chapters.add(ParsedChapter(title = chTitle, content = encodedPages))
                totalPages += chapterImages.size
            }
        }

        // Case 2: Multiple .cbz files in the folder -> combine into one unified multi-chapter series
        if (chapters.isEmpty() && directCbzFiles.isNotEmpty()) {
            val seriesDir = File(context.filesDir, "books/comics/series_${System.currentTimeMillis()}").apply { mkdirs() }
            persistedLocalPath = seriesDir.absolutePath
            resolvedSourceType = BookSourceType.LOCAL_CBZ

            directCbzFiles.forEachIndexed { idx, cbzDoc ->
                val safeName = "ch_${String.format("%05d", idx)}.cbz"
                val destFile = File(seriesDir, safeName)
                runCatching {
                    context.contentResolver.openInputStream(cbzDoc.uri)?.use { input ->
                        destFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    val fallbackChName = cbzDoc.name.orEmpty().substringBeforeLast('.').ifBlank { "Chương ${idx + 1}" }
                    val parsedCbz = CbzParser.parseFile(destFile, fallbackChName)
                    if (coverBytes == null) coverBytes = parsedCbz.coverBytes
                    parsedCbz.chapters.forEach { ch ->
                        chapters.add(ch)
                        totalPages += ch.content.lines().count { it.isNotBlank() }
                    }
                }.onFailure {
                    destFile.delete()
                }
            }
            if (chapters.isEmpty()) {
                seriesDir.deleteRecursively()
            }
        }

        // Case 3: Direct images inside root folder -> single chapter picture book
        if (chapters.isEmpty() && directImages.isNotEmpty()) {
            coverBytes = readSmallImageBytes(directImages.first().uri)
            val encodedPages = directImages.joinToString("\n") { img ->
                ComicBookParser.encodeUriRef(img.uri.toString())
            }
            chapters.add(ParsedChapter(title = bookTitle, content = encodedPages))
            totalPages = directImages.size
        }

        if (chapters.isEmpty()) {
            throw IllegalArgumentException(
                "Thư mục này không có ảnh (.jpg, .png, .webp) hay file .cbz nào. Hãy chọn thư mục chứa các chương truyện ảnh."
            )
        }

        saveParsedBook(
            parsed = ParsedBook(
                title = bookTitle,
                author = "Sách ảnh / Truyện tranh",
                description = "Bộ sách ảnh gồm ${chapters.size} chương ($totalPages trang ảnh).",
                language = "vi",
                coverBytes = coverBytes,
                chapters = chapters
            ),
            category = "Sách ảnh / Truyện tranh",
            sourceType = resolvedSourceType,
            sourceRef = treeUri.toString(),
            localFilePath = persistedLocalPath
        )
    }

    private fun readSmallImageBytes(uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readBytes()
            if (bytes.size in 1..(2 * 1024 * 1024)) bytes else null
        }
    }.getOrNull()

    suspend fun importFolderUri(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext 0
        var importedCount = 0
        val queue = ArrayDeque<DocumentFile>()
        queue.add(root)

        while (queue.isNotEmpty() && importedCount < 300) {
            val current = queue.removeFirst()
            for (child in current.listFiles()) {
                if (child.isDirectory) {
                    queue.add(child)
                } else if (child.isFile) {
                    val name = child.name.orEmpty().lowercase()
                    if (name.endsWith(".epub") || name.endsWith(".pdf") || name.endsWith(".txt") || name.endsWith(".cbz")) {
                        runCatching {
                            importLocalUri(child.uri)
                            importedCount++
                        }
                    }
                }
            }
        }
        importedCount
    }

    suspend fun browseDriveFolder(folderUrlOrId: String): com.bookandpeace.app.data.remote.DriveFolderListing =
        urlBookDownloader.listPublicDriveFolder(folderUrlOrId)

    suspend fun importFromUrl(rawUrl: String, suggestedTitle: String? = null): Long = withContext(Dispatchers.IO) {
        val trimmedUrl = rawUrl.trim()
        val downloaded = urlBookDownloader.downloadAndParse(trimmedUrl, suggestedTitleOverride = suggestedTitle)
        val existing = bookDao.findBySource(downloaded.sourceType, trimmedUrl)
        if (existing != null) return@withContext existing.id

        val category = if (BookSourceType.isComic(downloaded.sourceType)) {
            "Sách ảnh / Truyện tranh"
        } else {
            "Sách từ Link / Drive"
        }
        saveParsedBook(
            parsed = downloaded.parsedBook,
            category = category,
            sourceType = downloaded.sourceType,
            sourceRef = trimmedUrl,
            localFilePath = downloaded.savedLocalFilePath
        )
    }

    suspend fun downloadRemoteBook(item: RemoteCatalogBook): Long = withContext(Dispatchers.IO) {
        val existing = bookDao.findBySource(item.sourceType, item.sourceRef)
        if (existing != null) return@withContext existing.id

        val parsed = when (item.sourceType) {
            BookSourceType.WIKISOURCE -> wikisourceClient.downloadWork(item, lang = "vi")
            "EN_WIKISOURCE", "ARCHIVE_ORG", BookSourceType.GUTENBERG -> gutendexClient.downloadBook(item)
            BookSourceType.OPDS -> opdsClient.downloadEpub(context, item)
            else -> throw IllegalArgumentException("Nguồn sách không được hỗ trợ: ${item.sourceType}")
        }

        saveParsedBook(
            parsed = parsed,
            category = item.category,
            sourceType = item.sourceType,
            sourceRef = item.sourceRef,
            coverUrlFallback = item.coverUrl
        )
    }

    private suspend fun saveParsedBook(
        parsed: ParsedBook,
        category: String,
        sourceType: String,
        sourceRef: String,
        coverUrlFallback: String? = null,
        localFilePath: String? = null
    ): Long {
        var coverPath: String? = coverUrlFallback
        if (parsed.coverBytes != null && parsed.coverBytes.isNotEmpty()) {
            val coversDir = File(context.filesDir, "books/covers").apply { mkdirs() }
            val coverFile = File(coversDir, "cover_${System.currentTimeMillis()}.jpg")
            coverFile.writeBytes(parsed.coverBytes)
            coverPath = coverFile.absolutePath
        }

        val bookId = bookDao.insertBook(
            BookEntity(
                title = parsed.title,
                author = parsed.author,
                description = parsed.description,
                language = parsed.language,
                category = category,
                sourceType = sourceType,
                sourceRef = sourceRef,
                coverPath = coverPath,
                localFilePath = localFilePath,
                totalChapters = parsed.chapters.size,
                wordCount = parsed.totalWords
            )
        )

        val chapterEntities = parsed.chapters.mapIndexed { index, ch ->
            ChapterEntity(
                bookId = bookId,
                chapterIndex = index,
                title = ch.title,
                content = ch.content
            )
        }
        chapterDao.insertChapters(chapterEntities)
        return bookId
    }

    suspend fun saveBookmark(
        bookId: Long,
        chapterIndex: Int,
        chapterTitle: String,
        excerpt: String,
        note: String = ""
    ) {
        bookmarkDao.insertBookmark(
            BookmarkEntity(
                bookId = bookId,
                chapterIndex = chapterIndex,
                chapterTitle = chapterTitle,
                excerpt = excerpt.take(240),
                note = note
            )
        )
    }

    suspend fun deleteBook(bookId: Long) = withContext(Dispatchers.IO) {
        val scripts = storyScriptDao.getScriptsForBook(bookId)
        val book = bookDao.getBookById(bookId)
        book?.coverPath?.let { path ->
            if (path.startsWith(context.filesDir.absolutePath)) {
                runCatching { File(path).delete() }
            }
        }
        book?.localFilePath?.let { path ->
            if (path.startsWith(context.filesDir.absolutePath)) {
                runCatching { File(path).deleteRecursively() }
            }
        }
        bookDao.deleteBookById(bookId)
        scripts.forEach { script ->
            runCatching { File(context.filesDir, "audiobooks/script_${script.id}").deleteRecursively() }
        }
    }

    suspend fun startBackgroundStoryGeneration(
        bookId: Long,
        bookTitle: String,
        styleMode: String,
        aiProvider: String,
        ttsEngine: String,
        useDeepSummary: Boolean = true
    ): Long {
        val statusMsg = when (aiProvider) {
            com.bookandpeace.app.data.local.AiProviderType.OFFLINE_LOCAL ->
                "Đang tạo kịch bản tóm tắt Offline (0đ)..."
            else -> if (useDeepSummary) {
                "Đang viết kịch bản Kể Chuyện Sâu (chế độ tiết kiệm token)..."
            } else {
                "Đang xếp hàng chạy ngầm..."
            }
        }
        val scriptId = storyScriptDao.insertScript(
            StoryScriptEntity(
                bookId = bookId,
                title = "Kể chuyện sâu: $bookTitle",
                styleMode = styleMode,
                aiProvider = aiProvider,
                ttsEngine = ttsEngine,
                status = ScriptStatus.GENERATING_SCRIPT,
                statusMessage = statusMsg
            )
        )
        StoryGenerationWorker.enqueue(
            context = context,
            scriptId = scriptId,
            audioOnly = false,
            useDeepSummary = useDeepSummary
        )
        return scriptId
    }

    suspend fun retryScriptGeneration(
        script: StoryScriptEntity,
        aiProviderOverride: String? = null,
        ttsEngineOverride: String? = null,
        useDeepSummary: Boolean = true
    ) {
        val hasScript = script.rawScript.isNotBlank()
        val effectiveAi = aiProviderOverride ?: script.aiProvider
        val effectiveTts = ttsEngineOverride ?: script.ttsEngine
        storyScriptDao.updateScript(
            script.copy(
                aiProvider = effectiveAi,
                ttsEngine = effectiveTts,
                status = if (hasScript) ScriptStatus.GENERATING_AUDIO else ScriptStatus.GENERATING_SCRIPT,
                statusMessage = if (hasScript) "Đang thử thu âm lại..." else "Đang thử tạo lại kịch bản...",
                updatedAt = System.currentTimeMillis()
            )
        )
        StoryGenerationWorker.enqueue(
            context = context,
            scriptId = script.id,
            audioOnly = hasScript,
            useDeepSummary = useDeepSummary
        )
    }

    suspend fun startZeroTokenAudioFromDeepSummary(
        bookId: Long,
        entry: DeepSummaryEntry,
        ttsEngine: String
    ): Long {
        val scriptId = storyScriptDao.insertScript(
            StoryScriptEntity(
                bookId = bookId,
                title = "Tóm tắt Sâu (0 token): ${entry.titleVi}",
                styleMode = "VAN_VO_STANDARD",
                aiProvider = "PREBUILT_DEEP_SUMMARY",
                ttsEngine = ttsEngine,
                rawScript = entry.toZeroTokenAudioScript(),
                status = ScriptStatus.GENERATING_AUDIO,
                statusMessage = "Đang thu âm trực tiếp Bản Tóm Tắt Sâu (0 token Text API)..."
            )
        )
        StoryGenerationWorker.enqueue(context, scriptId, audioOnly = true, useDeepSummary = true)
        return scriptId
    }

    suspend fun saveDeepSummaryAsBook(entry: DeepSummaryEntry): Long = withContext(Dispatchers.IO) {
        val existing = bookDao.findBySource(BookSourceType.BUILTIN, "deep_${entry.id}")
        if (existing != null) {
            // Upgrade old short 5-chapter entry if a richer full narration is now bundled
            if (entry.hasFullNarration && existing.wordCount < 1100) {
                deleteBook(existing.id)
            } else {
                return@withContext existing.id
            }
        }

        val chapters = if (entry.hasFullNarration) {
            entry.narrationParts.mapIndexed { idx, part ->
                com.bookandpeace.app.data.parser.ParsedChapter(
                    title = "Hồi ${idx + 1}: ${part.title}",
                    content = part.content
                )
            }
        } else {
            listOf(
                com.bookandpeace.app.data.parser.ParsedChapter("1. Bối cảnh & Tầm vóc", entry.context),
                com.bookandpeace.app.data.parser.ParsedChapter("2. Nhân vật / Khái niệm cốt lõi", entry.charactersOrCoreConcepts),
                com.bookandpeace.app.data.parser.ParsedChapter("3. Tóm tắt sâu & Phân tích chi tiết", entry.deepAnalysis),
                com.bookandpeace.app.data.parser.ParsedChapter("4. Chi tiết đắt giá & Trích dẫn", entry.keyDetailsAndQuotes),
                com.bookandpeace.app.data.parser.ParsedChapter("5. Góc nhìn phê bình & chiêm nghiệm", entry.vanVoPerspective)
            )
        }
        saveParsedBook(
            parsed = ParsedBook(
                title = entry.titleVi,
                author = entry.author,
                description = if (entry.hasFullNarration) {
                    "Bản Sách nói Phân tích Đầy đủ (~${entry.estimatedMinutes} phút nghe). ${entry.context}"
                } else {
                    "Bản Tóm Tắt Sâu có sẵn. ${entry.context}"
                },
                language = "vi",
                chapters = chapters
            ),
            category = entry.category,
            sourceType = BookSourceType.BUILTIN,
            sourceRef = "deep_${entry.id}"
        )
    }

    suspend fun downloadPrioritySciencePack(limit: Int = 5): Int = withContext(Dispatchers.IO) {
        var successCount = 0
        for (item in GutendexClient.curatedScienceBooks.take(limit)) {
            runCatching {
                downloadRemoteBook(item)
                successCount++
            }
        }
        successCount
    }

    suspend fun createFromPastedScriptAndGenerateAudio(
        bookId: Long,
        bookTitle: String,
        styleMode: String,
        ttsEngine: String,
        pastedScript: String
    ): Long {
        val scriptId = storyScriptDao.insertScript(
            StoryScriptEntity(
                bookId = bookId,
                title = "Kể chuyện sâu (Từ App Gemini): $bookTitle",
                styleMode = styleMode,
                aiProvider = "GEMINI_APP_SHARE",
                ttsEngine = ttsEngine,
                rawScript = pastedScript.trim(),
                status = ScriptStatus.GENERATING_AUDIO,
                statusMessage = "Đang thu âm kịch bản chạy ngầm..."
            )
        )
        StoryGenerationWorker.enqueue(context, scriptId, audioOnly = true)
        return scriptId
    }

    suspend fun updateScriptAndRegenerateAudio(
        script: StoryScriptEntity,
        newRawScript: String,
        newTtsEngine: String
    ) {
        storyScriptDao.updateScript(
            script.copy(
                rawScript = newRawScript.trim(),
                ttsEngine = newTtsEngine,
                status = ScriptStatus.GENERATING_AUDIO,
                statusMessage = "Đang thu âm lại kịch bản đã chỉnh sửa...",
                updatedAt = System.currentTimeMillis()
            )
        )
        StoryGenerationWorker.enqueue(context, script.id, audioOnly = true)
    }

    suspend fun deleteScript(scriptId: Long) = withContext(Dispatchers.IO) {
        storyScriptDao.deleteScriptById(scriptId)
        runCatching { File(context.filesDir, "audiobooks/script_$scriptId").deleteRecursively() }
    }

    suspend fun getFullBookText(bookId: Long): String = withContext(Dispatchers.IO) {
        chapterDao.getChaptersForBook(bookId).joinToString("\n\n") { "### ${it.title}\n${it.content}" }
    }

    suspend fun clearAudioCacheBytes(): Long = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "audiobooks")
        val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        dir.deleteRecursively()
        size
    }

    fun getAudioCacheSizeBytes(): Long {
        val dir = File(context.filesDir, "audiobooks")
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}
