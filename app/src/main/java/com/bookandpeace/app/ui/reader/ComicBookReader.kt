package com.bookandpeace.app.ui.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bookandpeace.app.data.local.AppSettings
import com.bookandpeace.app.data.local.ChapterEntity
import com.bookandpeace.app.data.local.ChapterHeader
import com.bookandpeace.app.data.local.PageTurnStyle
import com.bookandpeace.app.data.local.ReadingScrollMode
import com.bookandpeace.app.data.parser.ComicBookParser
import com.bookandpeace.app.data.parser.ComicPageRef
import com.bookandpeace.app.ui.theme.ReaderPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlin.math.abs

/**
 * Low-RAM, high-FPS comic/picture-book image decoder:
 * - Hard 28 MB byte-bounded bitmap LruCache (prevents OOM/GC stutter on long series).
 * - Two-pass BitmapFactory decoding with screen-matched inSampleSize + RGB_565 (50% less RAM).
 * - Keeps up to 4 open ZipFile handles cached for instant zero-unpack CBZ reading.
 */
internal class ComicImageEngine(private val context: Context) {
    private val cache = object : LruCache<String, Bitmap>(28 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val aspectRatioCache = ConcurrentHashMap<String, Float>()
    private val zipPoolMutex = Mutex()
    private val openZips = LinkedHashMap<String, ZipFile>(4, 0.75f, true)

    fun getCachedBitmap(ref: ComicPageRef): Bitmap? = cache.get(ref.cacheKey)

    fun getAspectRatio(ref: ComicPageRef): Float = aspectRatioCache[ref.cacheKey] ?: 0.70f

    suspend fun loadPage(ref: ComicPageRef, targetWidthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        cache.get(ref.cacheKey)?.let { return@withContext it }

        val safeWidth = targetWidthPx.coerceIn(640, 1440)
        val decoded = runCatching {
            when (ref) {
                is ComicPageRef.ZipEntryRef -> decodeFromZip(ref, safeWidth)
                is ComicPageRef.UriOrFileRef -> decodeFromUriOrFile(ref, safeWidth)
            }
        }.getOrNull()

        if (decoded != null) {
            cache.put(ref.cacheKey, decoded)
            if (decoded.height > 0) {
                aspectRatioCache[ref.cacheKey] = (decoded.width.toFloat() / decoded.height.toFloat()).coerceIn(0.22f, 3.0f)
            }
        }
        decoded
    }

    private suspend fun decodeFromZip(ref: ComicPageRef.ZipEntryRef, targetWidthPx: Int): Bitmap? {
        return zipPoolMutex.withLock {
            val zip = getOrOpenZipLocked(ref.zipPath) ?: return@withLock null
            val entry = zip.getEntry(ref.entryName) ?: return@withLock null

            // Pass 1: Bounds only
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, boundsOpts) }
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return@withLock null
            aspectRatioCache[ref.cacheKey] =
                (boundsOpts.outWidth.toFloat() / boundsOpts.outHeight.toFloat()).coerceIn(0.22f, 3.0f)

            // Pass 2: Downsampled RGB_565 decode
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(boundsOpts.outWidth, targetWidthPx)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        }
    }

    private fun decodeFromUriOrFile(ref: ComicPageRef.UriOrFileRef, targetWidthPx: Int): Bitmap? {
        fun openStream(): InputStream? {
            return if (ref.uriOrPath.startsWith("content://") || ref.uriOrPath.startsWith("file://")) {
                context.contentResolver.openInputStream(Uri.parse(ref.uriOrPath))
            } else {
                val f = File(ref.uriOrPath)
                if (f.exists()) f.inputStream() else null
            }
        }

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openStream()?.use { BitmapFactory.decodeStream(it, null, boundsOpts) } ?: return null
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null
        aspectRatioCache[ref.cacheKey] =
            (boundsOpts.outWidth.toFloat() / boundsOpts.outHeight.toFloat()).coerceIn(0.22f, 3.0f)

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(boundsOpts.outWidth, targetWidthPx)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return openStream()?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }

    private fun getOrOpenZipLocked(zipPath: String): ZipFile? {
        openZips[zipPath]?.let { return it }
        val file = File(zipPath)
        if (!file.exists()) return null
        if (openZips.size >= 4) {
            val eldestKey = openZips.entries.firstOrNull()?.key
            if (eldestKey != null) {
                runCatching { openZips.remove(eldestKey)?.close() }
            }
        }
        return runCatching { ZipFile(file) }.getOrNull()?.also { openZips[zipPath] = it }
    }

    private fun computeInSampleSize(rawWidth: Int, reqWidth: Int): Int {
        var sample = 1
        while (rawWidth / (sample * 2) >= reqWidth) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    fun close() {
        runCatching { cache.evictAll() }
        runCatching { aspectRatioCache.clear() }
        openZips.values.forEach { runCatching { it.close() } }
        openZips.clear()
    }
}

