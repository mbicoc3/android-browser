package com.example.feature.browser.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitCheckboxRow
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.webengine.AndroidPermissionPromptRequest
import com.example.core.webengine.SitePermissionPromptRequest
import com.example.core.webengine.SitePermissionType

internal fun sitePermissionIcon(type: SitePermissionType): ImageVector = when (type) {
    SitePermissionType.LOCATION -> Icons.Outlined.LocationOn
    SitePermissionType.CAMERA -> Icons.Outlined.Videocam
    SitePermissionType.MICROPHONE -> Icons.Outlined.Mic
    SitePermissionType.NOTIFICATIONS -> Icons.Outlined.Notifications
    SitePermissionType.PROTECTED_MEDIA -> Icons.Outlined.Lock
    SitePermissionType.AUTOPLAY -> Icons.Outlined.PlayCircleOutline
    SitePermissionType.PERSISTENT_STORAGE -> Icons.Outlined.Storage
}

internal fun areAndroidPermissionsSatisfied(
    requested: List<String>,
    results: Map<String, Boolean>
): Boolean {
    if (requested.isEmpty()) return true
    val hasLocationPair =
        Manifest.permission.ACCESS_FINE_LOCATION in requested &&
            Manifest.permission.ACCESS_COARSE_LOCATION in requested
    val locationGranted = !hasLocationPair ||
        results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
        results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    val othersOk = requested
        .filterNot {
            hasLocationPair &&
                (it == Manifest.permission.ACCESS_FINE_LOCATION ||
                    it == Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        .all { results[it] == true }
    return locationGranted && othersOk
}

@Composable
internal fun BrowserSitePermissionHost(
    siteRequest: SitePermissionPromptRequest?,
    androidRequest: AndroidPermissionPromptRequest?,
    onDismissSiteRequest: () -> Unit,
    onDismissAndroidRequest: () -> Unit
) {
    val context = LocalContext.current

    // Handle direct GeckoView Android runtime permission callbacks.
    var pendingAndroidCallback by remember { mutableStateOf<AndroidPermissionPromptRequest?>(null) }
    val androidLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grantMap ->
        val req = pendingAndroidCallback
        pendingAndroidCallback = null
        if (req != null) {
            req.onResult(areAndroidPermissionsSatisfied(req.permissions, grantMap))
        }
        onDismissAndroidRequest()
    }

    LaunchedEffect(androidRequest) {
        if (androidRequest == null) return@LaunchedEffect
        val missing = androidRequest.permissions.filter { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            androidRequest.onResult(true)
            onDismissAndroidRequest()
        } else {
            pendingAndroidCallback?.onResult(false)
            pendingAndroidCallback = androidRequest.copy(permissions = missing)
            androidLauncher.launch(missing.toTypedArray())
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingAndroidCallback?.onResult(false)
            pendingAndroidCallback = null
        }
    }

    if (siteRequest == null) return

    var responded by remember(siteRequest) { mutableStateOf(false) }
    var rememberDecision by remember(siteRequest) { mutableStateOf(true) }
    var awaitingRuntimeGrant by remember(siteRequest) { mutableStateOf(false) }

    val finishAllow: (Boolean) -> Unit = { saveDecision ->
        if (!responded) {
            responded = true
            siteRequest.onAllow(saveDecision)
            onDismissSiteRequest()
        }
    }
    val finishBlock: (Boolean) -> Unit = { saveDecision ->
        if (!responded) {
            responded = true
            siteRequest.onBlock(saveDecision)
            onDismissSiteRequest()
        }
    }

    val siteRuntimeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grantMap ->
        val needed = siteRequest.permissions.flatMap { it.requiredAndroidPermissions() }.distinct()
        val granted = areAndroidPermissionsSatisfied(needed, grantMap)
        awaitingRuntimeGrant = false
        if (granted) {
            finishAllow(rememberDecision)
        } else {
            // Do not persist "Block" when only the OS runtime prompt was denied.
            finishBlock(false)
        }
    }

    DisposableEffect(siteRequest) {
        onDispose {
            if (!responded) {
                responded = true
                siteRequest.onBlock(false)
            }
        }
    }

    val hostLabel = remember(siteRequest.url) {
        UrlUtils.extractHost(siteRequest.url).ifBlank { siteRequest.url }
    }
    val permNames = remember(siteRequest.permissions) {
        siteRequest.permissions.joinToString(" & ") { it.label }
    }
    val leadIcon = siteRequest.permissions.firstOrNull()?.let(::sitePermissionIcon) ?: Icons.Outlined.Security

    if (!awaitingRuntimeGrant) {
        OrbitDialog(
            onDismissRequest = { finishBlock(false) },
            title = stringResource(R.string.site_permissions_prompt_title),
            subtitle = hostLabel,
            icon = leadIcon,
            actions = {
                OrbitSecondaryButton(
                    text = stringResource(R.string.site_permissions_action_block),
                    onClick = { finishBlock(rememberDecision) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("site_permission_block_button")
                )
                OrbitPrimaryButton(
                    text = stringResource(R.string.site_permissions_action_allow),
                    onClick = {
                        val needed = siteRequest.permissions
                            .flatMap { it.requiredAndroidPermissions() }
                            .distinct()
                            .filter { perm ->
                                ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
                            }
                        if (needed.isEmpty()) {
                            finishAllow(rememberDecision)
                        } else {
                            awaitingRuntimeGrant = true
                            siteRuntimeLauncher.launch(needed.toTypedArray())
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("site_permission_allow_button")
                )
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.site_permissions_prompt_message, hostLabel, permNames),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                siteRequest.permissions.forEach { perm ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = sitePermissionIcon(perm),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = perm.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OrbitCheckboxRow(
                    title = if (siteRequest.isIncognito) {
                        stringResource(R.string.site_permissions_prompt_incognito_note)
                    } else {
                        stringResource(R.string.site_permissions_prompt_remember)
                    },
                    checked = rememberDecision,
                    onCheckedChange = { rememberDecision = it },
                    modifier = Modifier.testTag("site_permission_remember_checkbox")
                )
            }
        }
    }
}
