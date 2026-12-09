package com.bookandpeace.app.data.ai

import com.bookandpeace.app.data.local.AiProviderType
import com.bookandpeace.app.data.local.StoryStyleMode
import kotlin.math.ceil

enum class StoryExecutionPlan {
    USE_GEMINI_CLOUD,
    USE_BUILT_IN_DEEP_SUMMARY,
    USE_GEMINI_NANO_WITH_OFFLINE_FALLBACK,
    USE_OFFLINE_SUMMARY,
    NEEDS_API_KEY_PROMPT
}

object StoryGenerationRouter {
    /**
     * Resolves how a story summary script should be generated without ever silently hijacking
     * navigation to Settings.
     */
    fun resolve(
        selectedAiMode: String,
        hasGeminiKey: Boolean,
        hasBuiltInDeepSummary: Boolean,
        useDeepSummary: Boolean
    ): StoryExecutionPlan = when (selectedAiMode) {
        AiProviderType.OFFLINE_LOCAL -> {
            if (hasBuiltInDeepSummary && useDeepSummary) {
                StoryExecutionPlan.USE_BUILT_IN_DEEP_SUMMARY
            } else {
                StoryExecutionPlan.USE_OFFLINE_SUMMARY
            }
        }

        AiProviderType.GEMINI_NANO -> StoryExecutionPlan.USE_GEMINI_NANO_WITH_OFFLINE_FALLBACK

        AiProviderType.GEMINI_CLOUD -> {
            if (hasGeminiKey) StoryExecutionPlan.USE_GEMINI_CLOUD
            else StoryExecutionPlan.NEEDS_API_KEY_PROMPT
        }

        else -> {
            // AUTO: Use Gemini Cloud when key is configured; otherwise seamlessly use built-in
            // deep summary or local offline extractive summarizer (0đ, no API key required).
            when {
                hasGeminiKey -> StoryExecutionPlan.USE_GEMINI_CLOUD
                hasBuiltInDeepSummary && useDeepSummary -> StoryExecutionPlan.USE_BUILT_IN_DEEP_SUMMARY
                else -> StoryExecutionPlan.USE_OFFLINE_SUMMARY
            }
        }
    }
}

/**
 * Pure-Kotlin offline summary script generator (0đ, 0 token, zero network required).
 * Extracts high-signal narrative passages across a book's chapters and formats them into
 * TTS-ready `=== PHẦN: ... | GIỌNG: ... ===` story narration segments.
 */
object OfflineSummaryScriptGenerator {

    private val imageMarkerRegex = Regex("\\[\\[IMG:.*?]]")
    private val multiSpaceRegex = Regex("[ \\t]+")
    private val multiNewlineRegex = Regex("\n{3,}")
    private val sentenceSplitRegex = Regex("(?<=[.!?…])\\s+")

    fun cleanSourceText(raw: String): String = raw
        .replace(imageMarkerRegex, " ")
        .replace("\r\n", "\n")
        .replace("\r", "\n")
        .replace(multiSpaceRegex, " ")
        .replace(multiNewlineRegex, "\n\n")
        .trim()

    fun generateFromChapters(
        bookTitle: String,
        author: String,
        chapters: List<Pair<String, String>>,
        styleMode: String
    ): String {
        val cleanedChapters = chapters.mapNotNull { (title, content) ->
            val cleanBody = cleanSourceText(content)
            if (cleanBody.length < 25) null
            else title.trim().ifBlank { "Phần nội dung" } to cleanBody
        }

        if (cleanedChapters.isEmpty()) {
            throw IllegalStateException(
                "Cuốn sách này chưa có nội dung chữ để tóm tắt (ví dụ file PDF dạng ảnh scan). Hãy chọn sách có văn bản hoặc dùng bản Tóm tắt Sâu."
            )
        }

        val (targetSections, targetCharsPerSection, toneStyle) = when (styleMode) {
            StoryStyleMode.VAN_VO_QUICK -> Triple(4, 650, "clear, engaging Vietnamese storytelling")
            StoryStyleMode.VAN_VO_DEEP -> Triple(8, 1050, "deep, expressive Vietnamese storytelling")
            StoryStyleMode.BEDTIME_CALM -> Triple(5, 780, "slow, calm, warm bedtime Vietnamese storytelling")
            else -> Triple(6, 850, "warm, thoughtful, natural Vietnamese storytelling")
        }

        val safeTitle = bookTitle.trim().ifBlank { "Tác phẩm này" }
        val safeAuthor = author.trim().takeIf { it.isNotBlank() && !it.equals("Khuyết danh", true) }

        val grouped = groupChapters(cleanedChapters, targetSections)
        val out = StringBuilder()

        // Intro section
        out.appendLine("=== PHẦN: Mở đầu — $safeTitle | GIỌNG: warm, intriguing Vietnamese storytelling ===")
        val introLead = buildString {
            append("Chào mừng bạn đến với bản tóm tắt kể chuyện của tác phẩm $safeTitle")
            if (safeAuthor != null) append(", của tác giả $safeAuthor")
            append(". ")
            append("Cuốn sách gồm ${cleanedChapters.size} phần nội dung chính. ")
            append("Hãy cùng đi qua những diễn biến, ý tưởng và khoảnh khắc nổi bật nhất của tác phẩm này.")
        }
        out.appendLine(introLead)
        out.appendLine()

        // Body sections across the entire book arc
        grouped.forEachIndexed { idx, group ->
            val sectionTitle = buildSectionTitle(idx, grouped.size, group)
            val sectionTone = when {
                idx == grouped.lastIndex -> "reflective, emotional Vietnamese storytelling"
                idx == grouped.lastIndex - 1 && grouped.size >= 4 -> "dramatic, expressive Vietnamese storytelling"
                else -> toneStyle
            }
            val combinedText = group.joinToString("\n\n") { it.second }
            val excerpt = extractBestPassages(combinedText, maxChars = targetCharsPerSection)
            if (excerpt.isNotBlank()) {
                out.appendLine("=== PHẦN: $sectionTitle | GIỌNG: $sectionTone ===")
                out.appendLine(excerpt)
                out.appendLine()
            }
        }

        // Closing reflection
        out.appendLine("=== PHẦN: Tổng kết & Dư âm | GIỌNG: slow, reflective, calm Vietnamese storytelling ===")
        out.appendLine(
            "Đó là bức tranh toàn cảnh và những điểm nhấn cốt lõi nhất của $safeTitle. " +
                "Bạn có thể mở lại trình đọc bất cứ lúc nào để thưởng thức trọn vẹn từng câu chữ nguyên tác, " +
                "hoặc nạp Google AI Studio API Key miễn phí trong Cài đặt để AI phân tích và bình luận sâu hơn nữa."
        )

        return out.toString().trim()
    }

