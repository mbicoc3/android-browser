package com.example.feature.settings.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsPaused
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.R
import com.example.core.datastore.BrowserPreferences
import com.example.core.notifications.NotificationPermissionSnapshot
import com.example.core.ui.components.OrbitActionPill
import com.example.core.ui.components.OrbitBadgeChip
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitSettingSwitchRow
import com.example.core.ui.components.OrbitSurfaceCard
import com.example.core.ui.theme.OrbitSpacing

@Composable
fun NotificationSettingsSection(
    preferences: BrowserPreferences,
    permissionSnapshot: NotificationPermissionSnapshot,
    onRefreshPermissionStatus: () -> Unit,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onDownloadNotificationsEnabledChange: (Boolean) -> Unit,
    onPrivateDownloadNotificationsEnabledChange: (Boolean) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onSendTestNotification: () -> Unit,
    onPermissionResult: (Boolean) -> Unit
) {
    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = onPermissionResult
    )

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        onRefreshPermissionStatus()
    }

    Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.sm)) {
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
                            imageVector = if (permissionSnapshot.isReadyToPost) {
                                Icons.Outlined.NotificationsActive
                            } else {
                                Icons.Outlined.NotificationsPaused
                            },
                            contentDescription = null,
                            tint = if (permissionSnapshot.isReadyToPost) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                        Text(
                            text = stringResource(R.string.notifications_system_status),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    OrbitBadgeChip(
                        text = stringResource(
                            if (permissionSnapshot.isReadyToPost) {
                                R.string.notifications_status_allowed
                            } else {
                                R.string.notifications_status_blocked
                            }
                        ),
                        accentColor = if (permissionSnapshot.isReadyToPost) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        modifier = Modifier.testTag("settings_notifications_status_badge")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OrbitSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (permissionSnapshot.runtimePermissionRequired && !permissionSnapshot.runtimePermissionGranted) {
                        OrbitPrimaryButton(
                            text = stringResource(R.string.notifications_allow_action),
                            icon = Icons.Outlined.NotificationsActive,
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    runtimePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_notifications_allow_button")
                        )
                    }
                    OrbitSecondaryButton(
                        text = stringResource(R.string.notifications_system_settings),
                        icon = Icons.Outlined.Settings,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        onClick = onOpenSystemSettings,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_notifications_system_button")
                    )
                    if (permissionSnapshot.isReadyToPost && preferences.notificationsEnabled) {
                        OrbitActionPill(
                            label = stringResource(R.string.notifications_test_action),
                            leadingIcon = Icons.Outlined.Notifications,
                            onClick = onSendTestNotification,
                            modifier = Modifier.testTag("settings_notifications_test_button")
                        )
                    }
                }
            }
        }

        OrbitSettingSwitchRow(
            title = stringResource(R.string.notifications_master_toggle),
            icon = Icons.Outlined.Notifications,
            checked = preferences.notificationsEnabled,
            onCheckedChange = { checked ->
                onNotificationsEnabledChange(checked)
                if (checked &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    permissionSnapshot.runtimePermissionRequired &&
                    !permissionSnapshot.runtimePermissionGranted
                ) {
                    runtimePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            testTag = "setting_notifications_enabled"
        )

        OrbitSettingSwitchRow(
            title = stringResource(R.string.notifications_downloads_toggle),
            icon = Icons.Outlined.DownloadDone,
            checked = preferences.downloadNotificationsEnabled,
            enabled = preferences.notificationsEnabled,
            onCheckedChange = onDownloadNotificationsEnabledChange,
            testTag = "setting_download_notifications"
        )

        OrbitSettingSwitchRow(
            title = stringResource(R.string.notifications_private_downloads_toggle),
            icon = Icons.Outlined.Security,
            checked = preferences.privateDownloadNotificationsEnabled,
            enabled = preferences.notificationsEnabled && preferences.downloadNotificationsEnabled,
            onCheckedChange = onPrivateDownloadNotificationsEnabledChange,
            testTag = "setting_private_download_notifications"
        )
    }
}
