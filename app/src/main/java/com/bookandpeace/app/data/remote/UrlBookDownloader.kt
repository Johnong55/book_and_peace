package com.bookandpeace.app.data.remote

import android.content.Context
import com.bookandpeace.app.data.local.BookSourceType
import com.bookandpeace.app.data.parser.CbzParser
import com.bookandpeace.app.data.parser.EpubParser
import com.bookandpeace.app.data.parser.NaturalSortComparator
import com.bookandpeace.app.data.parser.ParsedBook
import com.bookandpeace.app.data.parser.PdfParser
import com.bookandpeace.app.data.parser.TxtParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.File
import java.util.zip.ZipFile

sealed class ResolvedDownloadUrl {
    data class DirectFile(val downloadUrl: String, val suggestedName: String) : ResolvedDownloadUrl()
    data class FolderOrWebPage(val originalUrl: String, val reason: String) : ResolvedDownloadUrl()
}

data class DownloadedUrlBook(
    val sourceType: String,
    val parsedBook: ParsedBook,
    val savedLocalFilePath: String? = null
)

data class DriveFolderItem(
    val id: String,
    val name: String,
    val isFolder: Boolean,
    val lastModified: String = "",
    val directUrl: String
) {
    val extension: String
        get() = if (isFolder) "" else name.substringAfterLast('.', "").lowercase()

    val isSupportedBook: Boolean
        get() = !isFolder && extension in setOf("pdf", "epub", "cbz", "zip", "txt", "md")
}

data class DriveFolderListing(
    val folderId: String,
    val folderTitle: String,
    val items: List<DriveFolderItem>
)

