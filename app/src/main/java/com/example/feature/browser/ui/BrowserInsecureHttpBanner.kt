package com.example.feature.browser.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.UrlUtils
import com.example.core.ui.components.OrbitGhostButton
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing

/**
 * In-stage warning banner for unencrypted `http://` pages and failed HTTPS-First upgrade fallbacks.
 */
@Composable
internal fun BrowserInsecureHttpBanner(
    url: String,
    isUpgradeFallbackOffer: Boolean,
    onPrimaryAction: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hostLabel = remember(url) {
        UrlUtils.extractHost(url).ifBlank { url }
    }
    OrbitSurfaceCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag(
                if (isUpgradeFallbackOffer) {
                    "https_fallback_banner"
                } else {
                    "insecure_http_warning_banner"
                }
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(OrbitSpacing.md),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (isUpgradeFallbackOffer) {
                        Icons.Outlined.WarningAmber
                    } else {
                        Icons.Outlined.LockOpen
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (isUpgradeFallbackOffer) {
                                R.string.https_fallback_title
                            } else {
                                R.string.https_warning_title
                            }
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(
                            if (isUpgradeFallbackOffer) {
                                R.string.https_fallback_subtitle
                            } else {
                                R.string.https_warning_subtitle
                            },
                            hostLabel
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OrbitGhostButton(
                    text = stringResource(
                        if (isUpgradeFallbackOffer) {
                            R.string.action_close
                        } else {
                            R.string.https_warning_action_dismiss
                        }
                    ),
                    onClick = onDismiss,
                    modifier = Modifier.testTag("insecure_http_dismiss_button")
                )
                Spacer(modifier = Modifier.width(OrbitSpacing.xs))
                OrbitPrimaryButton(
                    text = stringResource(
                        if (isUpgradeFallbackOffer) {
                            R.string.https_fallback_action_continue
                        } else {
                            R.string.https_warning_action_upgrade
                        }
                    ),
                    icon = if (isUpgradeFallbackOffer) {
                        Icons.Outlined.LockOpen
                    } else {
                        Icons.Outlined.Lock
                    },
                    onClick = onPrimaryAction,
                    modifier = Modifier.testTag(
                        if (isUpgradeFallbackOffer) {
                            "https_fallback_continue_http_button"
                        } else {
                            "insecure_http_upgrade_https_button"
                        }
                    )
                )
            }
        }
    }
}
