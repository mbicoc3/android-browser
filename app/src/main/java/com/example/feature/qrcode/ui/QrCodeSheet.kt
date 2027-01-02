package com.example.feature.qrcode.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitModalBottomSheet
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSheetHeader
import com.example.core.ui.theme.OrbitBorders
import com.example.core.ui.theme.OrbitShapeTokens
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.qrcode.engine.QrCodeEngine
import com.example.feature.qrcode.engine.QrPayload
import com.example.feature.qrcode.engine.QrPayloadKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class QrSheetTab {
    SCAN,
    CREATE
}

@Composable
fun QrCodeSheet(
    initialUrl: String,
    initialTab: QrSheetTab = QrSheetTab.SCAN,
    onOpenUrl: (String) -> Unit,
    onOpenUrlInNewTab: (String) -> Unit,
    onSearchText: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onShareText: (String) -> Unit,
    onNotify: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(initialTab) }
    var decodedPayload by remember { mutableStateOf<QrPayload?>(null) }
    var generatorText by remember(initialUrl) {
        mutableStateOf(if (UrlUtils.isStartPage(initialUrl)) "" else initialUrl)
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                QrCodeEngine.decodeQrFromUri(context, uri)
            }
            if (!decoded.isNullOrBlank()) {
                decodedPayload = QrCodeEngine.classifyPayload(decoded)
            } else {
                onNotify(context.getString(R.string.qr_no_code_in_image))
            }
        }
    }

    OrbitModalBottomSheet(
        onDismissRequest = onDismiss,
        scrollable = true,
        modifier = Modifier.testTag("qr_code_sheet")
    ) {
        OrbitSheetHeader(
            title = stringResource(R.string.qr_sheet_title),
            icon = Icons.Outlined.QrCode2
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(OrbitShapeTokens.Pill)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            QrTabPill(
                label = stringResource(R.string.qr_tab_scan),
                icon = Icons.Outlined.QrCodeScanner,
                selected = activeTab == QrSheetTab.SCAN,
                onClick = { activeTab = QrSheetTab.SCAN },
                modifier = Modifier
                    .weight(1f)
                    .testTag("qr_tab_scan")
            )
            QrTabPill(
                label = stringResource(R.string.qr_tab_create),
                icon = Icons.Outlined.QrCode2,
                selected = activeTab == QrSheetTab.CREATE,
                onClick = { activeTab = QrSheetTab.CREATE },
                modifier = Modifier
                    .weight(1f)
                    .testTag("qr_tab_create")
            )
        }

        if (activeTab == QrSheetTab.SCAN) {
            val currentDecoded = decodedPayload
            if (currentDecoded == null) {
                QrCameraScannerCard(
                    paused = false,
                    onCodeDecoded = { raw ->
                        decodedPayload = QrCodeEngine.classifyPayload(raw)
                    }
                )
                OrbitSecondaryButton(
                    text = stringResource(R.string.qr_scan_from_gallery),
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    icon = Icons.Outlined.Image,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("qr_scan_gallery_button")
                )
            } else {
                QrDecodedResultCard(
                    payload = currentDecoded,
                    onOpen = {
                        currentDecoded.openableUrl?.let { url ->
                            onDismiss()
                            onOpenUrl(url)
                        }
                    },
                    onOpenNewTab = {
                        currentDecoded.openableUrl?.let { url ->
                            onDismiss()
                            onOpenUrlInNewTab(url)
                        }
                    },
                    onSearch = {
                        onDismiss()
                        onSearchText(currentDecoded.raw)
                    },
                    onCopy = { onCopyText(currentDecoded.raw) },
                    onShare = { onShareText(currentDecoded.raw) },
                    onScanAgain = { decodedPayload = null }
                )
            }
        } else {
            QrGeneratorSection(
                text = generatorText,
                onTextChanged = { generatorText = it },
                onCopy = { onCopyText(generatorText.trim()) },
                onShareBitmap = { bitmap ->
                    val shared = QrCodeEngine.shareQrBitmap(context, bitmap, generatorText.trim())
                    if (!shared) onNotify(context.getString(R.string.qr_share_failed))
                },
                onSaveBitmap = { bitmap ->
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            QrCodeEngine.saveQrPngToGallery(context, bitmap)
                        }
                        result.onSuccess { name ->
                            onNotify(context.getString(R.string.qr_saved_success, name))
                        }.onFailure {
                            onNotify(context.getString(R.string.qr_save_failed))
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun QrTabPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(OrbitShapeTokens.Pill)
            .clickable(onClick = onClick),
        shape = OrbitShapeTokens.Pill,
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        border = if (selected) {
            BorderStroke(OrbitBorders.Hairline, MaterialTheme.colorScheme.outlineVariant)
        } else {
            null
        }
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = OrbitSpacing.sm)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun QrDecodedResultCard(
    payload: QrPayload,
    onOpen: () -> Unit,
    onOpenNewTab: () -> Unit,
    onSearch: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onScanAgain: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("qr_decoded_result_card"),
        shape = OrbitShapeTokens.Card,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(OrbitBorders.Hairline, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (payload.kind == QrPayloadKind.URL) {
                        Icons.Outlined.Link
                    } else {
                        Icons.Outlined.QrCode2
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = payload.displayTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = payload.raw,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis
            )

            if (payload.openableUrl != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
                ) {
                    OrbitPrimaryButton(
                        text = stringResource(R.string.qr_action_open),
                        onClick = onOpen,
                        icon = Icons.AutoMirrored.Outlined.OpenInNew,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("qr_open_url_button")
                    )
                    OrbitSecondaryButton(
                        text = stringResource(R.string.qr_action_new_tab),
                        onClick = onOpenNewTab,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("qr_open_new_tab_button")
                    )
                }
            } else {
                OrbitPrimaryButton(
                    text = stringResource(R.string.qr_action_search),
                    onClick = onSearch,
                    icon = Icons.Outlined.Search,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("qr_search_text_button")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
            ) {
                OrbitSecondaryButton(
                    text = stringResource(R.string.qr_action_copy),
                    onClick = onCopy,
                    icon = Icons.Outlined.ContentCopy,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("qr_copy_result_button")
                )
                OrbitSecondaryButton(
                    text = stringResource(R.string.qr_action_share),
                    onClick = onShare,
                    icon = Icons.Outlined.Share,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("qr_share_result_button")
                )
            }

            OrbitSecondaryButton(
                text = stringResource(R.string.qr_scan_again),
                onClick = onScanAgain,
                icon = Icons.Outlined.Refresh,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("qr_scan_again_button")
            )
        }
    }
}

@Composable
private fun QrGeneratorSection(
    text: String,
    onTextChanged: (String) -> Unit,
    onCopy: () -> Unit,
    onShareBitmap: (android.graphics.Bitmap) -> Unit,
    onSaveBitmap: (android.graphics.Bitmap) -> Unit
) {
    val trimmed = text.trim()
    var qrBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    LaunchedEffect(trimmed) {
        qrBitmap = if (trimmed.isNotEmpty()) {
            withContext(Dispatchers.Default) {
                QrCodeEngine.generateQrBitmap(trimmed, sizePx = 512)
            }
        } else {
            null
        }
    }

    OutlinedTextField(
        value = text,
        onValueChange = onTextChanged,
        label = { Text(stringResource(R.string.qr_input_label)) },
        placeholder = { Text(stringResource(R.string.qr_input_placeholder)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("qr_generator_input")
    )

    val bitmap = qrBitmap
    if (bitmap != null) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            // Pure white quiet-zone frame keeps generated QR codes scannable in Dark & Incognito themes.
            Surface(
                shape = OrbitShapeTokens.Card,
                color = Color.White,
                border = BorderStroke(OrbitBorders.Hairline, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Image(
                    bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                    contentDescription = stringResource(R.string.qr_generated_image_desc),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .padding(OrbitSpacing.md)
                        .size(216.dp)
                        .testTag("qr_generated_image")
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
        ) {
            OrbitPrimaryButton(
                text = stringResource(R.string.qr_action_share_qr),
                onClick = { onShareBitmap(bitmap) },
                icon = Icons.Outlined.Share,
                modifier = Modifier
                    .weight(1f)
                    .testTag("qr_share_image_button")
            )
            OrbitSecondaryButton(
                text = stringResource(R.string.qr_action_save_png),
                onClick = { onSaveBitmap(bitmap) },
                icon = Icons.Outlined.Download,
                modifier = Modifier
                    .weight(1f)
                    .testTag("qr_save_image_button")
            )
        }

        OrbitSecondaryButton(
            text = stringResource(R.string.qr_action_copy),
            onClick = onCopy,
            icon = Icons.Outlined.ContentCopy,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("qr_copy_input_button")
        )
    } else {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = OrbitShapeTokens.Card,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(OrbitBorders.Hairline, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Text(
                text = stringResource(R.string.qr_generator_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(OrbitSpacing.md)
            )
        }
    }
}
