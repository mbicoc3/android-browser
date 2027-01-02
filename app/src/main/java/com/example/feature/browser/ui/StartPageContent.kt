package com.example.feature.browser.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.common.OrbitClipboardHelper
import com.example.core.common.SearchEngine
import com.example.core.common.UrlUtils
import com.example.core.datastore.AppThemeMode
import com.example.core.datastore.DEFAULT_SPEED_DIAL_COLLECTIONS
import com.example.core.datastore.DEFAULT_START_WALLPAPER_URL
import com.example.core.datastore.StartBackgroundMode
import com.example.core.navigation.BrowserRoutes
import com.example.core.ui.components.OrbitControlTokens
import com.example.core.ui.theme.LocalOrbitWindowInfo
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitDarkOutline
import com.example.core.ui.theme.OrbitDarkSolidStartBg
import com.example.core.ui.theme.OrbitIncognitoSurface
import com.example.core.ui.theme.OrbitLightDotInactive
import com.example.core.ui.theme.OrbitLightOnSurface
import com.example.core.ui.theme.OrbitLightOutline
import com.example.core.ui.theme.OrbitLightSolidStartBg
import com.example.core.ui.theme.OrbitMotion
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitWallpaperScrimBottom
import com.example.core.ui.theme.OrbitWallpaperScrimLow
import com.example.core.ui.theme.OrbitWallpaperScrimMid
import com.example.core.ui.theme.OrbitWallpaperScrimTop
import com.example.core.ui.theme.isOrbitDarkTheme
import com.example.feature.browser.model.OmniboxLocalMatch
import com.example.feature.browser.model.SpeedDialShortcut
import kotlinx.coroutines.launch
import java.io.File

