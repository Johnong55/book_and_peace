package com.bookandpeace.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.RemoveRedEye
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.SwipeVertical
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bookandpeace.app.data.AppContainer
import com.bookandpeace.app.data.local.AmbientSoundMode
import com.bookandpeace.app.data.local.AppSettings
import com.bookandpeace.app.data.local.BookSourceType
import com.bookandpeace.app.data.local.ChapterEntity
import com.bookandpeace.app.data.local.ChapterHeader
import com.bookandpeace.app.data.local.PageTurnStyle
import com.bookandpeace.app.data.local.ReaderThemeMode
import com.bookandpeace.app.data.local.ReadingScrollMode
import com.bookandpeace.app.data.parser.EpubParser
import com.bookandpeace.app.data.parser.QuickChapterFilter
import com.bookandpeace.app.ui.theme.ReaderPalette
import com.bookandpeace.app.ui.theme.readerPaletteFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private sealed class ReaderBlock {
    data class Heading(val text: String) : ReaderBlock()
    data class Paragraph(val text: String) : ReaderBlock()
    data class InlineImage(val filePath: String) : ReaderBlock()
}

private data class FeedBlockItem(
    val chapterIndex: Int,
    val chapterTitle: String,
    val blockIndexInChapter: Int,
    val totalBlocksInChapter: Int,
    val block: ReaderBlock,
    val isChapterStart: Boolean
)

private fun parseChapterBlocks(chapter: ChapterEntity): List<ReaderBlock> {
    val result = mutableListOf<ReaderBlock>()
    result.add(ReaderBlock.Heading(chapter.title))
    for (raw in chapter.content.split("\n\n")) {
        val clean = raw.trim()
        if (clean.isBlank()) continue
        if (clean.startsWith(EpubParser.IMAGE_MARKER_PREFIX) && clean.endsWith(EpubParser.IMAGE_MARKER_SUFFIX)) {
            val path = clean.removePrefix(EpubParser.IMAGE_MARKER_PREFIX)
                .removeSuffix(EpubParser.IMAGE_MARKER_SUFFIX)
                .trim()
            if (path.isNotBlank()) result.add(ReaderBlock.InlineImage(path))
        } else {
            result.add(ReaderBlock.Paragraph(clean))
        }
    }
    return result
}

