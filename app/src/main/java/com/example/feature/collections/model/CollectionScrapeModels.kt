package com.example.feature.collections.model

import androidx.compose.runtime.Immutable

@Immutable
data class ScrapedImageCandidate(
    val imageUrl: String,
    val title: String,
    val sourcePageUrl: String,
    val depth: Int = 0,
    val score: Int = 0
)

@Immutable
sealed interface CollectionScrapeState {
    data object Idle : CollectionScrapeState

    data class Scraping(
        val rootUrl: String,
        val pagesScanned: Int,
        val foundCount: Int
    ) : CollectionScrapeState

    data class Results(
        val rootUrl: String,
        val candidates: List<ScrapedImageCandidate>,
        val pagesScanned: Int
    ) : CollectionScrapeState

    data class Error(
        val rootUrl: String,
        val message: String
    ) : CollectionScrapeState
}
