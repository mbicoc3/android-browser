package com.example.feature.browser.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPasteGo
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.R
import com.example.core.common.SearchEngine
import com.example.core.network.FaviconHtmlParser
import com.example.core.ui.theme.OrbitAlphas
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitElevations
import com.example.core.ui.theme.OrbitLineHeights
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSizes
import com.example.core.ui.theme.OrbitTextStyles
import com.example.core.ui.components.OrbitControlTokens
import com.example.core.ui.components.OrbitSearchEngineIcon
import com.example.core.ui.components.OrbitSearchEngineMenu
import com.example.core.ui.components.OrbitSearchPillSurface
import com.example.core.ui.components.rememberSynchronizedTextFieldState
import com.example.core.ui.theme.OrbitDarkOnSurface
import com.example.core.ui.theme.OrbitDarkOnSurfaceVariant
import com.example.core.ui.theme.OrbitDarkOutline
import com.example.core.ui.theme.OrbitDarkSurface
import com.example.core.ui.theme.OrbitIncognitoPurple
import com.example.core.ui.theme.OrbitIncognitoSurface
import com.example.core.ui.theme.OrbitLightOnSurface
import com.example.core.ui.theme.OrbitLightOnSurfaceVariant
import com.example.core.ui.theme.OrbitLightOutline
import com.example.core.ui.theme.OrbitLightSurfaceVariant
import com.example.core.ui.theme.OrbitSpacing
import com.example.core.ui.theme.OrbitSpeedDialDarkInk
import com.example.feature.browser.model.SpeedDialShortcut
import java.io.File

@Composable
internal fun StartPageHeaderRow(
    isIncognito: Boolean,
    isDarkTheme: Boolean,
    isLightSolidSurface: Boolean,
    onAvatarClick: () -> Unit,
    onToggleIncognito: () -> Unit,
    onCustomizeClick: () -> Unit
) {
    val pillForeground = if (isDarkTheme || isIncognito) OrbitDarkOnSurface else OrbitLightOnSurface
    val customizeColor = if (isLightSolidSurface) OrbitLightOnSurface else Color.White
    val pillBg = when {
        isIncognito -> OrbitIncognitoSurface
        isDarkTheme -> OrbitDarkSurface
        else -> OrbitLightSurfaceVariant
    }
    val pillBorder = when {
        isIncognito -> OrbitIncognitoPurple.copy(alpha = 0.68f)
        isDarkTheme -> OrbitDarkOutline
        else -> OrbitLightOutline
    }
    val toggleDesc = stringResource(R.string.start_toggle_incognito_desc)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = OrbitSpacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                onClick = onAvatarClick,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(38.dp)
                    .testTag("start_avatar_button"),
                shape = CircleShape,
                color = pillBg,
                border = BorderStroke(1.2.dp, pillBorder)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isIncognito) Icons.Outlined.Security else Icons.Outlined.Person,
                        contentDescription = stringResource(R.string.vault_title),
                        tint = if (isIncognito) OrbitIncognitoPurple else pillForeground,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Surface(
                onClick = onToggleIncognito,
                shape = OrbitShapeTokens.GroupCard,
                color = if (isIncognito) OrbitIncognitoPurple.copy(alpha = 0.18f) else pillBg,
                border = BorderStroke(if (isIncognito) 1.2.dp else OrbitBorders.Hairline, pillBorder),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .semantics {
                        contentDescription = toggleDesc
                        role = Role.Switch
                    }
                    .testTag("start_status_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Security,
                        contentDescription = null,
                        tint = if (isIncognito) OrbitIncognitoPurple else pillForeground.copy(alpha = OrbitAlphas.ActiveBorder),
                        modifier = Modifier.size(OrbitSizes.IconAction)
                    )
                    Text(
                        text = stringResource(
                            if (isIncognito) R.string.start_incognito_on else R.string.start_incognito_off
                        ),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isIncognito) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (isIncognito) OrbitDarkOnSurface else pillForeground
                    )
                }
            }
        }

        IconButton(
            onClick = onCustomizeClick,
            modifier = Modifier.testTag("start_customize_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Tune,
                contentDescription = stringResource(R.string.customize_title),
                tint = customizeColor
            )
        }
    }
}