private sealed interface GridSlot {
    data class Shortcut(val item: SpeedDialShortcut) : GridSlot
    data object AddButton : GridSlot
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StartPageContent(
    isIncognito: Boolean,
    themeMode: AppThemeMode,
    backgroundMode: StartBackgroundMode,
    wallpaperUri: String,
    searchEngine: SearchEngine,
    blockTrackers: Boolean,
    omniboxText: String,
    isOmniboxFocused: Boolean,
    cursorEndRequestId: Int,
    suggestions: List<String>,
    localMatches: List<OmniboxLocalMatch>,
    speedDialItems: List<SpeedDialShortcut>,
    collectionNames: List<String>,
    focusRequester: FocusRequester,
    bottomBarPadding: Dp = 0.dp,
    onOmniboxTextChange: (String) -> Unit,
    onOmniboxFocusChange: (Boolean) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onCycleSearchEngine: () -> Unit,
    onToggleIncognito: () -> Unit = {},
    onSelectSearchEngine: ((SearchEngine) -> Unit)? = null,
    onShortcutClick: (String) -> Unit,
    onAddShortcut: (title: String, url: String, collectionIndex: Int) -> Unit,
    onEditShortcut: (id: Long, title: String, url: String, collectionIndex: Int) -> Unit,
    onMoveShortcut: (Long, Int) -> Unit,
    onRefreshShortcutIcon: (Long, String) -> Unit,
    onDeleteShortcut: (Long) -> Unit,
    onRenameCollection: (Int, String) -> Unit,
    onNavigateToRoute: (String) -> Unit,
    multiPurposeCallbacks: OmniboxMultiPurposeCallbacks,
    modifier: Modifier = Modifier
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var addTargetCollection by remember { mutableIntStateOf(0) }
    var shortcutToInspect by remember { mutableStateOf<SpeedDialShortcut?>(null) }
    var shortcutToEdit by remember { mutableStateOf<SpeedDialShortcut?>(null) }
    var collectionToRename by remember { mutableStateOf<Int?>(null) }

    val normalizedCollections = remember(collectionNames) {
        if (collectionNames.size >= 4) collectionNames.take(4) else DEFAULT_SPEED_DIAL_COLLECTIONS
    }
    val pagerState = rememberPagerState(pageCount = { normalizedCollections.size })
    val coroutineScope = rememberCoroutineScope()

    val context = LocalContext.current
    val density = LocalDensity.current
    val isDarkTheme = isOrbitDarkTheme(themeMode)
    val isLightSolidSurface = backgroundMode == StartBackgroundMode.SOLID && !isDarkTheme && !isIncognito
    val clipboardManager = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val isEmptyText = omniboxText.isEmpty()
    val hasClipboardText = remember(isOmniboxFocused, isEmptyText) {
        if (isOmniboxFocused && isEmptyText) {
            OrbitClipboardHelper.hasClipboardText(context, clipboardManager)
        } else {
            false
        }
    }
    val focusProgress by animateFloatAsState(
        targetValue = if (isOmniboxFocused) 1f else 0f,
        animationSpec = tween(
            durationMillis = OrbitMotion.EmphasizedMs,
            easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
        ),
        label = "start_search_focus_progress"
    )
    var headerHeightPx by remember { mutableIntStateOf(with(density) { 56.dp.roundToPx() }) }
    val liveImeBottomDp = with(density) { WindowInsets.ime.getBottom(density).toDp() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (isOmniboxFocused) {
                    Modifier.pointerInput(Unit) {
                        detectTapGestures { focusManager.clearFocus() }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        val windowInfo = LocalOrbitWindowInfo.current
        val speedDialCols = when {
            maxWidth >= 900.dp -> 7
            maxWidth >= 600.dp -> 6
            else -> windowInfo.speedDialColumns.coerceAtLeast(5)
        }
        val isCompactHeight = maxHeight < 480.dp || windowInfo.isCompactHeight
        val headerHeightDp = with(density) { headerHeightPx.toDp() }
        val searchGapTop = if (isCompactHeight) OrbitSpacing.xs else OrbitSpacing.md
        val searchToPagerGap = if (isCompactHeight) OrbitSpacing.sm else OrbitSpacing.lg
        val dotsBlockHeight = 26.dp
        val groupedShortcuts = remember(speedDialItems, normalizedCollections) {
            (0 until normalizedCollections.size).map { colIdx ->
                speedDialItems.filter { it.collectionIndex == colIdx }
            }
        }
        val maxCollectionRows = remember(groupedShortcuts, speedDialCols, isCompactHeight) {
            val maxRowsCap = if (isCompactHeight) 2 else 3
            groupedShortcuts.maxOfOrNull { items ->
                val slotCount = items.size + 1
                (slotCount + speedDialCols - 1) / speedDialCols
            }?.coerceIn(if (isCompactHeight) 1 else 2, maxRowsCap) ?: if (isCompactHeight) 1 else 2
        }
        val uniformPagerHeight = remember(maxCollectionRows) {
            (94.dp * maxCollectionRows) + (14.dp * (maxCollectionRows - 1)) + 8.dp
        }
        val pagerFooterHeight = uniformPagerHeight + 10.dp + dotsBlockHeight + OrbitSpacing.lg + bottomBarPadding
        val focusedSearchTop = headerHeightDp + searchGapTop
        val unfocusedSearchTop = if (isCompactHeight) {
            focusedSearchTop
        } else {
            (maxHeight - pagerFooterHeight - searchToPagerGap - OrbitControlTokens.StartSearchHeight)
                .coerceAtLeast(focusedSearchTop)
        }
        val currentSearchTop = lerp(unfocusedSearchTop, focusedSearchTop, focusProgress)
        val focusedPanelMaxHeight = (
            maxHeight - focusedSearchTop - OrbitControlTokens.StartSearchHeight - OrbitSpacing.sm - liveImeBottomDp - OrbitSpacing.md
            ).coerceIn(140.dp, 420.dp)
        val searchMaxWidth = if (maxWidth >= 700.dp) 640.dp else 560.dp
        val pagerMaxWidth = if (maxWidth >= 700.dp) 880.dp else maxWidth

        if (backgroundMode == StartBackgroundMode.SOLID) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        when {
                            isIncognito -> OrbitIncognitoSurface
                            isDarkTheme -> OrbitDarkSolidStartBg
                            else -> OrbitLightSolidStartBg
                        }
                    )
            )
        } else {
            val resolvedSource: Any = remember(wallpaperUri) {
                val target = wallpaperUri.ifBlank { DEFAULT_START_WALLPAPER_URL }
                if (target.startsWith("/")) File(target) else target
            }
            AsyncImage(
                model = resolvedSource,
                contentDescription = null,
                placeholder = painterResource(id = R.drawable.img_home_hero_1795536368553),
                error = painterResource(id = R.drawable.img_home_hero_1795536368553),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            val wallpaperScrimBrush = remember {
                Brush.verticalGradient(
                    0.0f to OrbitWallpaperScrimTop,
                    0.48f to OrbitWallpaperScrimMid,
                    0.78f to OrbitWallpaperScrimLow,
                    1.0f to OrbitWallpaperScrimBottom
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(wallpaperScrimBrush)
            )
            if (isIncognito) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(OrbitIncognitoSurface.copy(alpha = 0.28f))
                )
            }
        }

        // Layer 1: Stable top header row (never shifts during URL bar focus or IME animation)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        headerHeightPx = size.height
                    }
                }
                .padding(horizontal = OrbitSpacing.md)
        ) {
            StartPageHeaderRow(
                isIncognito = isIncognito,
                isDarkTheme = isDarkTheme,
                isLightSolidSurface = isLightSolidSurface,
                onAvatarClick = { onNavigateToRoute(BrowserRoutes.PRIVACY_VAULT) },
                onToggleIncognito = onToggleIncognito,
                onCustomizeClick = { onNavigateToRoute(BrowserRoutes.CUSTOMIZE_HOME) }
            )
        }

        // Layer 2: Speed Dial pager smoothly fades out while search bar glides upward
        if (focusProgress < 0.99f) {
            val pagerFadeOffsetPx = with(density) { 18.dp.toPx() }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .graphicsLayer {
                        alpha = (1f - focusProgress).coerceIn(0f, 1f)
                        translationY = pagerFadeOffsetPx * focusProgress
                    }
                    .padding(horizontal = OrbitSpacing.md),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    pageSpacing = 12.dp,
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = pagerMaxWidth)
                        .height(uniformPagerHeight)
                        .testTag("speed_dial_collections_pager")
                ) { pageIndex ->
                    val pageItems = groupedShortcuts.getOrElse(pageIndex) { emptyList() }
                    val slots: List<GridSlot> = remember(pageItems) {
                        pageItems.map { GridSlot.Shortcut(it) } + GridSlot.AddButton
                    }
                    val needsPageScroll = slots.size > maxCollectionRows * speedDialCols

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .let { mod ->
                                if (needsPageScroll) mod.verticalScroll(rememberScrollState()) else mod
                            }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("speed_dial_collection_container_$pageIndex"),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        slots.chunked(speedDialCols).forEach { rowSlots ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowSlots.forEach { slot ->
                                    when (slot) {
                                        is GridSlot.Shortcut -> SpeedDialTile(
                                            shortcut = slot.item,
                                            isLightSolidSurface = isLightSolidSurface,
                                            onClick = { if (!isOmniboxFocused) onShortcutClick(slot.item.url) },
                                            onLongClick = { if (!isOmniboxFocused) shortcutToInspect = slot.item },
                                            modifier = Modifier.weight(1f)
                                        )
                                        is GridSlot.AddButton -> AddShortcutTile(
                                            isDarkTheme = isDarkTheme || isIncognito,
                                            isLightSolidSurface = isLightSolidSurface,
                                            onClick = {
                                                if (!isOmniboxFocused) {
                                                    addTargetCollection = pageIndex
                                                    showAddDialog = true
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                repeat(speedDialCols - rowSlots.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(normalizedCollections.size) { idx ->
                        val active = pagerState.currentPage == idx
                        Box(
                            modifier = Modifier
                                .size(OrbitSpacing.touchTargetMin)
                                .clip(CircleShape)
                                .combinedClickable(
                                    onClick = {
                                        coroutineScope.launch { pagerState.animateScrollToPage(idx) }
                                    },
                                    onLongClick = { collectionToRename = idx }
                                )
                                .testTag("speed_dial_collection_dot_$idx"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = if (active) 18.dp else 7.dp, height = 7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            active && isLightSolidSurface -> OrbitLightOnSurface
                                            active -> Color.White
                                            isLightSolidSurface -> OrbitLightDotInactive
                                            else -> Color.White.copy(alpha = 0.35f)
                                        }
                                    )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(OrbitSpacing.sm + bottomBarPadding))
            }
        }

        // Layer 3: Search pill smoothly glides between resting position and top focused position
        key("start_search_column") {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = OrbitSpacing.md)
                    .padding(top = currentSearchTop)
                    .widthIn(max = searchMaxWidth),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                FloatingStartSearchPill(
                    query = omniboxText,
                    isFocused = isOmniboxFocused,
                    cursorEndRequestId = cursorEndRequestId,
                    isIncognito = isIncognito,
                    isDarkTheme = isDarkTheme,
                    searchEngine = searchEngine,
                    focusRequester = focusRequester,
                    onTextChange = onOmniboxTextChange,
                    onFocusChange = onOmniboxFocusChange,
                    onSubmit = onSubmitSearch,
                    onEngineIconClick = onCycleSearchEngine,
                    onSelectSearchEngine = onSelectSearchEngine,
                    onPasteAndGo = {
                        val clip = OrbitClipboardHelper.readClipboardText(context, clipboardManager)
                        if (clip.isNotBlank()) {
                            onSubmitSearch(clip)
                        } else {
                            focusRequester.requestFocus()
                        }
                    }
                )

                val showSuggestions = isOmniboxFocused && (
                    omniboxText.isNotBlank() ||
                        suggestions.isNotEmpty() ||
                        localMatches.isNotEmpty() ||
                        hasClipboardText
                    )
                if (showSuggestions) {
                    Spacer(modifier = Modifier.height(OrbitSpacing.sm))
                    val suggestionBorder = if (isDarkTheme) OrbitDarkOutline else OrbitLightOutline
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(
                                animationSpec = spring(
                                    dampingRatio = 0.88f,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            ),
                        shape = OrbitShapeTokens.GroupCard,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(OrbitBorders.Standard, suggestionBorder)
                    ) {
                        OmniboxMultiPurposePanel(
                            query = omniboxText,
                            currentUrl = UrlUtils.START_PAGE_URL,
                            isStartPage = true,
                            isDesktopMode = false,
                            activeSearchEngine = searchEngine,
                            directImage = null,
                            localMatches = localMatches,
                            suggestions = suggestions,
                            isInputFocused = true,
                            maxPanelHeight = focusedPanelMaxHeight,
                            callbacks = multiPurposeCallbacks
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddSpeedDialDialog(
            collectionNames = normalizedCollections,
            defaultCollectionIndex = addTargetCollection,
            onDismiss = { showAddDialog = false },
            onConfirm = { title, url, collectionIdx ->
                onAddShortcut(title, url, collectionIdx)
                showAddDialog = false
            }
        )
    }

    shortcutToEdit?.let { target ->
        EditSpeedDialDialog(
            shortcut = target,
            collectionNames = normalizedCollections,
            onDismiss = { shortcutToEdit = null },
            onConfirm = { title, url, collectionIdx ->
                onEditShortcut(target.id, title, url, collectionIdx)
                shortcutToEdit = null
            }
        )
    }

    shortcutToInspect?.let { target ->
        SpeedDialShortcutActionsDialog(
            shortcut = target,
            collectionNames = normalizedCollections,
            onEdit = {
                shortcutToInspect = null
                shortcutToEdit = target
            },
            onMoveToCollection = { newCollection ->
                onMoveShortcut(target.id, newCollection)
                shortcutToInspect = null
            },
            onRefreshIcon = {
                onRefreshShortcutIcon(target.id, target.url)
                shortcutToInspect = null
            },
            onDelete = {
                onDeleteShortcut(target.id)
                shortcutToInspect = null
            },
            onDismiss = { shortcutToInspect = null }
        )
    }

    collectionToRename?.let { targetIndex ->
        RenameCollectionDialog(
            initialName = normalizedCollections.getOrElse(targetIndex) { "" },
            onConfirm = { updated ->
                onRenameCollection(targetIndex, updated)
                collectionToRename = null
            },
            onDismiss = { collectionToRename = null }
        )
    }
}