    fun generateFromRawText(
        bookTitle: String,
        author: String,
        rawText: String,
        styleMode: String
    ): String {
        val clean = cleanSourceText(rawText)
        if (clean.length < 25) {
            throw IllegalStateException(
                "Cuốn sách này chưa có nội dung chữ để tóm tắt (ví dụ file PDF dạng ảnh scan)."
            )
        }
        // Split raw text into pseudo-chapters if no explicit chapters provided
        val chunkSize = (clean.length / 5).coerceIn(1200, 12_000)
        val parts = clean.chunked(chunkSize).mapIndexed { idx, chunk ->
            "Phần ${idx + 1}" to chunk
        }
        return generateFromChapters(bookTitle, author, parts, styleMode)
    }

    private fun groupChapters(
        chapters: List<Pair<String, String>>,
        maxGroups: Int
    ): List<List<Pair<String, String>>> {
        if (chapters.size <= maxGroups) {
            return chapters.map { listOf(it) }
        }
        val groupSize = ceil(chapters.size.toDouble() / maxGroups.toDouble()).toInt().coerceAtLeast(1)
        return chapters.chunked(groupSize)
    }

    private fun buildSectionTitle(
        groupIndex: Int,
        totalGroups: Int,
        group: List<Pair<String, String>>
    ): String {
        val firstTitle = group.first().first
            .replace(Regex("^#+\\s*"), "")
            .trim()
            .take(64)
        return if (group.size == 1) {
            firstTitle
        } else {
            val lastTitle = group.last().first.replace(Regex("^#+\\s*"), "").trim().take(28)
            if (firstTitle.length <= 28 && lastTitle.isNotBlank() && lastTitle != firstTitle) {
                "Hồi ${groupIndex + 1}/$totalGroups: $firstTitle — $lastTitle"
            } else {
                "Hồi ${groupIndex + 1}/$totalGroups: $firstTitle"
            }
        }
    }

    private fun extractBestPassages(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text.trim()

        val paragraphs = text.split(Regex("\n{2,}"))
            .map { it.trim() }
            .filter { it.length >= 20 }

        if (paragraphs.isEmpty()) return text.take(maxChars).trim()

        // Split into candidate sentences keeping their original sequence order
        data class Candidate(val order: Int, val text: String, val score: Double)

        val candidates = mutableListOf<Candidate>()
        var orderIdx = 0
        paragraphs.forEachIndexed { pIdx, para ->
            val sentences = sentenceSplitRegex.split(para)
                .map { it.trim() }
                .filter { it.length >= 18 }
            val safeSentences = if (sentences.isEmpty()) listOf(para) else sentences
            safeSentences.forEachIndexed { sIdx, sentence ->
                val clamped = if (sentence.length > 420) sentence.take(417).trimEnd() + "..." else sentence
                var score = 1.0
                // Prefer well-formed narrative sentences (55..240 chars)
                if (clamped.length in 55..240) score += 2.0
                else if (clamped.length in 30..320) score += 1.0
                // Boost chapter opening & closing sentences
                if (pIdx == 0 && sIdx == 0) score += 3.0
                if (pIdx == paragraphs.lastIndex && sIdx == safeSentences.lastIndex) score += 2.0
                // Boost dialogue, dramatic emphasis, and core concepts
                if (clamped.contains('"') || clamped.contains('“') || clamped.contains('—')) score += 0.9
                if (clamped.contains('?') || clamped.contains('!')) score += 0.6
                candidates.add(Candidate(orderIdx++, clamped, score))
            }
        }

        if (candidates.isEmpty()) return text.take(maxChars).trim()

        // Pick highest-scoring sentences up to budget, then restore narrative chronological order
        val selected = mutableListOf<Candidate>()
        var usedChars = 0
        for (c in candidates.sortedByDescending { it.score }) {
            if (usedChars + c.text.length + 2 <= maxChars || selected.isEmpty()) {
                selected.add(c)
                usedChars += c.text.length + 2
            }
            if (usedChars >= maxChars) break
        }

        return selected
            .sortedBy { it.order }
            .joinToString(" ") { it.text }
            .trim()
    }
}
