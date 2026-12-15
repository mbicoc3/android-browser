package com.example.core.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.common.SearchEngine

@DrawableRes
fun SearchEngine.iconResId(): Int = when (this) {
    SearchEngine.DUCKDUCKGO -> R.drawable.ic_engine_duckduckgo
    SearchEngine.GOOGLE -> R.drawable.ic_engine_google
    SearchEngine.BRAVE -> R.drawable.ic_engine_brave
    SearchEngine.STARTPAGE -> R.drawable.ic_engine_startpage
    SearchEngine.BING -> R.drawable.ic_engine_bing
}

@Composable
fun OrbitSearchEngineIcon(
    searchEngine: SearchEngine,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    contentDescription: String? = searchEngine.displayName
) {
    Icon(
        painter = painterResource(id = searchEngine.iconResId()),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
    )
}

@Composable
fun OrbitSearchEngineMenu(
    expanded: Boolean,
    activeEngine: SearchEngine,
    onDismissRequest: () -> Unit,
    onSelectEngine: (SearchEngine) -> Unit,
    menuTestTag: String,
    optionTagPrefix: String
) {
    OrbitPopupMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.testTag(menuTestTag)
    ) {
        SearchEngine.entries.forEach { engine ->
            val isSelected = engine == activeEngine
            OrbitPopupMenuItem(
                text = engine.displayName,
                iconPainter = painterResource(id = engine.iconResId()),
                active = isSelected,
                trailing = if (isSelected) {
                    {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                } else {
                    null
                },
                onClick = {
                    onDismissRequest()
                    onSelectEngine(engine)
                },
                modifier = Modifier.testTag("${optionTagPrefix}${engine.id}")
            )
        }
    }
}
