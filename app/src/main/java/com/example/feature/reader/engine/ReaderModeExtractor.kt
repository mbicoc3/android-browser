package com.example.feature.reader.engine

import com.example.core.common.UrlUtils
import com.example.feature.reader.model.ReaderArticle
import com.example.feature.reader.model.ReaderBlock
import com.example.feature.reader.model.ReaderBlockType
import org.json.JSONObject
import kotlin.math.ceil

/**
 * Pure Kotlin parser and heuristics for Reader Mode payloads returned by the
 * on-demand Orbit Companion `extract_reader` command.
 */
object ReaderModeExtractor {

    private const val MAX_BLOCKS = 400
    private const val WORDS_PER_MINUTE = 200
    private const val MIN_READABLE_WORDS = 12
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val NON_READABLE_EXTENSION_REGEX = Regex(
        "\\.(png|jpe?g|webp|gif|svg|avif|bmp|ico|pdf|zip|tar|gz|mp4|webm|mkv|mp3|wav)(\\?|#|$)",
        RegexOption.IGNORE_CASE
    )

    fun isLikelyReadablePage(url: String?): Boolean {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isBlank() || UrlUtils.isStartPage(trimmed) || UrlUtils.isOfflineArchiveUrl(trimmed)) {
            return false
        }
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return false
        }
        if (NON_READABLE_EXTENSION_REGEX.containsMatchIn(lower)) {
            return false
        }
        return true
    }

    fun parsePayload(
        rawJson: String?,
        fallbackUrl: String = "",
        fallbackTitle: String = ""
    ): ReaderArticle? {
        if (rawJson.isNullOrBlank()) return null
        val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null

        val url = json.optString("url").trim().ifBlank { fallbackUrl.trim() }
        val title = normalizeText(json.optString("title"))
            .ifBlank { normalizeText(fallbackTitle) }
            .ifBlank { UrlUtils.extractHost(url).ifBlank { "Article" } }
        val byline = normalizeText(json.optString("byline")).takeIf { it.isNotBlank() && it.length <= 120 }
        val siteName = normalizeText(json.optString("siteName"))
            .ifBlank { UrlUtils.extractHost(url).removePrefix("www.") }
            .takeIf { it.isNotBlank() }
        val leadImageUrl = json.optString("leadImageUrl").trim()
            .takeIf { it.startsWith("http://") || it.startsWith("https://") }

        val blocksArray = json.optJSONArray("blocks") ?: return null
        val parsedBlocks = ArrayList<ReaderBlock>(blocksArray.length().coerceAtMost(MAX_BLOCKS))
        var previousNormalized = ""
        var totalWords = 0

        for (i in 0 until blocksArray.length()) {
            if (parsedBlocks.size >= MAX_BLOCKS) break
            val item = blocksArray.optJSONObject(i) ?: continue
            val rawType = item.optString("type").trim().lowercase()
            val blockType = mapBlockType(rawType)
            val text = if (blockType == ReaderBlockType.CODE) {
                item.optString("text").replace("\r\n", "\n").trim()
            } else {
                normalizeText(item.optString("text"))
            }
            if (text.isBlank()) continue
            if (text.equals(title, ignoreCase = true) && parsedBlocks.isEmpty()) continue
            if (blockType != ReaderBlockType.CODE && text == previousNormalized) continue

            previousNormalized = text
            parsedBlocks.add(ReaderBlock(type = blockType, text = text))
            totalWords += countWords(text)
        }

        if (parsedBlocks.isEmpty() || totalWords < MIN_READABLE_WORDS) {
            return null
        }

        val estimatedMinutes = ceil(totalWords.toDouble() / WORDS_PER_MINUTE.toDouble())
            .toInt()
            .coerceAtLeast(1)

        return ReaderArticle(
            title = title,
            byline = byline,
            siteName = siteName,
            url = url,
            leadImageUrl = leadImageUrl,
            blocks = parsedBlocks,
            wordCount = totalWords,
            estimatedReadMinutes = estimatedMinutes
        )
    }

    fun formatPlainText(article: ReaderArticle): String {
        val sb = StringBuilder()
        sb.appendLine(article.title)
        val meta = listOfNotNull(article.siteName, article.byline).joinToString(" · ")
        if (meta.isNotBlank()) sb.appendLine(meta)
        sb.appendLine()
        for (block in article.blocks) {
            when (block.type) {
                ReaderBlockType.HEADING_2, ReaderBlockType.HEADING_3 -> {
                    sb.appendLine()
                    sb.appendLine(block.text)
                }
                ReaderBlockType.LIST_ITEM -> sb.appendLine("• ${block.text}")
                ReaderBlockType.QUOTE -> sb.appendLine("> ${block.text}")
                ReaderBlockType.CODE -> {
                    sb.appendLine(block.text)
                    sb.appendLine()
                }
                ReaderBlockType.PARAGRAPH -> {
                    sb.appendLine(block.text)
                    sb.appendLine()
                }
            }
        }
        if (article.url.isNotBlank()) {
            sb.appendLine(article.url)
        }
        return sb.toString().trim()
    }

    private fun mapBlockType(rawType: String): ReaderBlockType = when (rawType) {
        "h1", "h2" -> ReaderBlockType.HEADING_2
        "h3", "h4" -> ReaderBlockType.HEADING_3
        "blockquote", "quote" -> ReaderBlockType.QUOTE
        "li", "list_item" -> ReaderBlockType.LIST_ITEM
        "pre", "code" -> ReaderBlockType.CODE
        else -> ReaderBlockType.PARAGRAPH
    }

    private fun normalizeText(input: String?): String {
        if (input.isNullOrBlank()) return ""
        return input.replace(WHITESPACE_REGEX, " ").trim()
    }

    private fun countWords(text: String): Int {
        var count = 0
        var inWord = false
        for (ch in text) {
            if (ch.isWhitespace()) {
                inWord = false
            } else if (!inWord) {
                inWord = true
                count++
            }
        }
        return count
    }
}
