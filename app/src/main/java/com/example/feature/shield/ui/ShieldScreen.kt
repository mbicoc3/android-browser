package com.example.feature.shield.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.ui.components.OrbitFloatingActionButton
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSettingSwitchRow
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.OrbitSpacing
import com.example.feature.shield.viewmodel.ShieldViewModel

@Composable
fun ShieldScreen(
    viewModel: ShieldViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showAddDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.statusBanner) {
        val message = state.statusBanner
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.dismissBanner()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            OrbitTopBar(
                title = stringResource(R.string.shield_title),
                subtitle = null,
                onBackClick = onBack
            )
        },
        floatingActionButton = {
            OrbitFloatingActionButton(
                onClick = { showAddDialog = true },
                icon = Icons.Outlined.Add,
                contentDescription = "Add custom filter rule",
                modifier = Modifier.testTag("shield_add_rule_fab")
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .testTag("shield_list"),
            contentPadding = PaddingValues(
                start = OrbitSpacing.md,
                end = OrbitSpacing.md,
                top = OrbitSpacing.md,
                bottom = OrbitSpacing.xl + OrbitSpacing.lg
            ),
            verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
        ) {
            item {
                ShieldEngineSummaryCard(
                    stats = state.engineStats,
                    isSyncing = state.isSyncing,
                    onSyncNow = viewModel::syncListsNow
                )
            }

            item { OrbitSectionHeader(title = "Protection Modes") }

            item {
                OrbitSettingSwitchRow(
                    title = "Network Ad & Tracker Blocking",
                    icon = Icons.Outlined.Shield,
                    checked = state.trackerShieldEnabled,
                    onCheckedChange = viewModel::setTrackerShieldEnabled,
                    testTag = "shield_network_toggle"
                )
            }

            item {
                OrbitSettingSwitchRow(
                    title = "Cosmetic Element Filtering",
                    icon = Icons.Outlined.AutoFixHigh,
                    checked = state.cosmeticFilteringEnabled,
                    onCheckedChange = viewModel::setCosmeticFilteringEnabled,
                    testTag = "shield_cosmetic_toggle"
                )
            }

            item { OrbitSectionHeader(title = stringResource(R.string.shield_section_auto_update)) }

            item {
                ShieldAutoUpdateSection(
                    updateInterval = state.updateInterval,
                    syncWifiOnly = state.syncWifiOnly,
                    lastSyncedAt = state.lastSyncedAt,
                    useNativeRust = state.useNativeRust,
                    stats = state.engineStats,
                    onUpdateIntervalChange = viewModel::setUpdateInterval,
                    onSyncWifiOnlyChange = viewModel::setSyncWifiOnly,
                    onUseNativeRustChange = viewModel::setUseNativeRust
                )
            }

            item { OrbitSectionHeader(title = "Open-Source Filter Lists") }

            items(state.filterLists, key = { it.id }) { list ->
                FilterListCard(
                    item = list,
                    onToggle = { enabled -> viewModel.toggleFilterList(list.id, enabled) }
                )
            }

            item { OrbitSectionHeader(title = "Custom Rules (${state.customRules.size})") }

            if (state.customRules.isEmpty()) {
                item {
                    OrbitSurfaceCard {
                        Text(
                            text = "No custom rules",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(OrbitSpacing.md)
                        )
                    }
                }
            } else {
                items(state.customRules, key = { it.id }) { rule ->
                    CustomRuleCard(
                        rule = rule,
                        onToggle = { enabled -> viewModel.toggleCustomRule(rule.id, enabled) },
                        onDelete = { viewModel.deleteCustomRule(rule.id) }
                    )
                }
            }

            item { OrbitSectionHeader(title = "Diagnostics") }

            item {
                RuleTesterCard(
                    preview = state.testPreview,
                    onEvaluate = viewModel::testUrl
                )
            }
        }
    }

    if (showAddDialog) {
        AddCustomRuleDialog(
            onDismiss = { showAddDialog = false },
            onAddRule = viewModel::addCustomRule
        )
    }
}