class UrlBookDownloader(
    private val context: Context,
    private val httpClient: OkHttpClient
) {
    companion object {
        private const val USER_AGENT = "BookAndPeace/1.0 (Personal Literature Reader; Android)"
        private val DRIVE_FILE_REGEX = Regex("drive\\.google\\.com/file/d/([a-zA-Z0-9_\\-]+)")
        private val DRIVE_ID_PARAM_REGEX = Regex("drive\\.google\\.com/(?:open|uc)\\?.*?(?:&|\\?)?id=([a-zA-Z0-9_\\-]+)")
        private val DRIVE_FOLDER_REGEX = Regex("drive\\.google\\.com/drive/(?:u/\\d+/)?folders/([a-zA-Z0-9_\\-]+)")
        private val DRIVE_EMBED_FOLDER_REGEX = Regex("drive\\.google\\.com/embeddedfolderview\\?.*?id=([a-zA-Z0-9_\\-]+)")
        private val GOOGLE_DOCS_REGEX = Regex("docs\\.google\\.com/document/d/([a-zA-Z0-9_\\-]+)")

        fun extractDriveFolderId(rawUrlOrId: String): String? {
            val trimmed = rawUrlOrId.trim()
            DRIVE_FOLDER_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            DRIVE_EMBED_FOLDER_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            return null
        }

        fun resolveUrl(rawUrl: String): ResolvedDownloadUrl {
            val trimmed = rawUrl.trim()
            require(trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                "Đường dẫn phải bắt đầu bằng http:// hoặc https://"
            }

            if (extractDriveFolderId(trimmed) != null) {
                return ResolvedDownloadUrl.FolderOrWebPage(
                    originalUrl = trimmed,
                    reason = "Đây là link Thư mục Google Drive (chứa nhiều file). Mở bằng trình duyệt kho Drive ngay trong app để chọn file cần tải."
                )
            }

            DRIVE_FILE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { fileId ->
                return ResolvedDownloadUrl.DirectFile(
                    downloadUrl = "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t",
                    suggestedName = "GoogleDrive_$fileId"
                )
            }

            DRIVE_ID_PARAM_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { fileId ->
                return ResolvedDownloadUrl.DirectFile(
                    downloadUrl = "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t",
                    suggestedName = "GoogleDrive_$fileId"
                )
            }

            GOOGLE_DOCS_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { docId ->
                return ResolvedDownloadUrl.DirectFile(
                    downloadUrl = "https://docs.google.com/document/d/$docId/export?format=epub",
                    suggestedName = "GoogleDoc_$docId"
                )
            }

            val cleanName = trimmed.substringBefore('?').substringAfterLast('/')
                .substringBeforeLast('.')
                .ifBlank { "Sach_tu_link" }

            return ResolvedDownloadUrl.DirectFile(
                downloadUrl = trimmed,
                suggestedName = cleanName
            )
        }

        /**
         * Parses Google Drive's public embedded folder HTML (`embeddedfolderview?id=...#list`).
         * Zero API key required for public/anyone-with-link Drive folders.
         */
        fun parseDriveFolderHtml(folderId: String, html: String): DriveFolderListing {
            val doc = Jsoup.parse(html)
            val title = doc.title().trim().ifBlank { "Thư mục Google Drive" }
            val entries = doc.select("div.flip-entry")

            if (entries.isEmpty() && (
                    html.contains("ServiceLogin", ignoreCase = true) ||
                        html.contains("accounts.google.com", ignoreCase = true) ||
                        title.contains("Sign in", ignoreCase = true)
                    )
            ) {
                throw IllegalStateException(
                    "Thư mục Google Drive này đang ở chế độ riêng tư. Hãy bật chia sẻ \"Bất kỳ ai có đường liên kết\" (Anyone with the link) rồi thử lại."
                )
            }

            val items = entries.mapNotNull { entry ->
                val link = entry.selectFirst("a[href]")
                val href = link?.attr("href").orEmpty()
                val rawEntryId = entry.id().removePrefix("entry-").trim()
                val isFolder = href.contains("/folders/", ignoreCase = true)
                val id = rawEntryId.ifBlank {
                    DRIVE_FOLDER_REGEX.find(href)?.groupValues?.getOrNull(1)
                        ?: DRIVE_FILE_REGEX.find(href)?.groupValues?.getOrNull(1)
                        ?: return@mapNotNull null
                }
                val name = entry.selectFirst(".flip-entry-title")?.text()?.trim()
                    ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val modified = entry.selectFirst(".flip-entry-last-modified")?.text()?.trim().orEmpty()
                val directUrl = if (isFolder) {
                    "https://drive.google.com/drive/folders/$id"
                } else {
                    "https://drive.google.com/file/d/$id/view"
                }
                DriveFolderItem(
                    id = id,
                    name = name,
                    isFolder = isFolder,
                    lastModified = modified,
                    directUrl = directUrl
                )
            }

            // Sort folders first (natural order), then files (natural order: Chap 1 < Chap 2 < Chap 10)
            val sorted = items.sortedWith(
                compareByDescending<DriveFolderItem> { it.isFolder }
                    .thenBy(NaturalSortComparator) { it.name }
            )

            return DriveFolderListing(
                folderId = folderId,
                folderTitle = title,
                items = sorted
            )
        }
    }

    suspend fun listPublicDriveFolder(folderUrlOrId: String): DriveFolderListing = withContext(Dispatchers.IO) {
        val folderId = extractDriveFolderId(folderUrlOrId)
            ?: folderUrlOrId.trim().takeIf { it.matches(Regex("[a-zA-Z0-9_\\-]{15,}")) }
            ?: throw IllegalArgumentException("Link thư mục Google Drive không hợp lệ")

        val embedUrl = "https://drive.google.com/embeddedfolderview?id=$folderId#list"
        val request = Request.Builder()
            .url(embedUrl)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Không truy cập được thư mục Google Drive (HTTP ${response.code}).")
            }
            val html = response.body?.string().orEmpty()
            parseDriveFolderHtml(folderId, html)
        }
    }

    suspend fun downloadAndParse(rawUrl: String, suggestedTitleOverride: String? = null): DownloadedUrlBook = withContext(Dispatchers.IO) {
        val resolved = resolveUrl(rawUrl)
        if (resolved is ResolvedDownloadUrl.FolderOrWebPage) {
            throw IllegalArgumentException(resolved.reason)
        }
        val target = resolved as ResolvedDownloadUrl.DirectFile
        val request = Request.Builder()
            .url(target.downloadUrl)
            .header("User-Agent", USER_AGENT)
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Không tải được file (HTTP ${response.code}). Kiểm tra quyền truy cập của link.")
            }

            val bodyStream = response.body?.byteStream() ?: throw IllegalStateException("File tải về bị rỗng")
            val contentDisposition = response.header("Content-Disposition").orEmpty()
            val headerFileName = extractFilenameFromHeader(contentDisposition)
            val fallbackTitle = suggestedTitleOverride?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                ?: headerFileName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
                ?: target.suggestedName

            // Stream directly to disk so large 20-50MB PDFs/CBZs never run out of RAM on Android
            val tempFile = File.createTempFile("url_book_", ".tmp", context.cacheDir)
            try {
                tempFile.outputStream().use { out -> bodyStream.copyTo(out) }
                if (tempFile.length() < 64) {
                    throw IllegalStateException("Nội dung tải về quá ngắn, không phải file sách")
                }

                val magic = ByteArray(4)
                tempFile.inputStream().use { it.read(magic) }
                val isZipMagic = magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()
                val isPdfMagic = magic[0] == 0x25.toByte() && magic[1] == 0x50.toByte() &&
                    magic[2] == 0x44.toByte() && magic[3] == 0x46.toByte()
                val contentType = response.header("Content-Type").orEmpty().lowercase()

                when {
                    isZipMagic || contentType.contains("epub") || headerFileName?.endsWith(".epub", true) == true || headerFileName?.endsWith(".cbz", true) == true -> {
                        val isEpubArchive = runCatching {
                            ZipFile(tempFile).use { it.getEntry("META-INF/container.xml") != null }
                        }.getOrDefault(false)

                        if (isEpubArchive) {
                            val mediaDir = File(context.filesDir, "books/media/epub_${System.currentTimeMillis()}")
                            DownloadedUrlBook(
                                sourceType = BookSourceType.LOCAL_EPUB,
                                parsedBook = EpubParser.parseFile(tempFile, fallbackTitle, mediaOutputDir = mediaDir)
                            )
                        } else {
                            val comicDir = File(context.filesDir, "books/comics").apply { mkdirs() }
                            val savedCbz = File(comicDir, "cbz_${System.currentTimeMillis()}.cbz")
                            tempFile.copyTo(savedCbz, overwrite = true)
                            try {
                                DownloadedUrlBook(
                                    sourceType = BookSourceType.LOCAL_CBZ,
                                    parsedBook = CbzParser.parseFile(savedCbz, fallbackTitle),
                                    savedLocalFilePath = savedCbz.absolutePath
                                )
                            } catch (ex: Exception) {
                                savedCbz.delete()
                                throw ex
                            }
                        }
                    }

                    isPdfMagic || contentType.contains("pdf") || headerFileName?.endsWith(".pdf", true) == true -> {
                        val pdfDir = File(context.filesDir, "books/files").apply { mkdirs() }
                        val savedPdf = File(pdfDir, "pdf_${System.currentTimeMillis()}.pdf")
                        tempFile.copyTo(savedPdf, overwrite = true)
                        DownloadedUrlBook(
                            sourceType = BookSourceType.LOCAL_PDF,
                            parsedBook = PdfParser.parseFile(savedPdf, fallbackTitle),
                            savedLocalFilePath = savedPdf.absolutePath
                        )
                    }

                    contentType.contains("text/html") -> {
                        throw IllegalArgumentException(
                            "Link này trả về trang web HTML (chưa phải file EPUB/PDF/CBZ trực tiếp hoặc yêu cầu đăng nhập)."
                        )
                    }

                    else -> {
                        val text = tempFile.readText(Charsets.UTF_8)
                        DownloadedUrlBook(
                            sourceType = BookSourceType.LOCAL_TXT,
                            parsedBook = TxtParser.parseText(text, fallbackTitle)
                        )
                    }
                }
            } finally {
                tempFile.delete()
            }
        }
    }

    private fun extractFilenameFromHeader(header: String): String? {
        val utf8Match = Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(header)
        if (utf8Match != null) {
            return runCatching { java.net.URLDecoder.decode(utf8Match.groupValues[1], "UTF-8") }.getOrNull()
        }
        val simpleMatch = Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(header)
        return simpleMatch?.groupValues?.getOrNull(1)?.trim()
    }
}
