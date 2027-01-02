package com.example.feature.reader.model

import androidx.compose.runtime.Immutable

enum class ReaderBlockType {
    HEADING_2,
    HEADING_3,
    PARAGRAPH,
    QUOTE,
    LIST_ITEM,
    CODE
}

@Immutable
data class ReaderBlock(
    val type: ReaderBlockType,
    val text: String
)

@Immutable
data class ReaderArticle(
    val title: String,
    val byline: String?,
    val siteName: String?,
    val url: String,
    val leadImageUrl: String?,
    val blocks: List<ReaderBlock>,
    val wordCount: Int,
    val estimatedReadMinutes: Int
)

enum class ReaderTheme(val label: String) {
    SYSTEM("Match"),
    LIGHT("Light"),
    SEPIA("Sepia"),
    DARK("Dark")
}

enum class ReaderFontStyle(val label: String) {
    SERIF("Serif"),
    SANS("Sans")
}

@Immutable
data class ReaderDisplaySettings(
    val theme: ReaderTheme = ReaderTheme.SYSTEM,
    val fontStyle: ReaderFontStyle = ReaderFontStyle.SERIF,
    val fontSizeSp: Float = 17f,
    val lineHeightMultiplier: Float = 1.65f
)

sealed interface ReaderLoadState {
    data object Loading : ReaderLoadState
    data class Ready(val article: ReaderArticle) : ReaderLoadState
    data class Empty(val reason: String) : ReaderLoadState
    data class Error(val message: String) : ReaderLoadState
}
