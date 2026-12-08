package com.bookandpeace.app.ui.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.bookandpeace.app.data.local.PageTurnStyle
import com.bookandpeace.app.data.local.ReaderThemeMode
import com.bookandpeace.app.data.local.ReadingScrollMode
import com.bookandpeace.app.ui.theme.ReaderPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

internal class PdfRenderEngine(pdfFile: File) {
    private val mutex = Mutex()
    private val pfd: ParcelFileDescriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = PdfRenderer(pfd)
    // 24 MB byte-bounded cache prevents OOM/GC thrashing on mid-range phones
    private val cache = object : LruCache<Int, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.allocationByteCount
    }
    private val aspectRatioCache = ConcurrentHashMap<Int, Float>()

    val pageCount: Int get() = renderer.pageCount

    fun getCachedPage(index: Int): Bitmap? = cache.get(index)

    fun getPageAspectRatio(index: Int): Float = aspectRatioCache[index] ?: 0.707f

    suspend fun renderPage(index: Int, targetWidthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (index !in 0 until pageCount) return@withContext null
        cache.get(index)?.let { return@withContext it }

        mutex.withLock {
            cache.get(index)?.let { return@withLock it }
            runCatching {
                renderer.openPage(index).use { page ->
                    val pageWidth = page.width.coerceAtLeast(1).toFloat()
                    val pageHeight = page.height.coerceAtLeast(1).toFloat()
                    aspectRatioCache[index] = (pageWidth / pageHeight).coerceIn(0.45f, 2.2f)

                    val safeWidth = targetWidthPx.coerceIn(640, 1440)
                    val ratio = safeWidth.toFloat() / pageWidth
                    val height = (pageHeight * ratio).toInt().coerceIn(640, 2200)
                    // RGB_565 uses 50% less RAM and uploads 2x faster than ARGB_8888 for opaque PDF pages
                    val bitmap = Bitmap.createBitmap(safeWidth, height, Bitmap.Config.RGB_565)
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(AndroidColor.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    cache.put(index, bitmap)
                    bitmap
                }
            }.getOrNull()
        }
    }

    fun close() {
        runCatching { cache.evictAll() }
        runCatching { aspectRatioCache.clear() }
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

@Composable
internal fun rememberPdfRenderEngine(pdfFilePath: String): PdfRenderEngine? {
    val engine = remember(pdfFilePath) {
        runCatching { PdfRenderEngine(File(pdfFilePath)) }.getOrNull()
    }
    DisposableEffect(engine) {
        onDispose { engine?.close() }
    }
    return engine
}

/**
 * Full-screen native PDF book reader supporting 2 reading modes:
 * 1. [ReadingScrollMode.TAP_RIGHT_PAGE]: Tap right/left to turn pages with realistic corner page-curl or smooth slide.
 * 2. [ReadingScrollMode.VERTICAL_FEED]: Continuous bottom-to-top vertical scrolling like Facebook Newsfeed.
 */
@Composable
internal fun PdfBookPagerCanvas(
    engine: PdfRenderEngine?,
    pdfFilePath: String,
    currentPage: Int,
    pagerState: PagerState,
    themeMode: ReaderThemeMode,
    scrollMode: ReadingScrollMode,
    pageTurnStyle: PageTurnStyle,
    palette: ReaderPalette,
    haptics: BookHaptics,
    soundEngine: BookSoundEngine,
    zoomScale: Float,
    pendingVerticalScrollPage: Int? = null,
    onVerticalScrollConsumed: () -> Unit = {},
    onInteractionStart: () -> Unit,
    onPageSelected: (Int) -> Unit,
    onTapLeftSlide: () -> Unit,
    onTapCenter: () -> Unit,
    onTapRightSlide: () -> Unit,
    onBoundaryPrev: () -> Unit,
    onBoundaryNext: () -> Unit,
    onPageChanged: (pageIndex: Int, totalPages: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val renderWidthPx = remember(screenWidthPx, zoomScale) {
        val factor = if (zoomScale > 1.2f) 1.45f else 1.05f
        (screenWidthPx * factor).toInt().coerceIn(720, 1440)
    }

    if (engine == null || engine.pageCount <= 0) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "Không mở được file PDF gốc. Hãy chuyển sang chế độ Bản chữ ở thanh trên.",
                color = palette.secondaryText,
                modifier = Modifier.padding(24.dp)
            )
        }
        return
    }

    val totalPages = engine.pageCount

    // Eye-comfort filter: turns stark white PDF pages into warm Sepia/Green paper, or soft dark mode at night
    val pageColorFilter = remember(themeMode, palette.background) {
        if (themeMode.isDark) {
            ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        -0.78f, 0f, 0f, 0f, 222f,
                        0f, -0.78f, 0f, 0f, 218f,
                        0f, 0f, -0.78f, 0f, 210f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        } else {
            ColorFilter.tint(palette.background, BlendMode.Multiply)
        }
    }

    if (scrollMode == ReadingScrollMode.VERTICAL_FEED) {
        PdfVerticalFeedCanvas(
            engine = engine,
            pdfFilePath = pdfFilePath,
            initialPage = currentPage.coerceIn(0, totalPages - 1),
            totalPages = totalPages,
            renderWidthPx = renderWidthPx,
            palette = palette,
            colorFilter = pageColorFilter,
            zoomScale = zoomScale,
            pendingScrollPage = pendingVerticalScrollPage,
            onPendingScrollConsumed = onVerticalScrollConsumed,
            onInteractionStart = onInteractionStart,
            onTapToggleMenu = onTapCenter,
            onPageChanged = onPageChanged,
            modifier = modifier
        )
        return
    }

    val isZoomed = zoomScale > 1.05f
    val useCornerCurl = pageTurnStyle == PageTurnStyle.REALISTIC_BOOK && !isZoomed
    val activePage = if (useCornerCurl) currentPage.coerceIn(0, totalPages - 1) else pagerState.currentPage

    // Pre-fetch neighbor PDF pages so the page underneath the curled corner is ALWAYS instant
    LaunchedEffect(activePage, totalPages, renderWidthPx) {
        onPageChanged(activePage, totalPages)
        launch { engine.renderPage(activePage, renderWidthPx) }
        launch { engine.renderPage(activePage + 1, renderWidthPx) }
        launch { engine.renderPage(activePage - 1, renderWidthPx) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(bottom = 26.dp)
    ) {
        if (useCornerCurl) {
            CornerPageCurlBook(
                pageCount = totalPages,
                currentPage = activePage,
                palette = palette,
                isDark = themeMode.isDark,
                haptics = haptics,
                soundEngine = soundEngine,
                gestureEnabled = true,
                onInteractionStart = onInteractionStart,
                onPageCommitted = { newPage -> onPageSelected(newPage) },
                onBoundaryPrev = onBoundaryPrev,
                onBoundaryNext = onBoundaryNext,
                onTapCenter = onTapCenter
            ) { pageIdx ->
                PdfSinglePageSurface(
                    engine = engine,
                    pdfFilePath = pdfFilePath,
                    pageIdx = pageIdx,
                    renderWidthPx = renderWidthPx,
                    palette = palette,
                    colorFilter = pageColorFilter
                )
            }
        } else {
            ObserveBookPagerHaptics(pagerState = pagerState, haptics = haptics)

            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                userScrollEnabled = !isZoomed,
                modifier = Modifier.fillMaxSize()
            ) { pageIdx ->
                var panX by remember(pageIdx, zoomScale) { mutableFloatStateOf(0f) }
                var panY by remember(pageIdx, zoomScale) { mutableFloatStateOf(0f) }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(palette.background)
                        .pointerInput(pageIdx, totalPages, isZoomed) {
                            detectTapGestures { offset ->
                                val width = size.width.toFloat().coerceAtLeast(1f)
                                when {
                                    offset.x < width * 0.32f -> onTapLeftSlide()
                                    offset.x > width * 0.62f -> onTapRightSlide()
                                    else -> onTapCenter()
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
                            } else {
                                Modifier
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PdfSinglePageSurface(
                        engine = engine,
                        pdfFilePath = pdfFilePath,
                        pageIdx = pageIdx,
                        renderWidthPx = renderWidthPx,
                        palette = palette,
                        colorFilter = pageColorFilter,
                        zoomScale = zoomScale,
                        panX = panX,
                        panY = panY
                    )
                }
            }
        }
    }
}

/**
 * Mode 2 for PDF: Continuous vertical feed scrolling from bottom to top like Facebook Newsfeed.
 */
@Composable
private fun PdfVerticalFeedCanvas(
    engine: PdfRenderEngine,
    pdfFilePath: String,
    initialPage: Int,
    totalPages: Int,
    renderWidthPx: Int,
    palette: ReaderPalette,
    colorFilter: ColorFilter,
    zoomScale: Float,
    pendingScrollPage: Int?,
    onPendingScrollConsumed: () -> Unit,
    onInteractionStart: () -> Unit,
    onTapToggleMenu: () -> Unit,
    onPageChanged: (pageIndex: Int, totalPages: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPage.coerceIn(0, (totalPages - 1).coerceAtLeast(0)))
    val isZoomed = zoomScale > 1.05f
    var horizontalPanX by remember(zoomScale) { mutableFloatStateOf(0f) }

    // Hide bars automatically as soon as the user starts swiping the vertical feed
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            onInteractionStart()
        }
    }

    // Support direct jumps from the bottom page scrubber
    LaunchedEffect(pendingScrollPage) {
        val target = pendingScrollPage ?: return@LaunchedEffect
        val clamped = target.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
        listState.scrollToItem(clamped)
        onPendingScrollConsumed()
    }

    // Track most-centered visible page & pre-fetch upcoming pages so upward swiping never flickers
    LaunchedEffect(listState, totalPages, renderWidthPx) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo
            if (visible.isEmpty()) {
                listState.firstVisibleItemIndex
            } else {
                val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                visible.minByOrNull { item ->
                    abs((item.offset + item.size / 2) - viewportCenter)
                }?.index ?: listState.firstVisibleItemIndex
            }
        }
            .distinctUntilChanged()
            .collect { activeIdx ->
                val clamped = activeIdx.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                onPageChanged(clamped, totalPages)
                launch { engine.renderPage(clamped, renderWidthPx) }
                launch { engine.renderPage(clamped + 1, renderWidthPx) }
                launch { engine.renderPage(clamped + 2, renderWidthPx) }
                launch { engine.renderPage(clamped - 1, renderWidthPx) }
            }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = 8.dp, bottom = 42.dp, start = 4.dp, end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(pdfFilePath) {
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
                    } else {
                        Modifier
                    }
                )
        ) {
            items(
                count = totalPages,
                key = { pageIdx -> "pdf_feed_$pageIdx" }
            ) { pageIdx ->
                PdfFeedPageCard(
                    engine = engine,
                    pdfFilePath = pdfFilePath,
                    pageIdx = pageIdx,
                    totalPages = totalPages,
                    renderWidthPx = renderWidthPx,
                    palette = palette,
                    colorFilter = colorFilter,
                    zoomScale = zoomScale,
                    panX = horizontalPanX
                )
            }
        }
    }
}