@Composable
internal fun FloatingStartSearchPill(
    query: String,
    isFocused: Boolean,
    cursorEndRequestId: Int,
    isIncognito: Boolean,
    isDarkTheme: Boolean,
    searchEngine: SearchEngine,
    focusRequester: FocusRequester,
    onTextChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onSubmit: (String) -> Unit,
    onEngineIconClick: () -> Unit,
    onSelectSearchEngine: ((SearchEngine) -> Unit)? = null,
    onPasteAndGo: () -> Unit
) {
    val useDarkPill = isDarkTheme || isIncognito
    val pillBackground = when {
        isIncognito -> OrbitIncognitoSurface
        isDarkTheme -> OrbitDarkSurface
        else -> OrbitLightSurfaceVariant
    }
    val textColor = if (useDarkPill) OrbitDarkOnSurface else OrbitLightOnSurface
    val hintColor = if (useDarkPill) OrbitDarkOnSurfaceVariant else OrbitLightOnSurfaceVariant
    val defaultBorder = when {
        isIncognito -> OrbitIncognitoPurple.copy(alpha = 0.48f)
        isDarkTheme -> OrbitDarkOutline
        else -> OrbitLightOutline
    }
    val activeAccent = when {
        isIncognito -> OrbitIncognitoPurple
        isDarkTheme -> OrbitDarkOnSurface
        else -> OrbitLightOnSurface
    }
    var showEngineMenu by remember { mutableStateOf(false) }

    val textSync = rememberSynchronizedTextFieldState(
        externalText = query,
        isFocused = isFocused,
        onTextChange = onTextChange,
        cursorEndRequestId = cursorEndRequestId,
        selectAllOnFocusGain = true
    )

    OrbitSearchPillSurface(
        focused = isFocused,
        height = OrbitControlTokens.StartSearchHeight,
        shape = CircleShape,
        containerColor = pillBackground,
        borderColor = defaultBorder,
        focusedBorderColor = activeAccent,
        shadowElevation = if (useDarkPill) OrbitElevations.FabPressed else OrbitElevations.Subtle,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                val engineDesc = stringResource(R.string.search_engine_selector_desc, searchEngine.displayName)
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(CircleShape)
                        .clickable {
                            if (onSelectSearchEngine != null) {
                                showEngineMenu = true
                            } else {
                                onEngineIconClick()
                            }
                        }
                        .padding(horizontal = 8.dp)
                        .testTag("start_search_engine_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    OrbitSearchEngineIcon(
                        searchEngine = searchEngine,
                        tint = if (isIncognito) OrbitIncognitoPurple else textColor,
                        contentDescription = engineDesc,
                        modifier = Modifier.size(19.dp)
                    )
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = null,
                        tint = hintColor.copy(alpha = 0.8f),
                        modifier = Modifier.size(13.dp)
                    )
                }

                if (onSelectSearchEngine != null) {
                    OrbitSearchEngineMenu(
                        expanded = showEngineMenu,
                        activeEngine = searchEngine,
                        onDismissRequest = { showEngineMenu = false },
                        onSelectEngine = onSelectSearchEngine,
                        menuTestTag = "start_search_engine_menu",
                        optionTagPrefix = "start_search_engine_option_"
                    )
                }
            }

            Spacer(modifier = Modifier.width(2.dp))

            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (textSync.state.text.isEmpty()) {
                    Text(
                        text = stringResource(R.string.omnibox_placeholder),
                        style = MaterialTheme.typography.bodyLarge,
                        color = hintColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    state = textSync.state,
                    inputTransformation = textSync.inputTransformation,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor),
                    cursorBrush = SolidColor(activeAccent),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Go
                    ),
                    onKeyboardAction = KeyboardActionHandler {
                        onSubmit(textSync.state.text.toString())
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { onFocusChange(it.isFocused) }
                        .testTag("start_page_search_input")
                )
            }

            if (textSync.state.text.isNotEmpty() || query.isNotEmpty()) {
                IconButton(
                    onClick = { textSync.clear() },
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("start_search_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.action_clear),
                        tint = hintColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = { onSubmit(textSync.state.text.toString()) },
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("start_search_go_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = stringResource(R.string.omnibox_action_go),
                        tint = textColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                IconButton(
                    onClick = onPasteAndGo,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("start_paste_and_go")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentPasteGo,
                        contentDescription = stringResource(R.string.omnibox_action_paste_go),
                        tint = textColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SpeedDialTile(
    shortcut: SpeedDialShortcut,
    isLightSolidSurface: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val labelColor = if (isLightSolidSurface) OrbitLightOnSurface else Color.White
    val iconFile = remember(shortcut.iconPath, shortcut.iconUpdatedAt) {
        shortcut.iconPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() && it.length() > 100L }
    }
    val fileLength = iconFile?.length() ?: 0L
    val fileLastModified = iconFile?.lastModified() ?: 0L
    var iconLoadFailed by remember(shortcut.iconPath, shortcut.iconUpdatedAt, fileLength, fileLastModified) {
        mutableStateOf(false)
    }
    val showExtractedIcon = iconFile != null && !iconLoadFailed
    val imageRequest = remember(iconFile?.absolutePath, shortcut.iconUpdatedAt, fileLength, fileLastModified) {
        iconFile?.let { file ->
            val cacheKey = "${file.absolutePath}:${shortcut.iconUpdatedAt}:$fileLength:$fileLastModified"
            ImageRequest.Builder(context)
                .data(file)
                .memoryCacheKey(cacheKey)
                .diskCachePolicy(CachePolicy.DISABLED)
                .crossfade(true)
                .build()
        }
    }
    val firstLetter = remember(shortcut.title, shortcut.url) {
        FaviconHtmlParser.extractFirstLetterBadge(shortcut.title, shortcut.url)
    }

    Column(
        modifier = modifier
            .height(OrbitSizes.SpeedDialTileHeight)
            .clip(OrbitShapeTokens.Tile)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(vertical = 2.dp)
            .testTag("speed_dial_${shortcut.title.lowercase().replace(" ", "_")}"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier.size(OrbitSizes.SpeedDialTileBox),
            shape = OrbitShapeTokens.Card,
            color = if (showExtractedIcon) Color.White else shortcut.accentColor,
            border = if (showExtractedIcon) {
                if (isLightSolidSurface) BorderStroke(OrbitBorders.Subtle, OrbitLightOutline) else null
            } else {
                BorderStroke(OrbitBorders.Standard, Color.White.copy(alpha = OrbitAlphas.SubtleWhiteBorder))
            },
            shadowElevation = if (isLightSolidSurface) OrbitElevations.Subtle else OrbitElevations.TileRaised
        ) {
            if (showExtractedIcon && imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = shortcut.title,
                    contentScale = ContentScale.Crop,
                    onError = { iconLoadFailed = true },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    val letterColor = if (shortcut.accentColor.luminance() > 0.6f) {
                        OrbitSpeedDialDarkInk
                    } else {
                        Color.White
                    }
                    Text(
                        text = firstLetter,
                        style = OrbitTextStyles.SpeedDialBadge,
                        color = letterColor,
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        val labelStyle = if (isLightSolidSurface) {
            MaterialTheme.typography.labelMedium
        } else {
            MaterialTheme.typography.labelMedium.copy(
                shadow = Shadow(
                    color = Color.Black.copy(alpha = OrbitAlphas.ScrimShadow),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 4f
                )
            )
        }
        Text(
            text = shortcut.title,
            style = labelStyle,
            color = labelColor,
            maxLines = 2,
            lineHeight = OrbitLineHeights.Caption,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun AddShortcutTile(
    isDarkTheme: Boolean,
    isLightSolidSurface: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tileSurface = if (isDarkTheme) OrbitDarkSurface else OrbitLightSurfaceVariant
    val tileBorder = if (isDarkTheme) OrbitDarkOutline else OrbitLightOutline
    val iconColor = if (isDarkTheme) OrbitDarkOnSurface else OrbitLightOnSurface
    val labelColor = if (isLightSolidSurface) OrbitLightOnSurface else Color.White

    Column(
        modifier = modifier
            .height(OrbitSizes.SpeedDialTileHeight)
            .clip(OrbitShapeTokens.Tile)
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp)
            .testTag("speed_dial_add_button"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier.size(OrbitSizes.SpeedDialTileBox),
            shape = OrbitShapeTokens.Card,
            color = tileSurface,
            border = BorderStroke(OrbitBorders.Standard, tileBorder)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = stringResource(R.string.action_add),
                    tint = iconColor,
                    modifier = Modifier.size(OrbitSizes.IconLarge)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.action_add),
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            maxLines = 1,
            textAlign = TextAlign.Center
        )
    }
}