@Composable
internal fun rememberComicImageEngine(bookId: Long): ComicImageEngine {
    val context = LocalContext.current.applicationContext
    val engine = remember(bookId) { ComicImageEngine(context) }
    DisposableEffect(engine) {
        onDispose { engine.close() }
    }
    return engine
}

private data class ComicFeedPageItem(
    val chapterIndex: Int,
    val chapterTitle: String,
    val pageIndexInChapter: Int,
    val totalPagesInChapter: Int,
    val ref: ComicPageRef,
    val isChapterStart: Boolean
)

/**
 * Unified full-screen Comic / Picture Book Reader supporting both user reading modes:
 * 1. [ReadingScrollMode.TAP_RIGHT_PAGE]: Tap right to turn page, optional Manga RTL swipe, 2-finger pinch zoom & pan.
 * 2. [ReadingScrollMode.VERTICAL_FEED]: Continuous bottom-to-top Webtoon/Newsfeed strip with seamless auto-next-chapter.
 */
@Composable
internal fun ComicBookReaderCanvas(
    bookId: Long,
    bookTitle: String,
    chapterHeaders: List<ChapterHeader>,
    currentChapterIndex: Int,
    initialPageIndex: Int,
    jumpSessionKey: Int,
    pendingScrubPage: Int?,
    zoomScale: Float,
    onZoomScaleChange: (Float) -> Unit,
    chapterLoader: suspend (Int) -> ChapterEntity?,
    settings: AppSettings,
    palette: ReaderPalette,
    haptics: BookHaptics,
    soundEngine: BookSoundEngine,
    onInteractionStart: () -> Unit,
    onTapToggleMenu: () -> Unit,
    onProgressChanged: (chapterIndex: Int, pageIndex: Int, totalPagesInChapter: Int) -> Unit,
    onScrubConsumed: () -> Unit,
    onBoundaryPrevChapter: () -> Unit,
    onBoundaryNextChapter: () -> Unit,
    onJumpToChapterExplicitly: (Int) -> Unit
) {
    val engine = rememberComicImageEngine(bookId)
    val density = LocalDensity.current
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val targetDecodeWidthPx = remember(screenWidthPx, zoomScale) {
        val factor = if (zoomScale > 1.25f) 1.45f else 1.05f
        (screenWidthPx * factor).toInt().coerceIn(720, 1440)
    }

    // Gentle night-reading brightness softening (preserves artwork colors instead of ugly inversion)
    val nightArtFilter = remember(settings.readerTheme.isDark) {
        if (settings.readerTheme.isDark) {
            ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        0.84f, 0f, 0f, 0f, 0f,
                        0f, 0.84f, 0f, 0f, 0f,
                        0f, 0f, 0.80f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        } else null
    }

    if (settings.readingScrollMode == ReadingScrollMode.VERTICAL_FEED) {
        ComicVerticalWebtoonCanvas(
            bookId = bookId,
            bookTitle = bookTitle,
            engine = engine,
            chapterHeaders = chapterHeaders,
            startChapterIndex = currentChapterIndex,
            initialPageIndex = initialPageIndex,
            jumpSessionKey = jumpSessionKey,
            pendingScrubPage = pendingScrubPage,
            targetDecodeWidthPx = targetDecodeWidthPx,
            zoomScale = zoomScale,
            seamlessStrip = settings.comicSeamlessStrip,
            colorFilter = nightArtFilter,
            palette = palette,
            chapterLoader = chapterLoader,
            onInteractionStart = onInteractionStart,
            onTapToggleMenu = onTapToggleMenu,
            onProgressChanged = onProgressChanged,
            onScrubConsumed = onScrubConsumed,
            onJumpToPrevChapter = onJumpToChapterExplicitly
        )
    } else {
        ComicTapPagerCanvas(
            bookId = bookId,
            engine = engine,
            chapterIndex = currentChapterIndex,
            initialPageIndex = initialPageIndex,
            jumpSessionKey = jumpSessionKey,
            pendingScrubPage = pendingScrubPage,
            targetDecodeWidthPx = targetDecodeWidthPx,
            zoomScale = zoomScale,
            onZoomScaleChange = onZoomScaleChange,
            rtlSwipe = settings.comicRtlSwipe,
            colorFilter = nightArtFilter,
            palette = palette,
            haptics = haptics,
            soundEngine = soundEngine,
            chapterLoader = chapterLoader,
            onInteractionStart = onInteractionStart,
            onTapToggleMenu = onTapToggleMenu,
            onProgressChanged = onProgressChanged,
            onScrubConsumed = onScrubConsumed,
            onBoundaryPrevChapter = onBoundaryPrevChapter,
            onBoundaryNextChapter = onBoundaryNextChapter
        )
    }
}

