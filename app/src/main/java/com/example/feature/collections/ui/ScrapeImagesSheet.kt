package com.example.feature.collections.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSegmentPill
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.components.rememberOrbitSurfacePalette
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.collections.model.CollectionScrapeState
import com.example.feature.collections.model.ScrapedImageCandidate
import com.example.feature.collections.repository.ImageCollectionRepository

@Composable
internal fun ScrapeImagesSheet(
    scrapeState: CollectionScrapeState,
    existingCollections: List<String>,
    onStartScrape: (String) -> Unit,
    onRetryScrape: (String) -> Unit,
    onSaveSelected: (List<ScrapedImageCandidate>, String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = rememberOrbitSurfacePalette()

    OrbitModalBottomSheet(onDismissRequest = onDismiss) {
        OrbitSheetHeader(
            title = stringResource(R.string.collections_deep_scrape),
            icon = Icons.Outlined.AutoAwesome
        )

        when (scrapeState) {
            is CollectionScrapeState.Idle -> {
                var urlInput by remember { mutableStateOf("") }
                OrbitTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = stringResource(R.string.collections_field_source_url),
                    placeholder = "https://example.com/gallery",
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Link,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.testTag("scrape_sheet_url_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OrbitSecondaryButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    OrbitPrimaryButton(
                        text = stringResource(R.string.collections_start_scrape),
                        icon = Icons.Outlined.AutoAwesome,
                        enabled = urlInput.isNotBlank(),
                        onClick = { onStartScrape(urlInput) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("scrape_sheet_start_button")
                    )
                }
            }

            is CollectionScrapeState.Scraping -> {
                val host = remember(scrapeState.rootUrl) {
                    UrlUtils.extractHost(scrapeState.rootUrl).ifBlank { scrapeState.rootUrl }
                }
                Text(
                    text = host,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OrbitBadgeChip(text = "${scrapeState.pagesScanned} pages")
                    OrbitBadgeChip(text = "${scrapeState.foundCount} images")
                }
                OrbitSecondaryButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("scrape_sheet_cancel_button")
                )
            }

            is CollectionScrapeState.Error -> {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BrokenImage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = scrapeState.message,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OrbitSecondaryButton(
                        text = stringResource(R.string.action_close),
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    OrbitPrimaryButton(
                        text = stringResource(R.string.collections_retry),
                        onClick = { onRetryScrape(scrapeState.rootUrl) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("scrape_sheet_retry_button")
                    )
                }
            }

            is CollectionScrapeState.Results -> {
                var selectedUrls by remember(scrapeState.rootUrl, scrapeState.candidates) {
                    mutableStateOf<Set<String>>(scrapeState.candidates.map { it.imageUrl }.toSet())
                }
                var folderName by remember { mutableStateOf(ImageCollectionRepository.DEFAULT_COLLECTION) }
                val folderSuggestions = remember(existingCollections) {
                    (listOf(ImageCollectionRepository.DEFAULT_COLLECTION) +
                        existingCollections.filter { it != "All" }).distinct()
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OrbitBadgeChip(text = "${scrapeState.candidates.size} images")
                    OrbitBadgeChip(text = "${scrapeState.pagesScanned} pages")
                    Box(modifier = Modifier.weight(1f))
                    OrbitActionPill(
                        label = stringResource(R.string.collections_select_all),
                        onClick = {
                            selectedUrls = scrapeState.candidates.mapTo(HashSet()) { it.imageUrl }
                        },
                        modifier = Modifier.testTag("scrape_select_all_button")
                    )
                    OrbitActionPill(
                        label = stringResource(R.string.collections_select_none),
                        onClick = { selectedUrls = emptySet() },
                        modifier = Modifier.testTag("scrape_select_none_button")
                    )
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 240.dp)
                        .testTag("scrape_results_grid"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(vertical = 2.dp)
                ) {
                    items(
                        items = scrapeState.candidates,
                        key = { it.imageUrl },
                        contentType = { "scrape_candidate" }
                    ) { candidate ->
                        val isSelected = candidate.imageUrl in selectedUrls
                        Surface(
                            shape = OrbitShapeTokens.Control,
                            border = BorderStroke(
                                width = if (isSelected) OrbitBorders.HighlightedCard else OrbitBorders.Hairline,
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface else palette.hairline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(96.dp)
                                .clip(OrbitShapeTokens.Control)
                                .clickable {
                                    selectedUrls = if (isSelected) {
                                        selectedUrls - candidate.imageUrl
                                    } else {
                                        selectedUrls + candidate.imageUrl
                                    }
                                }
                                .testTag("scrape_candidate_${candidate.imageUrl.hashCode()}")
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                TemporaryThumbnailPreview(
                                    imageUrl = candidate.imageUrl,
                                    contentDescription = candidate.title,
                                    maxDimensionPx = 220,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                if (candidate.depth > 0) {
                                    OrbitBadgeChip(
                                        text = "L${candidate.depth}",
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(4.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(5.dp)
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.onSurface
                                            else palette.canvas.copy(alpha = 0.78f)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.surface,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                OrbitTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = stringResource(R.string.collections_field_folder),
                    modifier = Modifier.testTag("scrape_folder_input")
                )

                if (folderSuggestions.size > 1) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        contentPadding = PaddingValues(vertical = 2.dp)
                    ) {
                        items(folderSuggestions, key = { it }) { folder ->
                            OrbitSegmentPill(
                                label = folder,
                                selected = folderName.equals(folder, ignoreCase = true),
                                onClick = { folderName = folder }
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    OrbitSecondaryButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                    val chosen = scrapeState.candidates.filter { it.imageUrl in selectedUrls }
                    OrbitPrimaryButton(
                        text = stringResource(R.string.collections_save_selected, chosen.size),
                        enabled = chosen.isNotEmpty(),
                        onClick = { onSaveSelected(chosen, folderName) },
                        modifier = Modifier
                            .weight(1.4f)
                            .testTag("collections_scrape_save_button")
                    )
                }
            }
        }
    }
}
