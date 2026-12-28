package com.example.core.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.theme.OrbitTheme

@Composable
fun OrbitInfoIconButton(
    title: String,
    infoText: String,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    var showDialog by remember { mutableStateOf(false) }

    IconButton(
        onClick = { showDialog = true },
        modifier = modifier.then(
            if (testTag != null) Modifier.testTag(testTag) else Modifier
        )
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
            contentDescription = stringResource(R.string.action_more_info) + ": $title",
            tint = OrbitTheme.colors.onSurfaceVariant.copy(alpha = 0.72f),
            modifier = Modifier.size(18.dp)
        )
    }

    if (showDialog) {
        OrbitDialog(
            onDismissRequest = { showDialog = false },
            title = title,
            icon = Icons.AutoMirrored.Outlined.HelpOutline,
            actions = {
                OrbitSecondaryButton(
                    text = stringResource(R.string.action_ok),
                    onClick = { showDialog = false },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("orbit_info_dialog_ok")
                )
            }
        ) {
            Text(
                text = infoText,
                style = OrbitTheme.typography.bodyMedium,
                color = OrbitTheme.colors.onSurfaceVariant
            )
        }
    }
}