@Composable
private fun ComicTapPagerCanvas(
    bookId: Long,
    engine: ComicImageEngine,
    chapterIndex: Int,
    initialPageIndex: Int,
    jumpSessionKey: Int,
    pendingScrubPage: Int?,
    targetDecodeWidthPx: Int,
    zoomScale: Float,
    onZoomScaleChange: (Float) -> Unit,
    rtlSwipe: Boolean,
    colorFilter: ColorFilter?,
    palette: ReaderPalette,
    haptics: BookHaptics,
    soundEngine: BookSoundEngine,
    chapterLoader: suspend (Int) -> ChapterEntity?,
    onInteractionStart: () -> Unit,
    onTapToggleMenu: () -> Unit,
    onProgressChanged: (chapterIndex: Int, pageIndex: Int, totalPagesInChapter: Int) -> Unit,
    onScrubConsumed: () -> Unit,
    onBoundaryPrevChapter: () -> Unit,
    onBoundaryNextChapter: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var pages by remember(bookId, chapterIndex) { mutableStateOf<List<ComicPageRef>>(emptyList()) }
    var isLoading by remember(bookId, chapterIndex) { mutableStateOf(true) }

    LaunchedEffect(bookId, chapterIndex, jumpSessionKey) {
        isLoading = true
        val ch = withContext(Dispatchers.IO) { chapterLoader(chapterIndex) }
        pages = if (ch != null) {
            withContext(Dispatchers.Default) { ComicBookParser.parseChapterPages(ch.content) }
        } else emptyList()
        isLoading = false
    }

    if (isLoading && pages.isEmpty()) {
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

    if (pages.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.background)
                .pointerInput(Unit) { detectTapGestures { onTapToggleMenu() } },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Chương này chưa có trang ảnh hợp lệ.",
                color = palette.secondaryText,
                modifier = Modifier.padding(24.dp)
            )
        }
        return
    }

    val safeInitial = remember(chapterIndex, pages.size, initialPageIndex) {
        if (initialPageIndex < 0) (pages.size - 1).coerceAtLeast(0)
        else initialPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    }
    val pagerState = rememberPagerState(
        initialPage = safeInitial,
        pageCount = { pages.size.coerceAtLeast(1) }
    )

    LaunchedEffect(chapterIndex, pages.size, jumpSessionKey) {
        val target = if (initialPageIndex < 0) {
            (pages.size - 1).coerceAtLeast(0)
        } else {
            initialPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        }
        if (pagerState.currentPage != target) {
            pagerState.scrollToPage(target)
        }
        onProgressChanged(chapterIndex, pagerState.currentPage, pages.size)
    }

    LaunchedEffect(pendingScrubPage) {
        val target = pendingScrubPage ?: return@LaunchedEffect
        val clamped = target.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        pagerState.scrollToPage(clamped)
        onScrubConsumed()
    }

    // Sliding-window prefetcher + live progress reporting
    LaunchedEffect(pagerState.currentPage, pages, targetDecodeWidthPx) {
        val cur = pagerState.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        onProgressChanged(chapterIndex, cur, pages.size)
        listOf(cur, cur + 1, cur + 2, cur - 1).forEach { idx ->
            pages.getOrNull(idx)?.let { ref ->
                launch { engine.loadPage(ref, targetDecodeWidthPx) }
            }
        }
    }

    val isZoomed = zoomScale > 1.05f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(bottom = 26.dp)
            // Zero-delay 2-finger pinch-to-zoom (never intercepts 1-finger tap or swipe!)
            .pointerInput(zoomScale) {
                awaitEachGesture {
                    var currentZoom = zoomScale
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount == 0) break
                        if (pressedCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            if (abs(zoomChange - 1f) > 0.01f) {
                                currentZoom = (currentZoom * zoomChange).coerceIn(1f, 3.0f)
                                onZoomScaleChange(currentZoom)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            }
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            reverseLayout = rtlSwipe,
            userScrollEnabled = !isZoomed,
            modifier = Modifier.fillMaxSize()
        ) { pageIdx ->
            val ref = pages[pageIdx]
            var panX by remember(pageIdx, zoomScale) { mutableFloatStateOf(0f) }
            var panY by remember(pageIdx, zoomScale) { mutableFloatStateOf(0f) }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.background)
                    .pointerInput(chapterIndex, pageIdx, pages.size) {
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

                                else -> onTapToggleMenu()
                            }
                        }
                    }
                    .then(
                        if (isZoomed) {
                            Modifier.pointerInput(pageIdx, zoomScale) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val maxX = size.width * (zoomScale - 1f) * 0.55f
                                    val maxY = size.height * (zoomScale - 1f) * 0.55f
                                    panX = (panX + dragAmount.x).coerceIn(-maxX, maxX)
                                    panY = (panY + dragAmount.y).coerceIn(-maxY, maxY)
                                }
                            }
                        } else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                ComicSinglePageImage(
                    engine = engine,
                    ref = ref,
                    pageNumber = pageIdx + 1,
                    targetDecodeWidthPx = targetDecodeWidthPx,
                    palette = palette,
                    colorFilter = colorFilter,
                    contentScale = ContentScale.Fit,
                    zoomScale = zoomScale,
                    panX = panX,
                    panY = panY,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

/**
 * Mode 2 for Comic / Picture Books: Continuous vertical Webtoon/Newsfeed strip
 * with 0dp seamless stitching and automatic infinite streaming across chapters.
 */
@Composable
private fun ComicVerticalWebtoonCanvas(
    bookId: Long,
    bookTitle: String,
    engine: ComicImageEngine,
    chapterHeaders: List<ChapterHeader>,
    startChapterIndex: Int,
    initialPageIndex: Int,
    jumpSessionKey: Int,
    pendingScrubPage: Int?,
    targetDecodeWidthPx: Int,
    zoomScale: Float,
    seamlessStrip: Boolean,
    colorFilter: ColorFilter?,
    palette: ReaderPalette,
    chapterLoader: suspend (Int) -> ChapterEntity?,
    onInteractionStart: () -> Unit,
    onTapToggleMenu: () -> Unit,
    onProgressChanged: (chapterIndex: Int, pageIndex: Int, totalPagesInChapter: Int) -> Unit,
    onScrubConsumed: () -> Unit,
    onJumpToPrevChapter: (Int) -> Unit
) {
    val listState = rememberLazyListState()
    var loadedStartChapter by remember(bookId, jumpSessionKey) { mutableIntStateOf(startChapterIndex) }
    var loadedEndChapter by remember(bookId, jumpSessionKey) { mutableIntStateOf(startChapterIndex) }
    var feedPages by remember(bookId, jumpSessionKey) { mutableStateOf<List<ComicFeedPageItem>>(emptyList()) }
    var isInitialLoading by remember(bookId, jumpSessionKey) { mutableStateOf(true) }
    var isLoadingMore by remember(bookId, jumpSessionKey) { mutableStateOf(false) }

    val isZoomed = zoomScale > 1.05f
    var horizontalPanX by remember(zoomScale) { mutableFloatStateOf(0f) }

    suspend fun loadChapterPages(chIdx: Int): List<ComicFeedPageItem> {
        val ch = withContext(Dispatchers.IO) { chapterLoader(chIdx) } ?: return emptyList()
        val refs = withContext(Dispatchers.Default) { ComicBookParser.parseChapterPages(ch.content) }
        if (refs.isEmpty()) return emptyList()
        return refs.mapIndexed { idx, ref ->
            ComicFeedPageItem(
                chapterIndex = chIdx,
                chapterTitle = ch.title,
                pageIndexInChapter = idx,
                totalPagesInChapter = refs.size,
                ref = ref,
                isChapterStart = idx == 0
            )
        }
    }

    LaunchedEffect(bookId, jumpSessionKey, chapterHeaders.size) {
        if (chapterHeaders.isEmpty()) return@LaunchedEffect
        isInitialLoading = true
        val startIdx = startChapterIndex.coerceIn(0, chapterHeaders.lastIndex)
        val firstPages = loadChapterPages(startIdx)
        loadedStartChapter = startIdx
        loadedEndChapter = startIdx
        feedPages = firstPages
        isInitialLoading = false

        val headerOffset = if (startIdx > 0) 1 else 0
        val targetPage = initialPageIndex.coerceIn(0, (firstPages.size - 1).coerceAtLeast(0))
        listState.scrollToItem(headerOffset + targetPage)

        // Quietly append the next chapter so vertical scrolling flows non-stop across chapter boundaries
        if (startIdx + 1 <= chapterHeaders.lastIndex) {
            val nextPages = loadChapterPages(startIdx + 1)
            if (nextPages.isNotEmpty()) {
                feedPages = firstPages + nextPages
                loadedEndChapter = startIdx + 1
            }
        }
    }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) onInteractionStart()
    }

    // Support scrubbing directly within the active chapter from the bottom slider
    LaunchedEffect(pendingScrubPage) {
        val targetPageInChapter = pendingScrubPage ?: return@LaunchedEffect
        val activeCh = feedPages.getOrNull(
            (listState.firstVisibleItemIndex - if (loadedStartChapter > 0) 1 else 0)
                .coerceIn(0, (feedPages.size - 1).coerceAtLeast(0))
        )?.chapterIndex ?: startChapterIndex
        val matchIdx = feedPages.indexOfFirst {
            it.chapterIndex == activeCh && it.pageIndexInChapter == targetPageInChapter
        }
        if (matchIdx >= 0) {
            val headerOffset = if (loadedStartChapter > 0) 1 else 0
            listState.scrollToItem(headerOffset + matchIdx)
        }
        onScrubConsumed()
    }

    // Seamless infinite chapter auto-loader
    LaunchedEffect(listState, loadedEndChapter, chapterHeaders.size, jumpSessionKey) {
        if (chapterHeaders.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { lastVisible ->
                if (
                    feedPages.isNotEmpty() &&
                    !isLoadingMore &&
                    loadedEndChapter < chapterHeaders.lastIndex &&
                    lastVisible >= feedPages.size - 5
                ) {
                    isLoadingMore = true
                    val nextIdx = loadedEndChapter + 1
                    val nextPages = loadChapterPages(nextIdx)
                    if (nextPages.isNotEmpty()) {
                        feedPages = feedPages + nextPages
                    }
                    loadedEndChapter = nextIdx
                    isLoadingMore = false
                }
            }
    }

    // Sliding-window bitmap prefetcher + centered-page progress tracker
    LaunchedEffect(listState, feedPages, loadedStartChapter, targetDecodeWidthPx) {
        if (feedPages.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo
            val rawIdx = if (visible.isEmpty()) {
                listState.firstVisibleItemIndex
            } else {
                val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                visible.minByOrNull { abs((it.offset + it.size / 2) - center) }?.index
                    ?: listState.firstVisibleItemIndex
            }
            val headerOffset = if (loadedStartChapter > 0) 1 else 0
            (rawIdx - headerOffset).coerceIn(0, feedPages.lastIndex)
        }
            .distinctUntilChanged()
            .collect { activeItemIdx ->
                val item = feedPages.getOrNull(activeItemIdx) ?: return@collect
                onProgressChanged(item.chapterIndex, item.pageIndexInChapter, item.totalPagesInChapter)
                for (offset in -1..4) {
                    feedPages.getOrNull(activeItemIdx + offset)?.let { p ->
                        launch { engine.loadPage(p.ref, targetDecodeWidthPx) }
                    }
                }
            }
    }

    if (isInitialLoading && feedPages.isEmpty()) {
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
        verticalArrangement = Arrangement.spacedBy(if (seamlessStrip) 0.dp else 8.dp),
        contentPadding = PaddingValues(top = 0.dp, bottom = 44.dp),
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .pointerInput(bookId, jumpSessionKey) {
                detectTapGestures { onTapToggleMenu() }
            }
            .then(
                if (isZoomed) {
                    Modifier.pointerInput(zoomScale) {
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            val maxX = size.width * (zoomScale - 1f) * 0.55f
                            horizontalPanX = (horizontalPanX + dragAmount).coerceIn(-maxX, maxX)
                        }
                    }
                } else Modifier
            )
    ) {
        if (loadedStartChapter > 0) {
            item(key = "comic_prev_ch_$loadedStartChapter") {
                val prevTitle = chapterHeaders.getOrNull(loadedStartChapter - 1)?.title
                    ?: "Chương $loadedStartChapter"
                Surface(
                    color = palette.barSurface.copy(alpha = 0.9f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, palette.outline.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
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
            items = feedPages,
            key = { _, item -> "comic_${item.chapterIndex}_${item.pageIndexInChapter}" }
        ) { _, item ->
            Column(modifier = Modifier.fillMaxWidth()) {
                if (item.isChapterStart && item.chapterIndex > loadedStartChapter) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.barSurface.copy(alpha = 0.85f))
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "CHƯƠNG ${item.chapterIndex + 1} / ${chapterHeaders.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.2.sp
                        )
                        Text(
                            text = item.chapterTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                ComicFeedPageStripImage(
                    engine = engine,
                    ref = item.ref,
                    pageNumber = item.pageIndexInChapter + 1,
                    targetDecodeWidthPx = targetDecodeWidthPx,
                    palette = palette,
                    colorFilter = colorFilter,
                    zoomScale = zoomScale,
                    panX = horizontalPanX
                )
            }
        }

        if (isLoadingMore) {
            item(key = "comic_loading_more") {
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
        } else if (loadedEndChapter >= chapterHeaders.lastIndex && feedPages.isNotEmpty()) {
            item(key = "comic_end_of_series") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp, horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = palette.outline.copy(alpha = 0.3f))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "✦ Hết bộ sách ảnh ✦",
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
private fun ComicFeedPageStripImage(
    engine: ComicImageEngine,
    ref: ComicPageRef,
    pageNumber: Int,
    targetDecodeWidthPx: Int,
    palette: ReaderPalette,
    colorFilter: ColorFilter?,
    zoomScale: Float,
    panX: Float
) {
    var bitmap by remember(ref.cacheKey) { mutableStateOf(engine.getCachedBitmap(ref)) }
    var aspectRatio by remember(ref.cacheKey) { mutableFloatStateOf(engine.getAspectRatio(ref)) }

    LaunchedEffect(ref.cacheKey, targetDecodeWidthPx) {
        if (bitmap == null || zoomScale > 1.25f) {
            val loaded = engine.loadPage(ref, targetDecodeWidthPx)
            if (loaded != null) {
                bitmap = loaded
                aspectRatio = engine.getAspectRatio(ref)
            }
        } else {
            aspectRatio = engine.getAspectRatio(ref)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .background(palette.background),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Trang $pageNumber",
                contentScale = ContentScale.FillWidth,
                colorFilter = colorFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = zoomScale,
                        scaleY = zoomScale,
                        translationX = panX
                    )
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                color = palette.accent
            )
        }
    }
}

@Composable
private fun ComicSinglePageImage(
    engine: ComicImageEngine,
    ref: ComicPageRef,
    pageNumber: Int,
    targetDecodeWidthPx: Int,
    palette: ReaderPalette,
    colorFilter: ColorFilter?,
    contentScale: ContentScale,
    zoomScale: Float,
    panX: Float,
    panY: Float,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(ref.cacheKey) { mutableStateOf(engine.getCachedBitmap(ref)) }

    LaunchedEffect(ref.cacheKey, targetDecodeWidthPx) {
        if (bitmap == null || zoomScale > 1.25f) {
            bitmap = engine.loadPage(ref, targetDecodeWidthPx)
        }
    }

    Box(
        modifier = modifier.background(palette.background),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Trang $pageNumber",
                contentScale = contentScale,
                colorFilter = colorFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = zoomScale,
                        scaleY = zoomScale,
                        translationX = panX,
                        translationY = panY
                    )
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(26.dp),
                strokeWidth = 2.5.dp,
                color = palette.accent
            )
        }
    }
}
