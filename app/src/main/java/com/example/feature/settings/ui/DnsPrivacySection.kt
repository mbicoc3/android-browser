package com.example.feature.settings.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.datastore.SiteUnblockMode
import com.example.core.network.DohProvider
import com.example.core.network.PrivateDnsMode
import com.example.core.network.PrivateDnsStatus
import com.example.core.network.SiteUnblockStatus
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitInfoIconButton
import com.example.core.ui.components.OrbitRadioOptionRow
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.settings.viewmodel.DohTestState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DnsPrivacySection(
    selectedDohProvider: DohProvider,
    dohTestState: DohTestState,
    privateDnsStatus: PrivateDnsStatus,
    onSelectDohProvider: (DohProvider) -> Unit,
    onTestDoh: (DohProvider) -> Unit,
    onOpenPrivateDnsSettings: () -> Unit,
    onNotify: (String) -> Unit,
    selectedUnblockMode: SiteUnblockMode = SiteUnblockMode.DOH_AND_DPI,
    siteUnblockStatus: SiteUnblockStatus = SiteUnblockStatus(),
    unblockTestState: DohTestState = DohTestState(),
    onSelectUnblockMode: (SiteUnblockMode) -> Unit = {},
    onTestUnblockEngine: () -> Unit = {}
) {
    val context = LocalContext.current

    Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
        OrbitSurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(OrbitSpacing.md),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Public,
                            contentDescription = null,
                            tint = if (selectedUnblockMode.isEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Text(
                            text = stringResource(R.string.unblock_section_title),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        val unblockInfoText = buildString {
                            append(stringResource(R.string.unblock_section_subtitle))
                            SiteUnblockMode.entries.forEach { mode ->
                                append("\n\n• ")
                                append(mode.displayName)
                                append(": ")
                                append(mode.subtitle)
                            }
                        }
                        OrbitInfoIconButton(
                            title = stringResource(R.string.unblock_section_title),
                            infoText = unblockInfoText,
                            testTag = "info_site_unblock"
                        )
                    }
                    OrbitBadgeChip(
                        text = when {
                            !selectedUnblockMode.isEnabled -> "OFF"
                            siteUnblockStatus.isTunnelActive -> "ACTIVE"
                            else -> selectedUnblockMode.shortLabel.uppercase()
                        },
                        accentColor = if (selectedUnblockMode.isEnabled) MaterialTheme.colorScheme.onSurface else null,
                        leadingDot = selectedUnblockMode.isEnabled
                    )
                }

                SiteUnblockMode.entries.forEach { mode ->
                    OrbitRadioOptionRow(
                        title = mode.displayName,
                        selected = selectedUnblockMode == mode,
                        onClick = { onSelectUnblockMode(mode) },
                        radioTestTag = "settings_unblock_${mode.id}"
                    )
                }

                val statusLine = when {
                    !selectedUnblockMode.isEnabled -> stringResource(R.string.unblock_status_off)
                    siteUnblockStatus.isGeckoProxyActive &&
                        siteUnblockStatus.localPort > 0 &&
                        siteUnblockStatus.bypassedRequestsCount > 0L -> stringResource(
                        R.string.unblock_status_gecko_proxy_bypassed,
                        siteUnblockStatus.localPort,
                        siteUnblockStatus.bypassedRequestsCount,
                        siteUnblockStatus.lastBypassedHost.orEmpty().ifBlank { "ready" }
                    )
                    siteUnblockStatus.isGeckoProxyActive && siteUnblockStatus.localPort > 0 -> stringResource(
                        R.string.unblock_status_gecko_proxy_ready,
                        siteUnblockStatus.localPort
                    )
                    siteUnblockStatus.bypassedRequestsCount > 0L -> stringResource(
                        R.string.unblock_status_bypassed,
                        siteUnblockStatus.bypassedRequestsCount,
                        siteUnblockStatus.lastBypassedHost.orEmpty().ifBlank { "ready" }
                    )
                    else -> stringResource(R.string.unblock_status_ready)
                }
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("settings_unblock_status_text")
                )

                OrbitSecondaryButton(
                    text = stringResource(R.string.unblock_test_action),
                    onClick = onTestUnblockEngine,
                    isLoading = unblockTestState.isTesting,
                    icon = Icons.Outlined.NetworkCheck,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_test_unblock_button")
                )

                unblockTestState.resultSummary?.let { summary ->
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (unblockTestState.isSuccess) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        OrbitSurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(OrbitSpacing.md),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.xs)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Dns,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column {
                            Text(
                                text = "Free DNS-over-HTTPS (App DoH)",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                    OrbitBadgeChip(text = "FREE")
                }

                DohProvider.entries.forEach { provider ->
                    OrbitRadioOptionRow(
                        title = provider.displayName,
                        selected = selectedDohProvider == provider,
                        onClick = { onSelectDohProvider(provider) },
                        radioTestTag = "settings_doh_${provider.id}"
                    )
                }

                OrbitSecondaryButton(
                    text = "Verify Live DoH Resolution",
                    onClick = { onTestDoh(selectedDohProvider) },
                    isLoading = dohTestState.isTesting,
                    icon = Icons.Outlined.NetworkCheck,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_test_doh_button")
                )

                dohTestState.resultSummary?.let { summary ->
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (dohTestState.isSuccess) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        OrbitSurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(OrbitSpacing.md),
                verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column {
                            Text(
                                text = "Phone Private DNS (System DoT)",
                                style = MaterialTheme.typography.titleMedium
                            )
                            val statusText = when (privateDnsStatus.mode) {
                                PrivateDnsMode.STRICT_HOSTNAME ->
                                    privateDnsStatus.serverName.orEmpty().ifBlank { "Active" }
                                PrivateDnsMode.AUTOMATIC ->
                                    "Automatic"
                                PrivateDnsMode.OFF ->
                                    "Off"
                                PrivateDnsMode.UNSUPPORTED ->
                                    "Android 9+ required"
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OrbitBadgeChip(
                        text = when (privateDnsStatus.mode) {
                            PrivateDnsMode.STRICT_HOSTNAME -> "DoT ON"
                            PrivateDnsMode.AUTOMATIC -> "AUTO"
                            PrivateDnsMode.OFF -> "OFF"
                            PrivateDnsMode.UNSUPPORTED -> "OS < 9"
                        }
                    )
                }

                val recommendedHosts = listOf(
                    "Cloudflare" to DohProvider.CLOUDFLARE.privateDnsHostname,
                    "Quad9" to DohProvider.QUAD9.privateDnsHostname,
                    "AdGuard" to DohProvider.ADGUARD.privateDnsHostname
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    recommendedHosts.forEach { (label, hostname) ->
                        OrbitActionPill(
                            label = "$label: $hostname",
                            leadingIcon = Icons.Outlined.ContentCopy,
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText(label, hostname))
                                onNotify("Copied $hostname ($label)")
                            },
                            modifier = Modifier.testTag("copy_private_dns_${label.lowercase()}")
                        )
                    }
                }

                OrbitSecondaryButton(
                    text = "Open Android Private DNS Settings",
                    onClick = onOpenPrivateDnsSettings,
                    icon = Icons.Outlined.Settings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_open_private_dns_button")
                )
            }
        }
    }
}