private fun paginateBlocks(
    blocks: List<ReaderBlock>,
    fontSizeSp: Float,
    lineHeightMultiplier: Float,
    screenHeightDp: Int,
    screenWidthDp: Int,
    horizontalMarginDp: Float
): List<List<ReaderBlock>> {
    if (blocks.isEmpty()) return emptyList()
    val usableWidthDp = (screenWidthDp - horizontalMarginDp * 2f).coerceAtLeast(220f)
    // Reserve generous vertical room for status bar, nav bar, and quiet footer so text never clips
    val usableHeightDp = (screenHeightDp - 196).coerceAtLeast(320)
    val charsPerLine = (usableWidthDp / (fontSizeSp * 0.57f)).toInt().coerceIn(20, 62)
    val lineHeightDp = fontSizeSp * lineHeightMultiplier
    val maxLinesPerPage = (usableHeightDp / lineHeightDp).toInt().coerceIn(9, 30)
    val paragraphGapLines = (14f / lineHeightDp).coerceAtLeast(0.45f)

    val pages = mutableListOf<List<ReaderBlock>>()
    var currentPage = mutableListOf<ReaderBlock>()
    var usedLines = 0f

    for (block in blocks) {
        val blockLines: Float = when (block) {
            is ReaderBlock.Heading -> ((block.text.length / (charsPerLine * 0.78f)) + 2.2f).coerceAtLeast(2.4f)
            is ReaderBlock.InlineImage -> (maxLinesPerPage * 0.62f).coerceAtLeast(7f)
            is ReaderBlock.Paragraph -> ((block.text.length.toFloat() / charsPerLine) + 1f) + paragraphGapLines
        }

        if (block is ReaderBlock.Paragraph && blockLines > maxLinesPerPage) {
            if (currentPage.isNotEmpty()) {
                pages.add(currentPage)
                currentPage = mutableListOf()
                usedLines = 0f
            }
            val maxChars = (charsPerLine * (maxLinesPerPage - 2)).coerceAtLeast(260)
            val sentences = block.text.split(Regex("(?<=[.!?…])\\s+"))
            val chunk = StringBuilder()
            for (s in sentences) {
                if (chunk.length + s.length + 1 > maxChars && chunk.isNotEmpty()) {
                    pages.add(listOf(ReaderBlock.Paragraph(chunk.toString().trim())))
                    chunk.clear()
                }
                if (chunk.isNotEmpty()) chunk.append(' ')
                chunk.append(s)
            }
            if (chunk.isNotEmpty()) {
                currentPage.add(ReaderBlock.Paragraph(chunk.toString().trim()))
                usedLines = (chunk.length.toFloat() / charsPerLine) + 1.5f
            }
        } else {
            if (usedLines + blockLines > maxLinesPerPage && currentPage.isNotEmpty()) {
                pages.add(currentPage)
                currentPage = mutableListOf()
                usedLines = 0f
            }
            currentPage.add(block)
            usedLines += blockLines
        }
    }
    if (currentPage.isNotEmpty()) {
        pages.add(currentPage)
    }
    return pages
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    bookId: Long,
    container: AppContainer,
    onBack: () -> Unit,
    onOpenStoryteller: (Long) -> Unit
) {
    val book by remember(bookId) {
        container.bookRepository.bookDao.observeBook(bookId)
            .distinctUntilChanged { old, new ->
                old?.id == new?.id &&
                    old?.title == new?.title &&
                    old?.localFilePath == new?.localFilePath &&
                    old?.sourceType == new?.sourceType
            }
    }.collectAsState(initial = null)
    val chapterHeaders by container.bookRepository.chapterDao.observeChapterHeaders(bookId).collectAsState(initial = emptyList())
    val bookmarks by container.bookRepository.bookmarkDao.observeBookmarks(bookId).collectAsState(initial = emptyList())
    val settings by container.userPreferences.settingsFlow.collectAsState(initial = AppSettings())

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val config = LocalConfiguration.current

    val isComicBook = remember(book?.sourceType) { BookSourceType.isComic(book?.sourceType) }
    val hasNativePdf = remember(book?.sourceType, book?.localFilePath) {
        book?.sourceType == BookSourceType.LOCAL_PDF &&
            !book?.localFilePath.isNullOrBlank() &&
            File(book!!.localFilePath!!).exists()
    }
    var useVisualPdfMode by remember(bookId, hasNativePdf) { mutableStateOf(hasNativePdf) }

    var currentChapterIndex by remember(bookId) { mutableIntStateOf(0) }
    var initializedProgress by remember(bookId) { mutableStateOf(false) }
    var currentChapter by remember(bookId) { mutableStateOf<ChapterEntity?>(null) }

    // Page & vertical-feed tracking for Text, Comic, and PDF modes
    var textCurrentPage by remember(bookId) { mutableIntStateOf(0) }
    var textTotalPages by remember(bookId) { mutableIntStateOf(1) }
    var pendingPageTarget by remember(bookId) { mutableIntStateOf(0) } // -1 means jump to last page of chapter
    var pendingScrubPage by remember(bookId) { mutableStateOf<Int?>(null) }
    var scrollChapterFraction by remember(bookId) { mutableFloatStateOf(0.05f) }
    var feedJumpSession by remember(bookId) { mutableIntStateOf(0) }
    var feedInitialBlockIndex by remember(bookId) { mutableIntStateOf(0) }

    var comicCurrentPage by remember(bookId) { mutableIntStateOf(0) }
    var comicTotalPages by remember(bookId) { mutableIntStateOf(1) }
    var comicZoomScale by remember(bookId) { mutableFloatStateOf(1f) }
    var pendingComicScrubPage by remember(bookId) { mutableStateOf<Int?>(null) }

    var pdfCurrentPage by remember(bookId) { mutableIntStateOf(0) }
    var pdfTotalPages by remember(bookId) { mutableIntStateOf(0) }
    var pdfZoomScale by remember(bookId) { mutableFloatStateOf(1f) }
    var pendingPdfVerticalPage by remember(bookId) { mutableStateOf<Int?>(null) }

    var lastAppliedScrollMode by remember(bookId) { mutableStateOf<ReadingScrollMode?>(null) }
    var saveProgressJob by remember(bookId) { mutableStateOf<Job?>(null) }

    // Clean immersive default: start reading immediately without bars blocking the page
    var barsVisible by remember(bookId) { mutableStateOf(false) }
    var showTapGuide by remember(bookId) { mutableStateOf(true) }
    var showTocSheet by remember { mutableStateOf(false) }
    var showDisplaySheet by remember { mutableStateOf(false) }
    var showSoundSheet by remember { mutableStateOf(false) }

    // Auto-dismiss subtle reading-mode guide after 3 seconds
    LaunchedEffect(bookId, settings.readingScrollMode) {
        delay(3000L)
        showTapGuide = false
    }

    LaunchedEffect(book?.id, chapterHeaders.size, hasNativePdf, isComicBook) {
        val loadedBook = book ?: return@LaunchedEffect
        if (!initializedProgress) {
            if (hasNativePdf) {
                pdfCurrentPage = loadedBook.currentScrollOffset.coerceAtLeast(0)
            } else if (isComicBook) {
                comicCurrentPage = loadedBook.currentScrollOffset.coerceAtLeast(0)
                feedInitialBlockIndex = loadedBook.currentScrollOffset.coerceAtLeast(0)
                feedJumpSession++
            } else {
                pendingPageTarget = loadedBook.currentScrollOffset.coerceAtLeast(0)
                feedInitialBlockIndex = loadedBook.currentScrollOffset.coerceAtLeast(0)
                feedJumpSession++
            }
            if (chapterHeaders.isNotEmpty()) {
                currentChapterIndex = loadedBook.currentChapterIndex.coerceIn(0, chapterHeaders.lastIndex)
            }
            initializedProgress = true
        }
    }

    // Load active chapter on Dispatchers.IO -> instant open, zero click lag
    LaunchedEffect(bookId, currentChapterIndex, chapterHeaders.size, isComicBook) {
        if (!isComicBook && chapterHeaders.isNotEmpty()) {
            val ch = withContext(Dispatchers.IO) {
                container.bookRepository.chapterDao.getChapter(bookId, currentChapterIndex)
            }
            currentChapter = ch
        }
    }

    // Gentle 20-20-20 ophthalmology eye-rest reminder
    LaunchedEffect(settings.eyeRestReminderEnabled) {
        if (settings.eyeRestReminderEnabled) {
            while (true) {
                delay(20L * 60L * 1000L)
                snackbarHostState.showSnackbar("Quy tắc 20-20-20: Nghỉ mắt 20 giây nhìn xa 6m để giảm mỏi mắt nhé!")
            }
        }
    }

    val palette = readerPaletteFor(settings.readerTheme)
    val haptics = rememberBookHaptics(enabled = settings.readerHapticsEnabled)
    val soundEngine = rememberBookSoundEngine(
        pageSoundEnabled = settings.readerPageSoundEnabled,
        ambientMode = settings.readerAmbientSound,
        ambientVolume = settings.readerAmbientVolume
    )

    // Native PDF engine & pager state lifted here so bottom slider & tap zones stay perfectly in sync
    val pdfEngine = if (useVisualPdfMode && hasNativePdf) {
        rememberPdfRenderEngine(book!!.localFilePath!!)
    } else null
    val pdfPageCount = pdfEngine?.pageCount ?: 1
    val pdfPagerState = rememberPagerState(
        initialPage = pdfCurrentPage.coerceIn(0, (pdfPageCount - 1).coerceAtLeast(0)),
        pageCount = { pdfPageCount.coerceAtLeast(1) }
    )

    // Sync initial PDF page when book progress loads (works for both Tap-Right and Vertical Feed)
    LaunchedEffect(initializedProgress, pdfEngine) {
        if (initializedProgress && pdfEngine != null && pdfEngine.pageCount > 0) {
            val target = pdfCurrentPage.coerceIn(0, pdfEngine.pageCount - 1)
            if (pdfPagerState.currentPage != target) {
                pdfPagerState.scrollToPage(target)
            }
            if (settings.readingScrollMode == ReadingScrollMode.VERTICAL_FEED) {
                pendingPdfVerticalPage = target
            }
        }
    }

    // Parse & paginate active text chapter off the main thread
    var blocks by remember(currentChapter?.id) { mutableStateOf<List<ReaderBlock>>(emptyList()) }
    var pages by remember(
        currentChapter?.id,
        settings.readerFontSizeSp,
        settings.readerLineHeightMultiplier,
        settings.readerHorizontalMarginDp,
        settings.readerPaginatedMode
    ) {
        mutableStateOf<List<List<ReaderBlock>>>(emptyList())
    }

    LaunchedEffect(
        currentChapter?.id,
        settings.readerFontSizeSp,
        settings.readerLineHeightMultiplier,
        settings.readerHorizontalMarginDp,
        settings.readerPaginatedMode,
        useVisualPdfMode,
        isComicBook
    ) {
        val ch = currentChapter ?: return@LaunchedEffect
        if (useVisualPdfMode || isComicBook) return@LaunchedEffect
        val parsed = withContext(Dispatchers.Default) { parseChapterBlocks(ch) }
        blocks = parsed
        if (settings.readerPaginatedMode) {
            val paginated = withContext(Dispatchers.Default) {
                paginateBlocks(
                    blocks = parsed,
                    fontSizeSp = settings.readerFontSizeSp,
                    lineHeightMultiplier = settings.readerLineHeightMultiplier,
                    screenHeightDp = config.screenHeightDp,
                    screenWidthDp = config.screenWidthDp,
                    horizontalMarginDp = settings.readerHorizontalMarginDp
                )
            }
            pages = paginated
            textTotalPages = paginated.size.coerceAtLeast(1)
        }
    }

    // Preserve exact reading spot smoothly when user switches between Mode 1 (Tap Right) & Mode 2 (Vertical Feed)
    LaunchedEffect(settings.readingScrollMode, initializedProgress) {
        if (!initializedProgress) return@LaunchedEffect
        val previous = lastAppliedScrollMode
        val current = settings.readingScrollMode
        if (previous != null && previous != current) {
            if (isComicBook) {
                feedInitialBlockIndex = comicCurrentPage
                feedJumpSession++
            } else if (useVisualPdfMode) {
                if (current == ReadingScrollMode.VERTICAL_FEED) {
                    pendingPdfVerticalPage = pdfCurrentPage
                } else {
                    val target = pdfCurrentPage.coerceIn(0, (pdfPagerState.pageCount - 1).coerceAtLeast(0))
                    if (pdfPagerState.currentPage != target) {
                        pdfPagerState.scrollToPage(target)
                    }
                }
            } else {
                if (current == ReadingScrollMode.VERTICAL_FEED) {
                    val approxBlock = if (blocks.isNotEmpty() && textTotalPages > 0) {
                        ((textCurrentPage.toFloat() / textTotalPages.toFloat()) * blocks.size)
                            .roundToInt()
                            .coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
                    } else 0
                    feedInitialBlockIndex = approxBlock
                    feedJumpSession++
                } else {
                    val approxPage = (scrollChapterFraction * textTotalPages.coerceAtLeast(1))
                        .roundToInt()
                        .coerceIn(0, (textTotalPages - 1).coerceAtLeast(0))
                    pendingPageTarget = approxPage
                }
            }
            showTapGuide = true
        }
        lastAppliedScrollMode = current
    }

    fun switchReadingMode(mode: ReadingScrollMode) {
        if (settings.readingScrollMode == mode) return
        haptics.onUiTick()
        scope.launch { container.userPreferences.setReadingScrollMode(mode) }
    }

    fun jumpToChapterExplicitly(targetIndex: Int, openAtLastPage: Boolean = false) {
        if (chapterHeaders.isEmpty()) return
        val clamped = targetIndex.coerceIn(0, chapterHeaders.lastIndex)
        pendingPageTarget = if (openAtLastPage) -1 else 0
        feedInitialBlockIndex = if (openAtLastPage && isComicBook) -1 else 0
        comicCurrentPage = 0
        comicZoomScale = 1f
        scrollChapterFraction = 0.02f
        currentChapterIndex = clamped
        feedJumpSession++
    }

    fun goToPrevChapter(openAtLastPage: Boolean) {
        if (currentChapterIndex > 0) {
            haptics.onChapterBoundary()
            soundEngine.playChapterTurn()
            jumpToChapterExplicitly(currentChapterIndex - 1, openAtLastPage = openAtLastPage)
        } else {
            haptics.onBookBoundary()
        }
    }

    fun goToNextChapter() {
        if (currentChapterIndex < chapterHeaders.lastIndex) {
            haptics.onChapterBoundary()
            soundEngine.playChapterTurn()
            jumpToChapterExplicitly(currentChapterIndex + 1, openAtLastPage = false)
        } else {
            haptics.onBookBoundary()
        }
    }

    fun saveTextProgress(chapterIdx: Int, offsetIdx: Int, debounced: Boolean = false) {
        saveProgressJob?.cancel()
        saveProgressJob = scope.launch(Dispatchers.IO) {
            if (debounced) delay(350L)
            container.bookRepository.bookDao.updateReadingProgress(
                bookId = bookId,
                chapterIndex = chapterIdx,
                scrollOffset = offsetIdx,
                timestamp = System.currentTimeMillis()
            )
        }
    }

    val progressFraction = remember(
        isComicBook,
        comicCurrentPage,
        comicTotalPages,
        useVisualPdfMode,
        pdfCurrentPage,
        pdfTotalPages,
        currentChapterIndex,
        chapterHeaders.size,
        textCurrentPage,
        textTotalPages,
        scrollChapterFraction,
        settings.readerPaginatedMode
    ) {
        if (useVisualPdfMode && pdfTotalPages > 0) {
            (pdfCurrentPage + 1).toFloat() / pdfTotalPages.toFloat()
        } else if (isComicBook && chapterHeaders.isNotEmpty()) {
            val chapterShare = 1f / chapterHeaders.size.toFloat()
            val intraChapter = (comicCurrentPage + 1).toFloat() / comicTotalPages.coerceAtLeast(1).toFloat()
            ((currentChapterIndex + intraChapter) * chapterShare).coerceIn(0f, 1f)
        } else if (chapterHeaders.isNotEmpty()) {
            val chapterShare = 1f / chapterHeaders.size.toFloat()
            val intraChapter = if (settings.readerPaginatedMode && textTotalPages > 0) {
                (textCurrentPage + 1).toFloat() / textTotalPages.toFloat()
            } else {
                scrollChapterFraction.coerceIn(0.02f, 1f)
            }
            ((currentChapterIndex + intraChapter) * chapterShare).coerceIn(0f, 1f)
        } else 0f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // =========================================================================
        // LAYER 1: FULL-SCREEN READING CANVAS (Never jumps when menus toggle!)
        // =========================================================================
        if (isComicBook) {
            if (chapterHeaders.isEmpty() || !initializedProgress) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), color = palette.accent)
                }
            } else {
                ComicBookReaderCanvas(
                    bookId = bookId,
                    bookTitle = book?.title.orEmpty(),
                    chapterHeaders = chapterHeaders,
                    currentChapterIndex = currentChapterIndex,
                    initialPageIndex = feedInitialBlockIndex,
                    jumpSessionKey = feedJumpSession,
                    pendingScrubPage = pendingComicScrubPage,
                    zoomScale = comicZoomScale,
                    onZoomScaleChange = { comicZoomScale = it },
                    chapterLoader = { idx ->
                        container.bookRepository.chapterDao.getChapter(bookId, idx)
                    },
                    settings = settings,
                    palette = palette,
                    haptics = haptics,
                    soundEngine = soundEngine,
                    onInteractionStart = {
                        showTapGuide = false
                        if (barsVisible) barsVisible = false
                    },
                    onTapToggleMenu = {
                        showTapGuide = false
                        haptics.onUiTick()
                        barsVisible = !barsVisible
                    },
                    onProgressChanged = { chIdx, pageIdx, totalInChapter ->
                        if (currentChapterIndex != chIdx) {
                            currentChapterIndex = chIdx
                        }
                        comicCurrentPage = pageIdx
                        comicTotalPages = totalInChapter.coerceAtLeast(1)
                        saveTextProgress(chIdx, pageIdx, debounced = true)
                    },
                    onScrubConsumed = { pendingComicScrubPage = null },
                    onBoundaryPrevChapter = { goToPrevChapter(openAtLastPage = true) },
                    onBoundaryNextChapter = { goToNextChapter() },
                    onJumpToChapterExplicitly = { target -> jumpToChapterExplicitly(target, openAtLastPage = false) }
                )
            }
        } else if (useVisualPdfMode && hasNativePdf) {
            PdfBookPagerCanvas(
                engine = pdfEngine,
                pdfFilePath = book!!.localFilePath!!,
                currentPage = pdfCurrentPage,
                pagerState = pdfPagerState,
                themeMode = settings.readerTheme,
                scrollMode = settings.readingScrollMode,
                pageTurnStyle = settings.readerPageTurnStyle,
                palette = palette,
                haptics = haptics,
                soundEngine = soundEngine,
                zoomScale = pdfZoomScale,
                pendingVerticalScrollPage = pendingPdfVerticalPage,
                onVerticalScrollConsumed = { pendingPdfVerticalPage = null },
                onInteractionStart = {
                    showTapGuide = false
                    if (barsVisible) barsVisible = false
                },
                onPageSelected = { newPage ->
                    pdfCurrentPage = newPage
                    scope.launch {
                        if (pdfPagerState.currentPage != newPage) {
                            pdfPagerState.scrollToPage(newPage.coerceIn(0, (pdfPagerState.pageCount - 1).coerceAtLeast(0)))
                        }
                    }
                },
                onTapLeftSlide = {
                    showTapGuide = false
                    if (barsVisible) barsVisible = false
                    if (pdfPagerState.currentPage > 0) {
                        haptics.onPageLift()
                        soundEngine.playPageFlip()
                        scope.launch {
                            pdfPagerState.flipToPageRealistic(
                                targetPage = pdfPagerState.currentPage - 1,
                                style = PageTurnStyle.SMOOTH_SLIDE
                            )
                        }
                    } else {
                        haptics.onBookBoundary()
                    }
                },
                onTapCenter = {
                    showTapGuide = false
                    haptics.onUiTick()
                    barsVisible = !barsVisible
                },
                onTapRightSlide = {
                    showTapGuide = false
                    if (barsVisible) barsVisible = false
                    if (pdfPagerState.currentPage < pdfPagerState.pageCount - 1) {
                        haptics.onPageLift()
                        soundEngine.playPageFlip()
                        scope.launch {
                            pdfPagerState.flipToPageRealistic(
                                targetPage = pdfPagerState.currentPage + 1,
                                style = PageTurnStyle.SMOOTH_SLIDE
                            )
                        }
                    } else {
                        haptics.onBookBoundary()
                    }
                },
                onBoundaryPrev = {
                    haptics.onBookBoundary()
                },
                onBoundaryNext = {
                    haptics.onBookBoundary()
                },
                onPageChanged = { pageIdx, total ->
                    pdfCurrentPage = pageIdx
                    pdfTotalPages = total
                    scope.launch(Dispatchers.IO) {
                        val approxChapter = if (total > 0 && chapterHeaders.isNotEmpty()) {
                            (pageIdx * chapterHeaders.size / total).coerceIn(0, chapterHeaders.lastIndex)
                        } else 0
                        container.bookRepository.bookDao.updateReadingProgress(
                            bookId = bookId,
                            chapterIndex = approxChapter,
                            scrollOffset = pageIdx,
                            timestamp = System.currentTimeMillis()
                        )
                    }
                }
            )
        } else {
            if (settings.readingScrollMode == ReadingScrollMode.VERTICAL_FEED) {
                if (chapterHeaders.isEmpty() || !initializedProgress) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), color = palette.accent)
                    }
                } else {
                    VerticalFeedTextCanvas(
                        bookId = bookId,
                        bookTitle = book?.title.orEmpty(),
                        chapterHeaders = chapterHeaders,
                        startChapterIndex = currentChapterIndex,
                        initialBlockIndex = feedInitialBlockIndex,
                        jumpSessionKey = feedJumpSession,
                        chapterLoader = { idx ->
                            container.bookRepository.chapterDao.getChapter(bookId, idx)
                        },
                        settings = settings,
                        palette = palette,
                        onInteractionStart = {
                            showTapGuide = false
                            if (barsVisible) barsVisible = false
                        },
                        onTapToggleMenu = {
                            showTapGuide = false
                            haptics.onUiTick()
                            barsVisible = !barsVisible
                        },
                        onProgressChanged = { chIdx, blockIdx, fraction ->
                            if (currentChapterIndex != chIdx) {
                                currentChapterIndex = chIdx
                            }
                            scrollChapterFraction = fraction
                            saveTextProgress(chIdx, blockIdx, debounced = true)
                        },
                        onJumpToPrevChapter = { prevIdx ->
                            haptics.onChapterBoundary()
                            jumpToChapterExplicitly(prevIdx, openAtLastPage = false)
                        }
                    )
                }
            } else {
                val loadedChapter = currentChapter
                if (loadedChapter == null || blocks.isEmpty() || pages.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), color = palette.accent)
                    }
                } else {
                    PaginatedBookCanvas(
                        chapterId = loadedChapter.id,
                        pages = pages,
                        pendingPageTarget = pendingPageTarget,
                        pendingScrubPage = pendingScrubPage,
                        settings = settings,
                        palette = palette,
                        haptics = haptics,
                        soundEngine = soundEngine,
                        onInteractionStart = {
                            showTapGuide = false
                            if (barsVisible) barsVisible = false
                        },
                        onPageResolved = { resolvedPage ->
                            textCurrentPage = resolvedPage
                            textTotalPages = pages.size
                            pendingPageTarget = resolvedPage
                            pendingScrubPage = null
                            saveTextProgress(currentChapterIndex, resolvedPage, debounced = false)
                        },
                        onBoundaryPrevChapter = { goToPrevChapter(openAtLastPage = true) },
                        onBoundaryNextChapter = { goToNextChapter() },
                        onTapCenter = {
                            showTapGuide = false
                            haptics.onUiTick()
                            barsVisible = !barsVisible
                        }
                    )
                }
            }
        }

        // =========================================================================
        // LAYER 2: QUIET E-READER FOOTER (Always crisp & unobtrusive when reading)
        // =========================================================================
        if (!barsVisible) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = settings.readerHorizontalMarginDp.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val leftLabel = if (useVisualPdfMode) {
                        book?.title.orEmpty()
                    } else {
                        chapterHeaders.getOrNull(currentChapterIndex)?.title
                            ?: currentChapter?.title
                            ?: "Chương ${currentChapterIndex + 1}"
                    }
                    val rightLabel = if (isComicBook) {
                        "Trang ${comicCurrentPage + 1}/$comicTotalPages  •  Ch.${currentChapterIndex + 1}/${chapterHeaders.size.coerceAtLeast(1)}"
                    } else if (useVisualPdfMode && pdfTotalPages > 0) {
                        "Trang ${pdfCurrentPage + 1}/$pdfTotalPages  •  ${(progressFraction * 100).roundToInt()}%"
                    } else if (settings.readerPaginatedMode) {
                        "Trang ${textCurrentPage + 1}/$textTotalPages  •  ${(progressFraction * 100).roundToInt()}%"
                    } else {
                        "Chương ${currentChapterIndex + 1}/${chapterHeaders.size.coerceAtLeast(1)}  •  ${(progressFraction * 100).roundToInt()}%"
                    }
                    Text(
                        text = leftLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondaryText.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    )
                    Text(
                        text = rightLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondaryText.copy(alpha = 0.78f)
                    )
                }
                Spacer(Modifier.height(3.dp))
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .clip(CircleShape),
                    color = palette.accent.copy(alpha = 0.55f),
                    trackColor = palette.outline.copy(alpha = 0.28f)
                )
            }
        }

        // =========================================================================
        // SUBTLE ONE-TIME READING-MODE GUIDE PILL (Non-blocking, auto-fades out)
        // =========================================================================
        AnimatedVisibility(
            visible = showTapGuide && !barsVisible,
            enter = fadeIn(tween(250)),
            exit = fadeOut(tween(450)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 38.dp, start = 16.dp, end = 16.dp)
        ) {
            Surface(
                color = palette.barSurface.copy(alpha = 0.94f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.5f)),
                shadowElevation = 2.dp
            ) {
                val guideText = when (settings.readingScrollMode) {
                    ReadingScrollMode.TAP_RIGHT_PAGE ->
                        "◀ Chạm trái: Lật lại   •   Giữa: Menu   •   Chạm phải: Lật tiếp ▶"
                    ReadingScrollMode.VERTICAL_FEED ->
                        "↑ Lướt từ dưới lên để đọc liên tục   •   Chạm màn hình: Menu"
                }
                Text(
                    text = guideText,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        // =========================================================================
        // LAYER 3: CLEAN FLOATING TOP BAR OVERLAY
        // =========================================================================
        AnimatedVisibility(
            visible = barsVisible,
            enter = slideInVertically(tween(200)) { -it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180)) { -it } + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = palette.barSurface.copy(alpha = 0.97f),
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Quay lại",
                                tint = palette.text
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp)
                        ) {
                            Text(
                                text = book?.title.orEmpty(),
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subtitle = if (isComicBook && chapterHeaders.isNotEmpty()) {
                                "Sách ảnh • Chương ${currentChapterIndex + 1}/${chapterHeaders.size} • Trang ${comicCurrentPage + 1}/$comicTotalPages"
                            } else if (useVisualPdfMode && pdfTotalPages > 0) {
                                "Trang gốc PDF • ${pdfCurrentPage + 1}/$pdfTotalPages"
                            } else if (chapterHeaders.isNotEmpty()) {
                                "Chương ${currentChapterIndex + 1}/${chapterHeaders.size}" +
                                    if (settings.readerPaginatedMode) " • Trang ${textCurrentPage + 1}/$textTotalPages" else ""
                            } else ""
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (hasNativePdf) {
                            Surface(
                                color = palette.accentContainer,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        useVisualPdfMode = !useVisualPdfMode
                                        pdfZoomScale = 1f
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        if (useVisualPdfMode) Icons.Default.Description else Icons.Default.Image,
                                        contentDescription = null,
                                        tint = palette.onAccentContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (useVisualPdfMode) "Bản chữ" else "Bản PDF",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.onAccentContainer
                                    )
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                        }

                        if (!useVisualPdfMode) {
                            IconButton(
                                onClick = {
                                    if (isComicBook) {
                                        val header = chapterHeaders.getOrNull(currentChapterIndex)
                                        if (header != null) {
                                            scope.launch {
                                                container.bookRepository.saveBookmark(
                                                    bookId = bookId,
                                                    chapterIndex = currentChapterIndex,
                                                    chapterTitle = header.title,
                                                    excerpt = "Sách ảnh • Trang ${comicCurrentPage + 1}/$comicTotalPages"
                                                )
                                                snackbarHostState.showSnackbar("Đã đánh dấu: ${header.title}")
                                            }
                                        }
                                    } else {
                                        currentChapter?.let { ch ->
                                            scope.launch {
                                                container.bookRepository.saveBookmark(
                                                    bookId = bookId,
                                                    chapterIndex = currentChapterIndex,
                                                    chapterTitle = ch.title,
                                                    excerpt = ch.content.take(180)
                                                )
                                                snackbarHostState.showSnackbar("Đã đánh dấu: ${ch.title}")
                                            }
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Default.BookmarkAdd,
                                    contentDescription = "Đánh dấu trang",
                                    tint = palette.text
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = palette.outline.copy(alpha = 0.35f))
                }
            }
        }

        // =========================================================================
        // LAYER 4: THUMB-FRIENDLY FLOATING BOTTOM CONTROL PANEL
        // =========================================================================
        AnimatedVisibility(
            visible = barsVisible,
            enter = slideInVertically(tween(200)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(160)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                color = palette.barSurface.copy(alpha = 0.98f),
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.35f)),
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isComicBook) {
                        // Comic Mode: Chapter arrows + Page scrubber + Zoom cycle pill
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                enabled = currentChapterIndex > 0,
                                onClick = { goToPrevChapter(openAtLastPage = false) }
                            ) {
                                Icon(
                                    Icons.Default.ChevronLeft,
                                    contentDescription = "Chương trước",
                                    tint = if (currentChapterIndex > 0) palette.text else palette.secondaryText.copy(alpha = 0.35f)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = chapterHeaders.getOrNull(currentChapterIndex)?.title
                                        ?: "Chương ${currentChapterIndex + 1}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Trang ${comicCurrentPage + 1}/$comicTotalPages  •  Chương ${currentChapterIndex + 1}/${chapterHeaders.size.coerceAtLeast(1)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.secondaryText
                                )
                            }
                            Surface(
                                color = palette.accentContainer,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        comicZoomScale = when {
                                            comicZoomScale < 1.3f -> 1.6f
                                            comicZoomScale < 1.9f -> 2.15f
                                            else -> 1.0f
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        Icons.Default.ZoomIn,
                                        contentDescription = "Phóng to tranh",
                                        tint = palette.onAccentContainer,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = String.format("%.1fx", comicZoomScale),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.onAccentContainer
                                    )
                                }
                            }
                            IconButton(
                                enabled = currentChapterIndex < chapterHeaders.lastIndex,
                                onClick = { goToNextChapter() }
                            ) {
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = "Chương sau",
                                    tint = if (currentChapterIndex < chapterHeaders.lastIndex) palette.text else palette.secondaryText.copy(alpha = 0.35f)
                                )
                            }
                        }
                        if (comicTotalPages > 1) {
                            var comicScrubVal by remember(comicCurrentPage, currentChapterIndex) {
                                mutableIntStateOf(comicCurrentPage)
                            }
                            Slider(
                                value = comicScrubVal.toFloat().coerceIn(0f, (comicTotalPages - 1).toFloat()),
                                onValueChange = { comicScrubVal = it.roundToInt().coerceIn(0, comicTotalPages - 1) },
                                onValueChangeFinished = { pendingComicScrubPage = comicScrubVal },
                                valueRange = 0f..(comicTotalPages - 1).toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.accent,
                                    activeTrackColor = palette.accent
                                )
                            )
                        }
                    } else if (useVisualPdfMode && pdfTotalPages > 0) {
                        // PDF Page Scrubber + Zoom cycle pill
                        var sliderVal by remember(pdfCurrentPage) { mutableIntStateOf(pdfCurrentPage) }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Trang ${sliderVal + 1} / $pdfTotalPages (${(progressFraction * 100).roundToInt()}%)",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.text
                            )
                            Surface(
                                color = palette.accentContainer,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        pdfZoomScale = when {
                                            pdfZoomScale < 1.3f -> 1.6f
                                            pdfZoomScale < 1.9f -> 2.15f
                                            else -> 1.0f
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.ZoomIn,
                                        contentDescription = "Phóng to trang PDF",
                                        tint = palette.onAccentContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Thu phóng ${String.format("%.1fx", pdfZoomScale)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.onAccentContainer
                                    )
                                }
                            }
                        }
                        if (pdfTotalPages > 1) {
                            Slider(
                                value = sliderVal.toFloat(),
                                onValueChange = { sliderVal = it.roundToInt().coerceIn(0, pdfTotalPages - 1) },
                                onValueChangeFinished = {
                                    pdfCurrentPage = sliderVal
                                    if (settings.readingScrollMode == ReadingScrollMode.VERTICAL_FEED) {
                                        pendingPdfVerticalPage = sliderVal
                                    } else {
                                        scope.launch { pdfPagerState.scrollToPage(sliderVal) }
                                    }
                                },
                                valueRange = 0f..(pdfTotalPages - 1).toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.accent,
                                    activeTrackColor = palette.accent
                                )
                            )
                        }
                    } else {
                        // Text Mode: Quick chapter jump + page scrubber
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                enabled = currentChapterIndex > 0,
                                onClick = { goToPrevChapter(openAtLastPage = false) }
                            ) {
                                Icon(
                                    Icons.Default.ChevronLeft,
                                    contentDescription = "Chương trước",
                                    tint = if (currentChapterIndex > 0) palette.text else palette.secondaryText.copy(alpha = 0.35f)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = chapterHeaders.getOrNull(currentChapterIndex)?.title
                                        ?: currentChapter?.title
                                        ?: "Chương ${currentChapterIndex + 1}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (settings.readerPaginatedMode) {
                                        "Trang ${textCurrentPage + 1}/$textTotalPages  •  Chương ${currentChapterIndex + 1}/${chapterHeaders.size.coerceAtLeast(1)}  •  ${(progressFraction * 100).roundToInt()}%"
                                    } else {
                                        "Chương ${currentChapterIndex + 1}/${chapterHeaders.size.coerceAtLeast(1)}  •  ${(progressFraction * 100).roundToInt()}%"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.secondaryText
                                )
                            }
                            IconButton(
                                enabled = currentChapterIndex < chapterHeaders.lastIndex,
                                onClick = { goToNextChapter() }
                            ) {
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = "Chương sau",
                                    tint = if (currentChapterIndex < chapterHeaders.lastIndex) palette.text else palette.secondaryText.copy(alpha = 0.35f)
                                )
                            }
                        }

                        if (settings.readerPaginatedMode && textTotalPages > 1) {
                            var scrubVal by remember(textCurrentPage, currentChapterIndex) {
                                mutableIntStateOf(textCurrentPage)
                            }
                            Slider(
                                value = scrubVal.toFloat(),
                                onValueChange = { scrubVal = it.roundToInt().coerceIn(0, textTotalPages - 1) },
                                onValueChangeFinished = { pendingScrubPage = scrubVal },
                                valueRange = 0f..(textTotalPages - 1).toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.accent,
                                    activeTrackColor = palette.accent
                                )
                            )
                        }
                    }

                    // 1-Tap 2-Mode Switcher: Mode 1 (Tap Right) vs Mode 2 (Vertical Newsfeed)
                    ReadingModeSegmentedBar(
                        selectedMode = settings.readingScrollMode,
                        palette = palette,
                        onSelect = { mode -> switchReadingMode(mode) }
                    )

                    HorizontalDivider(color = palette.outline.copy(alpha = 0.25f))

                    // Big Thumb-Friendly Action Buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!useVisualPdfMode) {
                            ReaderQuickAction(
                                icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                                label = "Mục lục",
                                tint = palette.text,
                                onClick = {
                                    haptics.onUiTick()
                                    showTocSheet = true
                                }
                            )
                        }
                        ReaderQuickAction(
                            icon = Icons.Default.RemoveRedEye,
                            label = if (isComicBook) "Hiển thị" else "Chữ & Mắt",
                            tint = palette.text,
                            onClick = {
                                haptics.onUiTick()
                                showDisplaySheet = true
                            }
                        )
                        val ambientActive = settings.readerAmbientSound != AmbientSoundMode.OFF
                        ReaderQuickAction(
                            icon = Icons.Default.GraphicEq,
                            label = if (ambientActive) settings.readerAmbientSound.label else "Âm thanh",
                            tint = if (ambientActive) palette.secondaryAccent else palette.text,
                            onClick = {
                                haptics.onUiTick()
                                showSoundSheet = true
                            }
                        )
                        ReaderQuickAction(
                            icon = if (settings.readerTheme.isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                            label = if (settings.readerTheme.isDark) "Ban ngày" else "Ban đêm",
                            tint = palette.text,
                            onClick = {
                                haptics.onUiTick()
                                val nextTheme = if (settings.readerTheme.isDark) {
                                    ReaderThemeMode.SEPIA
                                } else {
                                    ReaderThemeMode.CHARCOAL_DARK
                                }
                                scope.launch { container.userPreferences.setReaderTheme(nextTheme) }
                            }
                        )
                        if (!isComicBook) {
                            ReaderQuickAction(
                                icon = Icons.Default.AutoAwesome,
                                label = "Kể Chuyện",
                                tint = palette.secondaryAccent,
                                onClick = { onOpenStoryteller(bookId) }
                            )
                        }
                    }
                }
            }
        }

        // Snackbar Host floating nicely above bottom bar
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (barsVisible) 220.dp else 36.dp)
        )
    }

    // =========================================================================
    // TABLE OF CONTENTS & BOOKMARKS SHEET (Instant Search + Sort for 1,000+ chapters)
    // =========================================================================
    if (showTocSheet) {
        ModalBottomSheet(onDismissRequest = { showTocSheet = false }) {
            var tocQuery by remember { mutableStateOf("") }
            var tocNewestFirst by remember { mutableStateOf(false) }
            val filteredChapters = remember(chapterHeaders, tocQuery, tocNewestFirst) {
                QuickChapterFilter.filter(chapterHeaders, tocQuery, tocNewestFirst)
            }
            val tocListState = rememberLazyListState(
                initialFirstVisibleItemIndex = currentChapterIndex.coerceIn(0, (chapterHeaders.size - 1).coerceAtLeast(0))
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Mục lục (${chapterHeaders.size} chương)", style = MaterialTheme.typography.titleLarge)
                    if (chapterHeaders.size > 5) {
                        FilterChip(
                            selected = tocNewestFirst,
                            onClick = { tocNewestFirst = !tocNewestFirst },
                            leadingIcon = {
                                Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text(if (tocNewestFirst) "Mới → Cũ" else "Cũ → Mới") }
                        )
                    }
                }
                if (chapterHeaders.size > 10) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tocQuery,
                        onValueChange = { tocQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Tìm nhanh chương hoặc nhập số (vd: 500)...") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                }
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    state = tocListState,
                    modifier = Modifier.heightIn(max = 420.dp)
                ) {
                    items(filteredChapters, key = { (_, ch) -> ch.id }) { (idx, ch) ->
                        val isCurrent = idx == currentChapterIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    else androidx.compose.ui.graphics.Color.Transparent
                                )
                                .clickable {
                                    jumpToChapterExplicitly(idx, openAtLastPage = false)
                                    showTocSheet = false
                                    barsVisible = false
                                }
                                .padding(vertical = 12.dp, horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${idx + 1}. ",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = ch.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                    }
                    if (tocQuery.isBlank() && bookmarks.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(14.dp))
                            Text("Đã đánh dấu (${bookmarks.size})", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                        }
                        itemsIndexed(bookmarks, key = { _, bm -> bm.id }) { _, bm ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        jumpToChapterExplicitly(bm.chapterIndex, openAtLastPage = false)
                                        showTocSheet = false
                                        barsVisible = false
                                    }
                                    .padding(vertical = 10.dp, horizontal = 10.dp)
                            ) {
                                Text(bm.chapterTitle, style = MaterialTheme.typography.labelLarge)
                                Text(
                                    bm.excerpt,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    // =========================================================================
    // CLEAN DISPLAY & EYE-COMFORT SHEET (Tactile steppers + chips)
    // =========================================================================
    if (showDisplaySheet) {
        ModalBottomSheet(onDismissRequest = { showDisplaySheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Giao diện đọc & Bảo vệ mắt", style = MaterialTheme.typography.titleLarge)

                // 1. Paper Color Swatches
                EyeCareColorSwatchRow(
                    selected = settings.readerTheme,
                    onSelect = { mode ->
                        haptics.onUiTick()
                        scope.launch { container.userPreferences.setReaderTheme(mode) }
                    }
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                // 2. Reading Mode Selector (Works for Text, Comic & PDF!)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Chế độ đọc (2 kiểu)", style = MaterialTheme.typography.titleSmall)
                    ReadingModeCardsRow(
                        selectedMode = settings.readingScrollMode,
                        onSelect = { mode -> switchReadingMode(mode) }
                    )

                    if (isComicBook) {
                        if (settings.readingScrollMode == ReadingScrollMode.VERTICAL_FEED) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Ghép ảnh liền mạch Webtoon", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "Bỏ khe hở giữa các trang ảnh khi lướt dọc",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = settings.comicSeamlessStrip,
                                    onCheckedChange = { seamless ->
                                        scope.launch { container.userPreferences.setComicSeamlessStrip(seamless) }
                                    }
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Vuốt kiểu Manga (Phải → Trái)", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "Đảo chiều vuốt trang ngang theo chuẩn truyện tranh Nhật",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = settings.comicRtlSwipe,
                                    onCheckedChange = { rtl ->
                                        scope.launch { container.userPreferences.setComicRtlSwipe(rtl) }
                                    }
                                )
                            }
                        }
                    } else if (settings.readingScrollMode == ReadingScrollMode.TAP_RIGHT_PAGE) {
                        Text("Hiệu ứng khi bấm lật trang", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PageTurnStyle.entries.forEach { style ->
                                FilterChip(
                                    selected = settings.readerPageTurnStyle == style,
                                    onClick = {
                                        haptics.onPageSettle()
                                        scope.launch { container.userPreferences.setReaderPageTurnStyle(style) }
                                    },
                                    label = {
                                        Text(
                                            if (style == PageTurnStyle.REALISTIC_BOOK) "Lật góc giấy (Sách thật)"
                                            else "Trượt êm"
                                        )
                                    }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Rung xúc giác lật giấy (Haptic)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Cảm giác rung nhẹ đầu ngón tay khi nâng & thả trang giấy",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.readerHapticsEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch { container.userPreferences.setReaderHapticsEnabled(enabled) }
                                if (enabled) {
                                    haptics.enabled = true
                                    haptics.onPageSettle()
                                }
                            }
                        )
                    }
                }

                if (!useVisualPdfMode && !isComicBook) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                    // 3. Easy A- / A+ Font Size Stepper
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Cỡ chữ", style = MaterialTheme.typography.titleSmall)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    haptics.onUiTick()
                                    val next = (settings.readerFontSizeSp - 1.5f).coerceAtLeast(14f)
                                    scope.launch {
                                        container.userPreferences.setReaderTypography(
                                            next, settings.readerLineHeightMultiplier, settings.readerUseSerif, settings.readerHorizontalMarginDp
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                            ) {
                                Text("A-", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                            Text(
                                text = "${settings.readerFontSizeSp.roundToInt()} pt",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.width(48.dp),
                                textAlign = TextAlign.Center
                            )
                            OutlinedButton(
                                onClick = {
                                    haptics.onUiTick()
                                    val next = (settings.readerFontSizeSp + 1.5f).coerceAtMost(27f)
                                    scope.launch {
                                        container.userPreferences.setReaderTypography(
                                            next, settings.readerLineHeightMultiplier, settings.readerUseSerif, settings.readerHorizontalMarginDp
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                            ) {
                                Text("A+", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                        }
                    }

                    // 4. Font Style & Spacing Presets
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Kiểu chữ", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = settings.readerUseSerif,
                                onClick = {
                                    scope.launch {
                                        container.userPreferences.setReaderTypography(
                                            settings.readerFontSizeSp, settings.readerLineHeightMultiplier, true, settings.readerHorizontalMarginDp
                                        )
                                    }
                                },
                                label = { Text("Serif (Sách in)", fontFamily = FontFamily.Serif) }
                            )
                            FilterChip(
                                selected = !settings.readerUseSerif,
                                onClick = {
                                    scope.launch {
                                        container.userPreferences.setReaderTypography(
                                            settings.readerFontSizeSp, settings.readerLineHeightMultiplier, false, settings.readerHorizontalMarginDp
                                        )
                                    }
                                },
                                label = { Text("Sans (Gọn)") }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Độ thoáng dòng", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                Triple("Gọn", 1.5f, 18f),
                                Triple("Vừa", 1.75f, 24f),
                                Triple("Thoáng", 2.0f, 30f)
                            ).forEach { (label, lh, margin) ->
                                val selected = kotlin.math.abs(settings.readerLineHeightMultiplier - lh) < 0.12f
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        scope.launch {
                                            container.userPreferences.setReaderTypography(
                                                settings.readerFontSizeSp, lh, settings.readerUseSerif, margin
                                            )
                                        }
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                // 5. Blue-Light Filter & Night Dimmer
                Column {
                    Text(
                        "Lọc ánh sáng xanh ấm: ${(settings.blueLightWarmth * 100 / 0.42f).roundToInt()}%",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = settings.blueLightWarmth,
                        onValueChange = { w ->
                            scope.launch { container.userPreferences.setEyeComfortFilters(w, settings.screenDimmer) }
                        },
                        valueRange = 0f..0.42f
                    )
                }

                Column {
                    Text(
                        "Giảm độ chói ban đêm: ${(settings.screenDimmer * 100 / 0.48f).roundToInt()}%",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = settings.screenDimmer,
                        onValueChange = { d ->
                            scope.launch { container.userPreferences.setEyeComfortFilters(settings.blueLightWarmth, d) }
                        },
                        valueRange = 0f..0.48f
                    )
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // =========================================================================
    // COZY READING SOUNDSCAPE & PAPER SFX SHEET
    // =========================================================================
    if (showSoundSheet) {
        ModalBottomSheet(onDismissRequest = { showSoundSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Không gian âm thanh đọc sách", style = MaterialTheme.typography.titleLarge)

                // 1. Realistic Paper Page-Turn SFX toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Tiếng lật giấy thật", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Âm thanh sột soạt nhẹ đồng bộ đúng nhịp kéo góc trang & rung haptic",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.readerPageSoundEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch { container.userPreferences.setReaderPageSoundEnabled(enabled) }
                            soundEngine.pageSoundEnabled = enabled
                            if (enabled) {
                                haptics.onPageSettle()
                                soundEngine.playPageFlip()
                            }
                        }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                // 2. Ambient Reading Soundscapes (2x2 cozy card grid)
                Text("Âm thanh nền thư giãn (Offline)", style = MaterialTheme.typography.titleSmall)

                val ambientOptions = listOf(
                    AmbientSoundMode.OFF to Icons.AutoMirrored.Filled.VolumeOff,
                    AmbientSoundMode.RAIN to Icons.Default.WaterDrop,
                    AmbientSoundMode.FIREPLACE to Icons.Default.LocalFireDepartment,
                    AmbientSoundMode.QUIET_NIGHT to Icons.Default.NightsStay
                )

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ambientOptions.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { (mode, icon) ->
                                val selected = settings.readerAmbientSound == mode
                                Surface(
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable {
                                            haptics.onUiTick()
                                            scope.launch { container.userPreferences.setReaderAmbientSound(mode) }
                                        }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = mode.label,
                                            tint = if (selected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = mode.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                            else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = mode.subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Smooth real-time Ambient Volume slider
                if (settings.readerAmbientSound != AmbientSoundMode.OFF) {
                    Column {
                        Text(
                            "Âm lượng nền (${settings.readerAmbientSound.label}): ${(settings.readerAmbientVolume * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Slider(
                            value = settings.readerAmbientVolume,
                            onValueChange = { vol ->
                                soundEngine.updateAmbient(settings.readerAmbientSound, vol)
                                scope.launch { container.userPreferences.setReaderAmbientVolume(vol) }
                            },
                            valueRange = 0.08f..1.0f
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                // Quick Haptic toggle right alongside Sound for the full tactile combo
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Rung xúc giác lật giấy (Haptic)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Kết hợp cùng tiếng giấy để tạo cảm giác cầm sách thật",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.readerHapticsEnabled,
                        onCheckedChange = { enabled ->
                            scope.launch { container.userPreferences.setReaderHapticsEnabled(enabled) }
                            if (enabled) {
                                haptics.enabled = true
                                haptics.onPageSettle()
                            }
                        }
                    )
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ReaderQuickAction(
    icon: ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PaginatedBookCanvas(
    chapterId: Long,
    pages: List<List<ReaderBlock>>,
    pendingPageTarget: Int,
    pendingScrubPage: Int?,
    settings: AppSettings,
    palette: ReaderPalette,
    haptics: BookHaptics,
    soundEngine: BookSoundEngine,
    onInteractionStart: () -> Unit,
    onPageResolved: (Int) -> Unit,
    onBoundaryPrevChapter: () -> Unit,
    onBoundaryNextChapter: () -> Unit,
    onTapCenter: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val fontFamily = if (settings.readerUseSerif) FontFamily.Serif else FontFamily.SansSerif
    val initialIdx = remember(chapterId, pages.size, pendingPageTarget) {
        if (pendingPageTarget < 0) {
            (pages.size - 1).coerceAtLeast(0)
        } else {
            pendingPageTarget.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(bottom = 28.dp)
    ) {
        if (settings.readerPageTurnStyle == PageTurnStyle.REALISTIC_BOOK) {
            var activePage by remember(chapterId, pages.size) { mutableIntStateOf(initialIdx) }

            LaunchedEffect(chapterId) {
                val target = if (pendingPageTarget < 0) {
                    (pages.size - 1).coerceAtLeast(0)
                } else {
                    pendingPageTarget.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                }
                activePage = target
                onPageResolved(target)
            }

            LaunchedEffect(pendingScrubPage) {
                val target = pendingScrubPage ?: return@LaunchedEffect
                val clamped = target.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                activePage = clamped
                onPageResolved(clamped)
            }

            CornerPageCurlBook(
                pageCount = pages.size,
                currentPage = activePage,
                palette = palette,
                isDark = settings.readerTheme.isDark,
                haptics = haptics,
                soundEngine = soundEngine,
                gestureEnabled = true,
                onInteractionStart = onInteractionStart,
                onPageCommitted = { newPage ->
                    activePage = newPage
                    onPageResolved(newPage)
                },
                onBoundaryPrev = onBoundaryPrevChapter,
                onBoundaryNext = onBoundaryNextChapter,
                onTapCenter = onTapCenter
            ) { pageIndex ->
                val pageBlocks = pages.getOrNull(pageIndex).orEmpty()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = settings.readerHorizontalMarginDp.dp, vertical = 14.dp)
                ) {
                    pageBlocks.forEach { block ->
                        ReaderBlockView(
                            block = block,
                            fontFamily = fontFamily,
                            settings = settings,
                            palette = palette
                        )
                    }
                }
            }
        } else {
            val pagerState = rememberPagerState(
                initialPage = initialIdx,
                pageCount = { pages.size.coerceAtLeast(1) }
            )

            ObserveBookPagerHaptics(pagerState = pagerState, haptics = haptics)

            LaunchedEffect(chapterId) {
                val target = if (pendingPageTarget < 0) {
                    (pages.size - 1).coerceAtLeast(0)
                } else {
                    pendingPageTarget.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                }
                if (pagerState.currentPage != target) {
                    pagerState.scrollToPage(target)
                }
                onPageResolved(pagerState.currentPage)
            }

            LaunchedEffect(pagerState.currentPage) {
                onPageResolved(pagerState.currentPage)
            }

            LaunchedEffect(pendingScrubPage) {
                val target = pendingScrubPage ?: return@LaunchedEffect
                pagerState.scrollToPage(target.coerceIn(0, (pages.size - 1).coerceAtLeast(0)))
            }

            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize()
            ) { pageIndex ->
                val pageBlocks = pages.getOrNull(pageIndex).orEmpty()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(palette.background)
                        .pointerInput(chapterId, pageIndex, pages.size) {
                            detectTapGestures { offset ->
                                val width = size.width.toFloat().coerceAtLeast(1f)
                                when {
                                    offset.x < width * 0.32f -> {
                                        onInteractionStart()
                                        if (pagerState.currentPage > 0) {
                                            haptics.onPageLift()
                                            soundEngine.playPageFlip()
                                            scope.launch {
                                                pagerState.flipToPageRealistic(
                                                    targetPage = pagerState.currentPage - 1,
                                                    style = PageTurnStyle.SMOOTH_SLIDE
                                                )
                                            }
                                        } else {
                                            onBoundaryPrevChapter()
                                        }
                                    }

                                    offset.x > width * 0.62f -> {
                                        onInteractionStart()
                                        if (pagerState.currentPage < pages.lastIndex) {
                                            haptics.onPageLift()
                                            soundEngine.playPageFlip()
                                            scope.launch {
                                                pagerState.flipToPageRealistic(
                                                    targetPage = pagerState.currentPage + 1,
                                                    style = PageTurnStyle.SMOOTH_SLIDE
                                                )
                                            }
                                        } else {
                                            onBoundaryNextChapter()
                                        }
                                    }

                                    else -> onTapCenter()
                                }
                            }
                        }
                        .padding(horizontal = settings.readerHorizontalMarginDp.dp, vertical = 14.dp)
                ) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        pageBlocks.forEach { block ->
                            ReaderBlockView(
                                block = block,
                                fontFamily = fontFamily,
                                settings = settings,
                                palette = palette
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Mode 2 for Text/EPUB books: Continuous bottom-to-top vertical feed scrolling like Facebook Newsfeed.
 * Automatically streams consecutive chapters seamlessly as the reader swipes upward, with zero dead-end stops.
 */
@Composable
private fun VerticalFeedTextCanvas(
    bookId: Long,
    bookTitle: String,
    chapterHeaders: List<ChapterHeader>,
    startChapterIndex: Int,
    initialBlockIndex: Int,
    jumpSessionKey: Int,
    chapterLoader: suspend (Int) -> ChapterEntity?,
    settings: AppSettings,
    palette: ReaderPalette,
    onInteractionStart: () -> Unit,
    onTapToggleMenu: () -> Unit,
    onProgressChanged: (chapterIndex: Int, blockIndexInChapter: Int, chapterFraction: Float) -> Unit,
    onJumpToPrevChapter: (prevChapterIndex: Int) -> Unit
) {
    val fontFamily = if (settings.readerUseSerif) FontFamily.Serif else FontFamily.SansSerif
    val listState = rememberLazyListState()

    var loadedStartChapter by remember(bookId, jumpSessionKey) { mutableIntStateOf(startChapterIndex) }
    var loadedEndChapter by remember(bookId, jumpSessionKey) { mutableIntStateOf(startChapterIndex) }
    var feedItems by remember(bookId, jumpSessionKey) { mutableStateOf<List<FeedBlockItem>>(emptyList()) }
    var isInitialLoading by remember(bookId, jumpSessionKey) { mutableStateOf(true) }
    var isLoadingNextChapter by remember(bookId, jumpSessionKey) { mutableStateOf(false) }

    suspend fun loadChapterFeedItems(chIdx: Int): List<FeedBlockItem> {
        val ch = withContext(Dispatchers.IO) { chapterLoader(chIdx) } ?: return emptyList()
        val parsed = withContext(Dispatchers.Default) { parseChapterBlocks(ch) }
        if (parsed.isEmpty()) return emptyList()
        return parsed.mapIndexed { idx, block ->
            FeedBlockItem(
                chapterIndex = chIdx,
                chapterTitle = ch.title,
                blockIndexInChapter = idx,
                totalBlocksInChapter = parsed.size,
                block = block,
                isChapterStart = idx == 0
            )
        }
    }

    // Load starting chapter + immediately prefetch the next chapter so upward swiping feels endless
    LaunchedEffect(bookId, jumpSessionKey, chapterHeaders.size) {
        if (chapterHeaders.isEmpty()) return@LaunchedEffect
        isInitialLoading = true
        val startIdx = startChapterIndex.coerceIn(0, chapterHeaders.lastIndex)
        val initialItems = loadChapterFeedItems(startIdx)
        loadedStartChapter = startIdx
        loadedEndChapter = startIdx
        feedItems = initialItems
        isInitialLoading = false

        val headerOffset = if (startIdx > 0) 1 else 0
        val targetBlock = initialBlockIndex.coerceIn(0, (initialItems.size - 1).coerceAtLeast(0))
        listState.scrollToItem(headerOffset + targetBlock)

        // Prefetch the very next chapter quietly in the background
        if (startIdx + 1 <= chapterHeaders.lastIndex) {
            val nextItems = loadChapterFeedItems(startIdx + 1)
            if (nextItems.isNotEmpty()) {
                feedItems = initialItems + nextItems
                loadedEndChapter = startIdx + 1
            }
        }
    }

    // Auto-hide floating bars as soon as the user starts swiping the feed
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            onInteractionStart()
        }
    }

    // Infinite-feed auto-loader: seamlessly append upcoming chapters as reader approaches bottom
    LaunchedEffect(listState, loadedEndChapter, chapterHeaders.size, jumpSessionKey) {
        if (chapterHeaders.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { lastVisibleIdx ->
                if (
                    feedItems.isNotEmpty() &&
                    !isLoadingNextChapter &&
                    loadedEndChapter < chapterHeaders.lastIndex &&
                    lastVisibleIdx >= feedItems.size - 10
                ) {
                    isLoadingNextChapter = true
                    val nextIdx = loadedEndChapter + 1
                    val nextItems = loadChapterFeedItems(nextIdx)
                    if (nextItems.isNotEmpty()) {
                        feedItems = feedItems + nextItems
                    }
                    loadedEndChapter = nextIdx
                    isLoadingNextChapter = false
                }
            }
    }

    // Report live reading position (chapter + intra-chapter scroll fraction)
    LaunchedEffect(listState, feedItems, loadedStartChapter) {
        if (feedItems.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { firstVisible ->
                val headerOffset = if (loadedStartChapter > 0) 1 else 0
                val itemIdx = (firstVisible - headerOffset).coerceIn(0, feedItems.lastIndex)
                val item = feedItems.getOrNull(itemIdx) ?: return@collect
                val fraction = ((item.blockIndexInChapter + 1).toFloat() / item.totalBlocksInChapter.coerceAtLeast(1).toFloat())
                    .coerceIn(0.02f, 1f)
                onProgressChanged(item.chapterIndex, item.blockIndexInChapter, fraction)
            }
    }

    if (isInitialLoading && feedItems.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), color = palette.accent)
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .pointerInput(bookId, jumpSessionKey) {
                detectTapGestures { onTapToggleMenu() }
            },
        contentPadding = PaddingValues(
            start = settings.readerHorizontalMarginDp.dp,
            end = settings.readerHorizontalMarginDp.dp,
            top = 18.dp,
            bottom = 52.dp
        )
    ) {
        if (loadedStartChapter > 0) {
            item(key = "feed_prev_chapter_$loadedStartChapter") {
                val prevTitle = chapterHeaders.getOrNull(loadedStartChapter - 1)?.title
                    ?: "Chương $loadedStartChapter"
                Surface(
                    color = palette.barSurface.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onJumpToPrevChapter(loadedStartChapter - 1) }
                ) {
                    Text(
                        text = "↑ Đọc chương trước: $prevTitle",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }

        itemsIndexed(
            items = feedItems,
            key = { _, item -> "ch_${item.chapterIndex}_blk_${item.blockIndexInChapter}" },
            contentType = { _, item -> item.block::class.simpleName }
        ) { _, item ->
            if (item.isChapterStart && item.chapterIndex > loadedStartChapter) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp, bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = palette.outline.copy(alpha = 0.35f))
                    Text(
                        text = "CHƯƠNG ${item.chapterIndex + 1} / ${chapterHeaders.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp
                    )
                }
            }

            ReaderBlockView(
                block = item.block,
                fontFamily = fontFamily,
                settings = settings,
                palette = palette
            )
        }

        if (isLoadingNextChapter) {
            item(key = "feed_loading_more") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = palette.accent
                    )
                }
            }
        } else if (loadedEndChapter >= chapterHeaders.lastIndex && feedItems.isNotEmpty()) {
            item(key = "feed_end_of_book") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 28.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = palette.outline.copy(alpha = 0.3f))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "✦ Hết sách ✦",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.accent,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (bookTitle.isNotBlank()) {
                        Text(
                            text = bookTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.secondaryText,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingModeSegmentedBar(
    selectedMode: ReadingScrollMode,
    palette: ReaderPalette,
    onSelect: (ReadingScrollMode) -> Unit
) {
    Surface(
        color = palette.background.copy(alpha = 0.65f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ReadingScrollMode.entries.forEach { mode ->
                val selected = mode == selectedMode
                val icon = when (mode) {
                    ReadingScrollMode.TAP_RIGHT_PAGE -> Icons.Default.TouchApp
                    ReadingScrollMode.VERTICAL_FEED -> Icons.Default.SwipeVertical
                }
                Surface(
                    color = if (selected) palette.accentContainer else androidx.compose.ui.graphics.Color.Transparent,
                    shape = RoundedCornerShape(10.dp),
                    border = if (selected) BorderStroke(1.dp, palette.accent.copy(alpha = 0.7f)) else null,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelect(mode) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = mode.label,
                            tint = if (selected) palette.onAccentContainer else palette.secondaryText,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) palette.onAccentContainer else palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ReadingModeCardsRow(
    selectedMode: ReadingScrollMode,
    onSelect: (ReadingScrollMode) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ReadingScrollMode.entries.forEach { mode ->
            val selected = mode == selectedMode
            val icon = when (mode) {
                ReadingScrollMode.TAP_RIGHT_PAGE -> Icons.Default.TouchApp
                ReadingScrollMode.VERTICAL_FEED -> Icons.Default.SwipeVertical
            }
            Surface(
                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onSelect(mode) }
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = mode.label,
                        tint = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = mode.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderBlockView(
    block: ReaderBlock,
    fontFamily: FontFamily,
    settings: AppSettings,
    palette: ReaderPalette
) {
    when (block) {
        is ReaderBlock.Heading -> {
            Text(
                text = block.text,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
                fontSize = (settings.readerFontSizeSp + 3.5f).sp,
                lineHeight = (settings.readerFontSizeSp + 12f).sp,
                color = palette.text
            )
            Spacer(Modifier.height(18.dp))
        }

        is ReaderBlock.Paragraph -> {
            Text(
                text = block.text,
                fontFamily = fontFamily,
                fontSize = settings.readerFontSizeSp.sp,
                lineHeight = (settings.readerFontSizeSp * settings.readerLineHeightMultiplier).sp,
                letterSpacing = 0.25.sp,
                color = palette.text
            )
            Spacer(Modifier.height(14.dp))
        }

        is ReaderBlock.InlineImage -> {
            val file = remember(block.filePath) { File(block.filePath) }
            if (file.exists()) {
                AsyncImage(
                    model = file,
                    contentDescription = "Hình minh họa sách",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(Modifier.height(14.dp))
            }
        }
    }
}

@Composable
fun EyeCareColorSwatchRow(
    selected: ReaderThemeMode,
    onSelect: (ReaderThemeMode) -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(ReaderThemeMode.entries, key = { it.name }) { mode ->
            val pal = readerPaletteFor(mode)
            val isSelected = mode == selected
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .width(72.dp)
                    .clickable { onSelect(mode) }
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(pal.background)
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else pal.outline,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = pal.text, modifier = Modifier.size(20.dp))
                    } else {
                        Text("Aa", color = pal.text, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
