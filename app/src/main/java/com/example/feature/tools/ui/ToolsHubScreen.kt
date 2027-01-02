package com.example.feature.tools.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.registry.BrowserFeatureModule
import com.example.core.registry.BrowserToolRegistry
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitSectionHeader
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.components.OrbitTopBar
import com.example.core.ui.theme.LocalOrbitWindowInfo
import com.example.core.ui.theme.OrbitAdaptiveContainer
import com.example.core.ui.theme.OrbitSpacing

/**
 * Registry-driven directory of all modular browser features and tools.
 * Newly registered tools automatically appear here grouped by category.
 */
@Composable
fun ToolsHubScreen(
    onOpenRoute: (String) -> Unit,
    onTriggerInPageTool: (BrowserFeatureModule) -> Unit,
    onBack: () -> Unit
) {
    val groupedModules = remember { BrowserToolRegistry.getGroupedModules() }
    val windowInfo = LocalOrbitWindowInfo.current

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            OrbitTopBar(
                title = stringResource(R.string.tools_hub_title),
                subtitle = null,
                onBackClick = onBack
            )
        }
    ) { innerPadding ->
        OrbitAdaptiveContainer(
            modifier = Modifier.padding(innerPadding),
            maxContentWidth = 1040.dp
        ) {
            if (windowInfo.useNavigationRail) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 260.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("tools_hub_adaptive_grid"),
                    contentPadding = PaddingValues(OrbitSpacing.md),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    groupedModules.forEach { (category, modules) ->
                        item(
                            key = "cat_${category.name}",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            OrbitSectionHeader(title = category.title)
                        }
                        items(modules.filter { it.id != "tools_hub" }, key = { it.id }) { module ->
                            ToolsHubModuleCard(
                                module = module,
                                onOpenRoute = onOpenRoute,
                                onTriggerInPageTool = onTriggerInPageTool
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("tools_hub_compact_list"),
                    contentPadding = PaddingValues(OrbitSpacing.md),
                    verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)
                ) {
                    groupedModules.forEach { (category, modules) ->
                        item(key = "cat_${category.name}") {
                            OrbitSectionHeader(title = category.title)
                        }
                        items(modules.filter { it.id != "tools_hub" }, key = { it.id }) { module ->
                            ToolsHubModuleCard(
                                module = module,
                                onOpenRoute = onOpenRoute,
                                onTriggerInPageTool = onTriggerInPageTool
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolsHubModuleCard(
    module: BrowserFeatureModule,
    onOpenRoute: (String) -> Unit,
    onTriggerInPageTool: (BrowserFeatureModule) -> Unit
) {
    OrbitSurfaceCard(
        onClick = {
            if (module.route != null) {
                onOpenRoute(module.route)
            } else {
                onTriggerInPageTool(module)
            }
        },
        modifier = Modifier.testTag("hub_module_${module.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = OrbitSpacing.md, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = module.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = module.title,
                    style = MaterialTheme.typography.titleMedium
                )
            }
            module.badgeText?.let {
                OrbitBadgeChip(text = it)
                Spacer(modifier = Modifier.width(8.dp))
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
