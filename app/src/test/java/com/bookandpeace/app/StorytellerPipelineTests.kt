package com.bookandpeace.app

import com.bookandpeace.app.data.ai.GeminiCloudClient
import com.bookandpeace.app.data.ai.OfflineSummaryScriptGenerator
import com.bookandpeace.app.data.ai.ScriptSegmentParser
import com.bookandpeace.app.data.ai.StoryExecutionPlan
import com.bookandpeace.app.data.ai.StoryGenerationRouter
import com.bookandpeace.app.data.local.AiProviderType
import com.bookandpeace.app.data.local.AppSettings
import com.bookandpeace.app.data.local.StoryStyleMode
import com.bookandpeace.app.data.local.TtsEngineType
import com.bookandpeace.app.data.tts.AndroidSystemTtsEngine
import com.bookandpeace.app.data.tts.CustomTtsEngine
import com.bookandpeace.app.data.tts.GeminiTtsEngine
import com.bookandpeace.app.data.tts.TtsRouter
import com.bookandpeace.app.data.tts.TtsSynthesisResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class StorytellerPipelineTests {

    private val testJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    // =========================================================================
    // TC01–TC05: StoryGenerationRouter (Never hijack to Settings silently!)
    // =========================================================================

    @Test
    fun tc01_autoModeWithoutKey_andNoDeepSummary_usesOfflineSummaryInsteadOfSettings() {
        val plan = StoryGenerationRouter.resolve(
            selectedAiMode = AiProviderType.AUTO,
            hasGeminiKey = false,
            hasBuiltInDeepSummary = false,
            useDeepSummary = true
        )
        assertEquals(StoryExecutionPlan.USE_OFFLINE_SUMMARY, plan)
    }

    @Test
    fun tc02_autoModeWithoutKey_withBuiltInDeepSummary_usesDeepSummaryDirectly() {
        val plan = StoryGenerationRouter.resolve(
            selectedAiMode = AiProviderType.AUTO,
            hasGeminiKey = false,
            hasBuiltInDeepSummary = true,
            useDeepSummary = true
        )
        assertEquals(StoryExecutionPlan.USE_BUILT_IN_DEEP_SUMMARY, plan)
    }

    @Test
    fun tc03_autoModeWithKey_usesGeminiCloud() {
        val plan = StoryGenerationRouter.resolve(
            selectedAiMode = AiProviderType.AUTO,
            hasGeminiKey = true,
            hasBuiltInDeepSummary = false,
            useDeepSummary = true
        )
        assertEquals(StoryExecutionPlan.USE_GEMINI_CLOUD, plan)
    }

    @Test
    fun tc04_explicitGeminiCloudWithoutKey_promptsUserChoiceInsteadOfCrash() {
        val plan = StoryGenerationRouter.resolve(
            selectedAiMode = AiProviderType.GEMINI_CLOUD,
            hasGeminiKey = false,
            hasBuiltInDeepSummary = false,
            useDeepSummary = true
        )
        assertEquals(StoryExecutionPlan.NEEDS_API_KEY_PROMPT, plan)
    }

    @Test
    fun tc05_explicitOfflineMode_worksWithOrWithoutApiKey() {
        val withoutSummary = StoryGenerationRouter.resolve(
            selectedAiMode = AiProviderType.OFFLINE_LOCAL,
            hasGeminiKey = true,
            hasBuiltInDeepSummary = false,
            useDeepSummary = false
        )
        assertEquals(StoryExecutionPlan.USE_OFFLINE_SUMMARY, withoutSummary)

        val withSummary = StoryGenerationRouter.resolve(
            selectedAiMode = AiProviderType.OFFLINE_LOCAL,
            hasGeminiKey = false,
            hasBuiltInDeepSummary = true,
            useDeepSummary = true
        )
        assertEquals(StoryExecutionPlan.USE_BUILT_IN_DEEP_SUMMARY, withSummary)
    }

    // =========================================================================
    // TC06–TC08: OfflineSummaryScriptGenerator
    // =========================================================================

    @Test
    fun tc06_offlineSummaryGenerator_allFourStylesProduceValidPlayableSegmentsAndStripImageMarkers() {
        val chapters = (1..8).map { i ->
            "Chương $i: Chặng đường thứ $i" to (
                "[[IMG:/data/user/0/com.bookandpeace.app/files/img_$i.png]]\n\n" +
                    "Nhân vật chính bước vào ngôi làng cổ trong buổi chiều tà rực nắng. " +
                    "Ông lão kể lại câu chuyện từ thuở khai hoang với giọng trầm buồn đầy chiêm nghiệm! " +
                    "\"Không ai có thể trốn chạy mãi khỏi ký ức của chính mình\", ông nói khẽ. " +
                    "Những chi tiết tưởng chừng vụn vặt ấy lại trở thành chìa khóa tháo gỡ toàn bộ nút thắt của chương $i. "
                ).repeat(4)
        }

        val allStyles = listOf(
            StoryStyleMode.VAN_VO_QUICK,
            StoryStyleMode.VAN_VO_STANDARD,
            StoryStyleMode.VAN_VO_DEEP,
            StoryStyleMode.BEDTIME_CALM
        )

        for (style in allStyles) {
            val script = OfflineSummaryScriptGenerator.generateFromChapters(
                bookTitle = "Hành Trình Làng Cổ",
                author = "Nguyễn Văn A",
                chapters = chapters,
                styleMode = style
            )
            assertTrue("Style $style must contain section headers", script.contains("=== PHẦN:"))
            assertFalse("Style $style must strip [[IMG:...]] markers", script.contains("[[IMG:"))

            val segments = ScriptSegmentParser.parseToSegments(script)
            assertTrue("Style $style must parse into >= 3 segments, got ${segments.size}", segments.size >= 3)
            segments.forEach { seg ->
                assertTrue("Segment text must be non-blank", seg.spokenText.isNotBlank())
                assertTrue("Segment length must be <= 1800 chars", seg.spokenText.length <= 1800)
                assertFalse("Segment must not contain image markers", seg.spokenText.contains("[[IMG:"))
            }
        }
    }

    @Test
    fun tc07_offlineSummaryGenerator_handlesPunctuationFreeGiantParagraphSafely() {
        val giantText = ("đây là một đoạn văn dài không có dấu câu để kiểm tra khả năng cắt đoạn an toàn cho TTS ").repeat(80)
        val script = OfflineSummaryScriptGenerator.generateFromRawText(
            bookTitle = "Sách Không Dấu Câu",
            author = "Khuyết danh",
            rawText = giantText,
            styleMode = StoryStyleMode.VAN_VO_STANDARD
        )
        val segments = ScriptSegmentParser.parseToSegments(script, maxCharsPerSegment = 1800)
        assertTrue(segments.isNotEmpty())
        segments.forEach { seg ->
            assertTrue("Segment exceeded TTS safe limit: ${seg.spokenText.length}", seg.spokenText.length <= 1800)
        }
    }

    @Test
    fun tc08_offlineSummaryGenerator_rejectsEmptyOrImageOnlyBookWithClearMessage() {
        val imageOnlyChapters = listOf(
            "Trang 1" to "[[IMG:/tmp/page1.jpg]]",
            "Trang 2" to "   \n\n  "
        )
        try {
            OfflineSummaryScriptGenerator.generateFromChapters(
                bookTitle = "PDF Scan",
                author = "Unknown",
                chapters = imageOnlyChapters,
                styleMode = StoryStyleMode.VAN_VO_STANDARD
            )
            fail("Expected IllegalStateException for empty/image-only book")
        } catch (ex: IllegalStateException) {
            assertTrue(ex.message.orEmpty().contains("chưa có nội dung chữ", ignoreCase = true))
        }
    }

    // =========================================================================
    // TC09: Gemini Model Sanitization (No phantom 3.8/3.6/3.5 models!)
    // =========================================================================

    @Test
    fun tc09_geminiDefaultsAndLegacyModelSanitization_useOnlyRealModels() {
        val defaults = AppSettings()
        assertEquals("gemini-2.5-flash", defaults.geminiTextModel)
        assertEquals("gemini-2.5-flash-preview-tts", defaults.geminiTtsModel)

        assertFalse(GeminiCloudClient.DEFAULT_TEXT_FALLBACKS.any { it.contains("3.8") || it.contains("3.6") || it.contains("3.5") })
        assertFalse(GeminiCloudClient.DEFAULT_TTS_FALLBACKS.any { it.contains("3.8") })

        assertEquals("gemini-2.5-flash", GeminiCloudClient.sanitizeTextModel("gemini-3.8-flash"))
        assertEquals("gemini-2.5-flash", GeminiCloudClient.sanitizeTextModel(""))
        assertEquals("gemini-2.5-pro", GeminiCloudClient.sanitizeTextModel("gemini-2.5-pro"))

        assertEquals("gemini-2.5-flash-preview-tts", GeminiCloudClient.sanitizeTtsModel("gemini-3.8-flash-tts"))
        assertEquals("gemini-2.5-flash-preview-tts", GeminiCloudClient.sanitizeTtsModel(null))
        assertEquals("gemini-2.5-pro-preview-tts", GeminiCloudClient.sanitizeTtsModel("gemini-2.5-pro-preview-tts"))
    }

    // =========================================================================
    // TC10: GeminiCloudClient HTTP Fallback, Auth & Rate-Limit Handling
    // =========================================================================

    @Test
    fun tc10_geminiCloudClient_fallsBackOn404Or400ModelError_andHandlesAuthAnd429() = runTest {
        val visitedUrls = mutableListOf<String>()
        val fallbackHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                visitedUrls.add(url)
                val (code, body) = when {
                    url.contains("gemini-2.5-flash:") -> 404 to """{"error":{"message":"Model not found"}}"""
                    url.contains("gemini-2.5-flash-lite:") -> 400 to """{"error":{"message":"Invalid model specified"}}"""
                    else -> 200 to """{"candidates":[{"content":{"parts":[{"text":"=== PHẦN: Mở đầu | GIỌNG: warm ===\nKịch bản thành công từ model fallback."}]}}]}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val client = GeminiCloudClient(fallbackHttp, testJson)
        val result = client.generateVanVoScript(
            apiKey = "AIzaFakeKey123456789012345678901",
            preferredModel = "gemini-3.8-flash", // Legacy invalid model should be sanitized to gemini-2.5-flash first!
            bookTitle = "Test Book",
            author = "Tester",
            fullText = "Nội dung sách thử nghiệm dài đủ để gửi API.",
            styleMode = StoryStyleMode.VAN_VO_QUICK
        )
        assertTrue(result.contains("Kịch bản thành công"))
        assertFalse("Must never call legacy phantom gemini-3.8-flash", visitedUrls.any { it.contains("gemini-3.8-flash") })
        assertTrue("Must have tried gemini-2.5-flash first", visitedUrls.first().contains("gemini-2.5-flash"))
        assertTrue("Must have fallen back to gemini-2.0-flash", visitedUrls.last().contains("gemini-2.0-flash"))

        // Verify HTTP 401 returns clear Vietnamese error immediately without looping all fallbacks
        val authFailClient = GeminiCloudClient(
            OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .body("""{"error":{"message":"API key not valid"}}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }.build(),
            testJson
        )
        try {
            authFailClient.generateVanVoScript(
                apiKey = "bad_key",
                preferredModel = "gemini-2.5-flash",
                bookTitle = "Test",
                author = "A",
                fullText = "Nội dung",
                styleMode = StoryStyleMode.VAN_VO_QUICK
            )
            fail("Expected auth error")
        } catch (ex: IllegalStateException) {
            assertTrue(ex.message.orEmpty().contains("API Key không hợp lệ", ignoreCase = true))
        }

        // Verify model discovery picks real gemini-2.5 models
        val discoveryClient = GeminiCloudClient(
            OkHttpClient.Builder().addInterceptor { chain ->
                val listJson = """
                    {
                      "models": [
                        {"name": "models/gemini-2.5-flash", "supportedGenerationMethods": ["generateContent"]},
                        {"name": "models/gemini-2.5-flash-preview-tts", "supportedGenerationMethods": ["generateContent"]},
                        {"name": "models/text-embedding-004", "supportedGenerationMethods": ["embedContent"]}
                      ]
                    }
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(listJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }.build(),
            testJson
        )
        val discovery = discoveryClient.testConnectionAndDiscoverModels("AIzaFakeValidKey12345678901234567")
        assertTrue(discovery.isValid)
        assertEquals("gemini-2.5-flash", discovery.recommendedTextModel)
        assertEquals("gemini-2.5-flash-preview-tts", discovery.recommendedTtsModel)
    }

    // =========================================================================
    // TC11: ScriptSegmentParser Edge Cases (Plain text + Giant word runs)
    // =========================================================================

    @Test
    fun tc11_scriptSegmentParser_handlesPlainTextMarkdownAndHugeSingleSentence() {
        val raw = """
            ## Chương Mở Đầu
            **Đây là văn bản dán tay** không có header PHẦN nhưng vẫn cần tách sạch [[IMG:/tmp/a.jpg]] và không lỗi.
            - Ý thứ nhất rất quan trọng.
            ${"mộtcâudàikhôngdấucâuliêntục ".repeat(120)}
        """.trimIndent()

        val segments = ScriptSegmentParser.parseToSegments(raw, maxCharsPerSegment = 1000)
        assertTrue(segments.size >= 3)
        segments.forEach { seg ->
            assertTrue(seg.spokenText.length <= 1000)
            assertFalse(seg.spokenText.contains("**"))
            assertFalse(seg.spokenText.contains("[[IMG:"))
            assertNotNull(seg.sectionTitle)
        }
    }

    // =========================================================================
    // TC12: TtsRouter Fallback Behavior (No Key & Gemini Failure -> Android TTS)
    // =========================================================================

    @Test
    fun tc12_ttsRouter_autoRoutesToAndroidOfflineWithoutKey_andFallsBackWhenGeminiFails() = runTest {
        val tempFile = File.createTempFile("tts_router_test_", ".wav")
        try {
            val fakeAndroid = object : AndroidSystemTtsEngine(null) {
                override suspend fun synthesize(text: String, outputFile: File): TtsSynthesisResult {
                    return TtsSynthesisResult(tempFile, 5000L, "Android TTS (Mock Offline)")
                }
            }
            val failingGemini = object : GeminiTtsEngine(OkHttpClient(), testJson) {
                override suspend fun synthesize(
                    apiKey: String,
                    preferredModel: String,
                    voiceName: String,
                    text: String,
                    toneHint: String,
                    outputBaseFile: File
                ): TtsSynthesisResult {
                    throw GeminiTtsEngine.RateLimitException("429 Quota exceeded")
                }
            }
            val fakeCustom = CustomTtsEngine(OkHttpClient())
            val router = TtsRouter(failingGemini, fakeAndroid, fakeCustom)

            // 1. AUTO without API key -> directly uses Android Offline TTS
            val noKeyResult = router.synthesizeSegment(
                settings = AppSettings(geminiApiKey = ""),
                preferredOverride = TtsEngineType.AUTO,
                text = "Xin chào bạn đọc",
                toneHint = "warm",
                outputBaseFile = tempFile
            )
            assertEquals("Android TTS (Mock Offline)", noKeyResult.engineUsed)

            // 2. AUTO with API key when Gemini TTS hits 429 -> seamlessly falls back to Android Offline TTS
            val fallbackResult = router.synthesizeSegment(
                settings = AppSettings(geminiApiKey = "AIzaValidLookingKey1234567890123456"),
                preferredOverride = TtsEngineType.AUTO,
                text = "Xin chào bạn đọc",
                toneHint = "warm",
                outputBaseFile = tempFile
            )
            assertEquals("Android TTS (Mock Offline)", fallbackResult.engineUsed)
        } finally {
            tempFile.delete()
        }
    }
}