@Composable
private fun PdfFeedPageCard(
    engine: PdfRenderEngine,
    pdfFilePath: String,
    pageIdx: Int,
    totalPages: Int,
    renderWidthPx: Int,
    palette: ReaderPalette,
    colorFilter: ColorFilter,
    zoomScale: Float,
    panX: Float
) {
    var bitmap by remember(pageIdx, pdfFilePath) { mutableStateOf(engine.getCachedPage(pageIdx)) }
    var aspectRatio by remember(pageIdx, pdfFilePath) { mutableFloatStateOf(engine.getPageAspectRatio(pageIdx)) }

    LaunchedEffect(pageIdx, renderWidthPx) {
        if (bitmap == null || zoomScale > 1.2f) {
            val rendered = engine.renderPage(pageIdx, renderWidthPx)
            if (rendered != null) {
                bitmap = rendered
                aspectRatio = engine.getPageAspectRatio(pageIdx)
            }
        } else {
            aspectRatio = engine.getPageAspectRatio(pageIdx)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(RoundedCornerShape(4.dp))
                .background(palette.background)
                .border(0.6.dp, palette.outline.copy(alpha = 0.28f), RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center
        ) {
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Trang ${pageIdx + 1}",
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
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = palette.accent
                )
            }
        }

        if (totalPages > 1) {
            Text(
                text = "Trang ${pageIdx + 1} / $totalPages",
                style = MaterialTheme.typography.labelSmall,
                color = palette.secondaryText.copy(alpha = 0.55f),
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun PdfSinglePageSurface(
    engine: PdfRenderEngine,
    pdfFilePath: String,
    pageIdx: Int,
    renderWidthPx: Int,
    palette: ReaderPalette,
    colorFilter: ColorFilter,
    zoomScale: Float = 1f,
    panX: Float = 0f,
    panY: Float = 0f
) {
    var bitmap by remember(pageIdx, pdfFilePath) { mutableStateOf(engine.getCachedPage(pageIdx)) }

    LaunchedEffect(pageIdx, renderWidthPx) {
        if (bitmap == null || zoomScale > 1.2f) {
            bitmap = engine.renderPage(pageIdx, renderWidthPx)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Trang ${pageIdx + 1}",
                contentScale = ContentScale.Fit,
                colorFilter = colorFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .graphicsLayer(
                        scaleX = zoomScale,
                        scaleY = zoomScale,
                        translationX = panX,
                        translationY = panY
                    )
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 2.5.dp,
                color = palette.accent
            )
        }
    }
}
