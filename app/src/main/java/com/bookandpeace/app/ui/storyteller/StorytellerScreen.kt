package com.bookandpeace.app.ui.storyteller

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bookandpeace.app.data.AppContainer
import com.bookandpeace.app.data.ai.ScriptSegmentParser
import com.bookandpeace.app.data.ai.ShareToGeminiHelper
import com.bookandpeace.app.data.ai.StoryExecutionPlan
import com.bookandpeace.app.data.ai.StoryGenerationRouter
import com.bookandpeace.app.data.local.AiProviderType
import com.bookandpeace.app.data.local.AppSettings
import com.bookandpeace.app.data.local.ScriptStatus
import com.bookandpeace.app.data.local.StoryScriptEntity
import com.bookandpeace.app.data.local.StoryStyleMode
import com.bookandpeace.app.data.local.TtsEngineType
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorytellerScreen(
    bookId: Long,
    container: AppContainer,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPlayer: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val book by container.bookRepository.bookDao.observeBook(bookId).collectAsState(initial = null)
    val scripts by container.bookRepository.storyScriptDao.observeScriptsForBook(bookId).collectAsState(initial = emptyList())
    val settingsOrNull by container.userPreferences.settingsFlow.collectAsState(initial = null)
    val settings = settingsOrNull ?: AppSettings()
    val settingsLoaded = settingsOrNull != null

    val matchedDeepSummary = remember(book?.title, book?.sourceRef) {
        book?.let { container.deepSummaryRepository.findForBook(it.title, it.sourceRef) }
    }

    var selectedStyle by remember { mutableStateOf(StoryStyleMode.VAN_VO_STANDARD) }
    var useDeepSummarySource by remember { mutableStateOf(true) }
    var showAdvanced by remember { mutableStateOf(false) }
    var selectedAiMode by remember { mutableStateOf(AiProviderType.AUTO) }
    var selectedTts by remember { mutableStateOf(TtsEngineType.AUTO) }
    var prefsInitialized by remember { mutableStateOf(false) }

    var showApiKeyChoiceDialog by remember { mutableStateOf(false) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var pastedScriptText by remember { mutableStateOf("") }
    var editingScript by remember { mutableStateOf<StoryScriptEntity?>(null) }
    var viewingScript by remember { mutableStateOf<StoryScriptEntity?>(null) }

    LaunchedEffect(settingsLoaded) {
        if (settingsLoaded && !prefsInitialized) {
            selectedAiMode = settings.preferredAiMode
            selectedTts = settings.preferredTtsEngine
            prefsInitialized = true
        }
    }

    val styleOptions = listOf(
        StoryStyleMode.VAN_VO_QUICK to "Kể nhanh 10p",
        StoryStyleMode.VAN_VO_STANDARD to "Kể Chuyện Sâu 20p",
        StoryStyleMode.VAN_VO_DEEP to "Phân tích sâu 30p+",
        StoryStyleMode.BEDTIME_CALM to "Đêm khuya"
    )

    fun launchOfflineSummary() {
        val b = book ?: return
        scope.launch {
            if (matchedDeepSummary != null && useDeepSummarySource) {
                container.bookRepository.startZeroTokenAudioFromDeepSummary(
                    bookId = b.id,
                    entry = matchedDeepSummary,
                    ttsEngine = selectedTts
                )
                snackbarHostState.showSnackbar("Đang tạo kịch bản & thu âm từ Bản Tóm Tắt Sâu (0đ)!")
            } else {
                container.bookRepository.startBackgroundStoryGeneration(
                    bookId = b.id,
                    bookTitle = b.title,
                    styleMode = selectedStyle,
                    aiProvider = AiProviderType.OFFLINE_LOCAL,
                    ttsEngine = selectedTts,
                    useDeepSummary = useDeepSummarySource
                )
                snackbarHostState.showSnackbar("Đang tạo kịch bản tóm tắt Offline (0đ) & thu âm chạy ngầm...")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
                    }
                },
                title = {
                    Column {
                        Text("Studio Kể Chuyện Sâu", style = MaterialTheme.typography.titleLarge)
                        Text(
                            book?.title.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showAdvanced = !showAdvanced }) {
                        Icon(Icons.Default.Tune, contentDescription = "Tùy chọn nâng cao")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (settingsLoaded && !settings.hasGeminiKey) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Chế độ Tóm tắt Offline (0đ) đang bật",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    "Bấm tạo kịch bản chạy ngay không cần API Key. Muốn AI phân tích sâu hơn thì nạp Gemini Key miễn phí.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                )
                            }
                            TextButton(onClick = onOpenSettings) {
                                Text("Nhập Key")
                            }
                        }
                    }
                }
            }

            if (matchedDeepSummary != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        if (matchedDeepSummary.hasFullNarration) {
                                            "🎧 Sách nói Phân tích Đầy đủ (~${matchedDeepSummary.estimatedMinutes} phút)"
                                        } else {
                                            "⚡ Đã có Bản Tóm Tắt Sâu có sẵn"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        if (matchedDeepSummary.hasFullNarration) {
                                            "Bản kể chi tiết nhiều hồi kèm bình luận sâu sắc — thu âm nghe ngay không tốn token Text AI."
                                        } else {
                                            "Dùng nguồn tóm tắt sâu giúp tiết kiệm ~95% token API Gemini."
                                        },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Switch(
                                    checked = useDeepSummarySource,
                                    onCheckedChange = { useDeepSummarySource = it }
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    val b = book ?: return@FilledTonalButton
                                    scope.launch {
                                        container.bookRepository.startZeroTokenAudioFromDeepSummary(
                                            bookId = b.id,
                                            entry = matchedDeepSummary,
                                            ttsEngine = selectedTts
                                        )
                                        snackbarHostState.showSnackbar("Đang thu âm trực tiếp Bản Tóm Tắt Sâu (0 token Text AI)!")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Thu âm ngay Bản Tóm Tắt Sâu (0 token AI)")
                            }
                        }
                    }
                }
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(styleOptions) { (key, label) ->
                        FilterChip(
                            selected = selectedStyle == key,
                            onClick = { selectedStyle = key },
                            label = { Text(label) }
                        )
                    }
                }
            }

            item {
                Button(
                    enabled = book != null && settingsLoaded,
                    onClick = {
                        val b = book ?: return@Button
                        val plan = StoryGenerationRouter.resolve(
                            selectedAiMode = selectedAiMode,
                            hasGeminiKey = settings.hasGeminiKey,
                            hasBuiltInDeepSummary = matchedDeepSummary != null,
                            useDeepSummary = useDeepSummarySource
                        )
                        when (plan) {
                            StoryExecutionPlan.NEEDS_API_KEY_PROMPT -> {
                                // Show clear choice dialog instead of unexpectedly jumping to Settings
                                showApiKeyChoiceDialog = true
                            }

                            StoryExecutionPlan.USE_BUILT_IN_DEEP_SUMMARY -> {
                                val summary = matchedDeepSummary
                                if (summary != null) {
                                    scope.launch {
                                        container.bookRepository.startZeroTokenAudioFromDeepSummary(
                                            bookId = b.id,
                                            entry = summary,
                                            ttsEngine = selectedTts
                                        )
                                        snackbarHostState.showSnackbar("Đang tạo kịch bản & thu âm từ Bản Tóm Tắt Sâu (0đ)!")
                                    }
                                } else {
                                    launchOfflineSummary()
                                }
                            }

                            StoryExecutionPlan.USE_OFFLINE_SUMMARY -> {
                                launchOfflineSummary()
                            }

                            StoryExecutionPlan.USE_GEMINI_CLOUD,
                            StoryExecutionPlan.USE_GEMINI_NANO_WITH_OFFLINE_FALLBACK -> {
                                scope.launch {
                                    container.bookRepository.startBackgroundStoryGeneration(
                                        bookId = b.id,
                                        bookTitle = b.title,
                                        styleMode = selectedStyle,
                                        aiProvider = selectedAiMode,
                                        ttsEngine = selectedTts,
                                        useDeepSummary = useDeepSummarySource
                                    )
                                    snackbarHostState.showSnackbar("Đang tạo kịch bản Kể Chuyện Sâu & thu âm chạy ngầm...")
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    val btnLabel = if (settings.hasGeminiKey) {
                        "Tạo kịch bản & Sách nói AI (Chạy ngầm)"
                    } else {
                        "Tạo kịch bản tóm tắt & Sách nói (Miễn phí 0đ)"
                    }
                    Text(btnLabel)
                }
            }

            if (showAdvanced) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Tùy chọn nguồn AI & Giọng đọc", style = MaterialTheme.typography.titleSmall)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(
                                    listOf(
                                        AiProviderType.AUTO to "Tự động",
                                        AiProviderType.OFFLINE_LOCAL to "Offline (0đ)",
                                        AiProviderType.GEMINI_CLOUD to "Gemini API",
                                        AiProviderType.GEMINI_NANO to "Gemini Nano"
                                    )
                                ) { (k, label) ->
                                    FilterChip(
                                        selected = selectedAiMode == k,
                                        onClick = { selectedAiMode = k },
                                        label = { Text(label) }
                                    )
                                }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(
                                    listOf(
                                        TtsEngineType.AUTO to "TTS Tự động",
                                        TtsEngineType.GEMINI_TTS to "Gemini TTS",
                                        TtsEngineType.ANDROID_TTS to "Android Offline"
                                    )
                                ) { (k, label) ->
                                    FilterChip(
                                        selected = selectedTts == k,
                                        onClick = { selectedTts = k },
                                        label = { Text(label) }
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val b = book ?: return@OutlinedButton
                                        scope.launch {
                                            val src = matchedDeepSummary?.toCompactAiSource()
                                                ?: container.bookRepository.getFullBookText(b.id)
                                            ShareToGeminiHelper.copyPromptAndOpenGeminiApp(
                                                context, b.title, b.author, src, selectedStyle
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Mở App Gemini")
                                }
                                OutlinedButton(
                                    onClick = {
                                        pastedScriptText = ShareToGeminiHelper.readClipboardText(context).orEmpty()
                                        showPasteDialog = true
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Dán kịch bản")
                                }
                            }
                        }
                    }
                }
            }

            if (scripts.isNotEmpty()) {
                item {
                    HorizontalDivider()
                    Spacer(Modifier.height(4.dp))
                    Text("Bản Kịch bản & Sách nói đã tạo (${scripts.size})", style = MaterialTheme.typography.titleMedium)
                }

                items(scripts, key = { it.id }) { script ->
                    SimpleScriptRow(
                        script = script,
                        onViewScript = { viewingScript = script },
                        onPlay = {
                            scope.launch {
                                val segs = container.bookRepository.storyScriptDao.getSegments(script.id)
                                if (segs.isNotEmpty()) {
                                    container.audioPlayerController.playScript(
                                        scriptId = script.id,
                                        bookId = script.bookId,
                                        bookTitle = book?.title ?: script.title,
                                        scriptTitle = script.title,
                                        segments = segs,
                                        speed = settings.playbackSpeed
                                    )
                                    onOpenPlayer()
                                } else {
                                    snackbarHostState.showSnackbar("Chưa có đoạn âm thanh nào sẵn sàng để phát.")
                                }
                            }
                        },
                        onRetryOffline = {
                            scope.launch {
                                container.bookRepository.retryScriptGeneration(
                                    script = script,
                                    aiProviderOverride = AiProviderType.OFFLINE_LOCAL,
                                    ttsEngineOverride = TtsEngineType.ANDROID_TTS,
                                    useDeepSummary = useDeepSummarySource
                                )
                                snackbarHostState.showSnackbar("Đang chạy lại bằng chế độ Offline (0đ)...")
                            }
                        },
                        onEdit = { editingScript = script },
                        onDelete = { scope.launch { container.bookRepository.deleteScript(script.id) } }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                }
            }

            item { Spacer(Modifier.height(60.dp)) }
        }
    }

    if (showApiKeyChoiceDialog) {
        AlertDialog(
            onDismissRequest = { showApiKeyChoiceDialog = false },
            title = { Text("Chưa có Gemini API Key") },
            text = {
                Text(
                    "Bạn đang chọn chế độ \"Gemini API\" nhưng chưa nhập API Key. Bạn có thể tạo kịch bản tóm tắt Offline miễn phí ngay bây giờ (không cần Key), hoặc vào Cài đặt để nạp Key miễn phí từ Google AI Studio."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showApiKeyChoiceDialog = false
                    selectedAiMode = AiProviderType.OFFLINE_LOCAL
                    launchOfflineSummary()
                }) {
                    Text("Tạo Offline ngay (0đ)")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showApiKeyChoiceDialog = false }) {
                        Text("Đóng")
                    }
                    TextButton(onClick = {
                        showApiKeyChoiceDialog = false
                        onOpenSettings()
                    }) {
                        Text("Mở Cài đặt")
                    }
                }
            }
        )
    }

    viewingScript?.let { target ->
        val segments = remember(target.id, target.rawScript) {
            ScriptSegmentParser.parseToSegments(target.rawScript)
        }
        AlertDialog(
            onDismissRequest = { viewingScript = null },
            title = { Text(target.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (segments.isEmpty()) {
                        Text(target.rawScript.ifBlank { "Kịch bản chưa có nội dung." })
                    } else {
                        segments.forEachIndexed { idx, seg ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${idx + 1}. ${seg.sectionTitle}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = seg.spokenText,
                                    fontFamily = FontFamily.Serif,
                                    fontSize = 15.sp,
                                    lineHeight = 23.sp
                                )
                            }
                            if (idx < segments.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingScript = null }) { Text("Đóng") }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewingScript = null
                    editingScript = target
                }) { Text("Chỉnh sửa") }
            }
        )
    }

    if (showPasteDialog) {
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            title = { Text("Dán kịch bản để thu âm") },
            text = {
                OutlinedTextField(
                    value = pastedScriptText,
                    onValueChange = { pastedScriptText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    placeholder = { Text("Dán kịch bản vào đây...") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    val b = book ?: return@Button
                    if (pastedScriptText.isNotBlank()) {
                        scope.launch {
                            container.bookRepository.createFromPastedScriptAndGenerateAudio(
                                b.id, b.title, selectedStyle, selectedTts, pastedScriptText
                            )
                        }
                        showPasteDialog = false
                    }
                }) { Text("Thu âm") }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text("Đóng") }
            }
        )
    }

    editingScript?.let { target ->
        var draft by remember(target.id) { mutableStateOf(target.rawScript) }
        AlertDialog(
            onDismissRequest = { editingScript = null },
            title = { Text("Sửa kịch bản") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                )
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        container.bookRepository.updateScriptAndRegenerateAudio(target, draft, selectedTts)
                    }
                    editingScript = null
                }) { Text("Lưu & Thu âm lại") }
            },
            dismissButton = {
                TextButton(onClick = { editingScript = null }) { Text("Đóng") }
            }
        )
    }
}

@Composable
private fun SimpleScriptRow(
    script: StoryScriptEntity,
    onViewScript: () -> Unit,
    onPlay: () -> Unit,
    onRetryOffline: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val isWorking = script.status == ScriptStatus.GENERATING_SCRIPT || script.status == ScriptStatus.GENERATING_AUDIO
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    script.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    script.statusMessage.ifBlank { script.status },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (script.status == ScriptStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!isWorking && script.rawScript.isNotBlank()) {
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Sửa") }
            }
            IconButton(onClick = onDelete) { Icon(Icons.Default.DeleteOutline, contentDescription = "Xóa") }
        }
        if (isWorking) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (script.rawScript.isNotBlank()) {
                OutlinedButton(
                    onClick = onViewScript,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Đọc kịch bản")
                }
            }
            if (!isWorking && script.status == ScriptStatus.READY) {
                FilledTonalButton(
                    onClick = onPlay,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Nghe Sách nói")
                }
            } else if (!isWorking && script.status == ScriptStatus.ERROR) {
                FilledTonalButton(
                    onClick = onRetryOffline,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Thử lại (Offline 0đ)")
                }
            }
        }
    }
}
