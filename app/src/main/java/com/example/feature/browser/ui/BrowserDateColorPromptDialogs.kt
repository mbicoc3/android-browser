package com.example.feature.browser.ui

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitTextField
import com.example.core.webengine.EngineDateTimeMode
import com.example.core.webengine.EngineWebPromptRequest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateTimePromptDialog(
    request: EngineWebPromptRequest.DateTime,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit
) {
    val usesDatePicker = request.mode == EngineDateTimeMode.DATE || request.mode == EngineDateTimeMode.DATETIME_LOCAL
    val usesTimePicker = request.mode == EngineDateTimeMode.TIME || request.mode == EngineDateTimeMode.DATETIME_LOCAL
    val initialDateMillis = remember(request) { parseInitialDateMillis(request.defaultValue) }
    val (initialHour, initialMinute) = remember(request) { parseInitialTime(request.defaultValue) }
    val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialDateMillis)
    val timePickerState = rememberTimePickerState(initialHour = initialHour, initialMinute = initialMinute, is24Hour = true)
    var rawMonthOrWeek by remember(request) { mutableStateOf(request.defaultValue) }

    val titleRes = when (request.mode) {
        EngineDateTimeMode.DATE -> R.string.web_prompt_date_title
        EngineDateTimeMode.TIME -> R.string.web_prompt_time_title
        EngineDateTimeMode.DATETIME_LOCAL -> R.string.web_prompt_datetime_title
        EngineDateTimeMode.MONTH -> R.string.web_prompt_month_title
        EngineDateTimeMode.WEEK -> R.string.web_prompt_week_title
    }

    OrbitDialog(
        onDismissRequest = onCancel,
        title = request.title.ifBlank { stringResource(titleRes) },
        icon = if (request.mode == EngineDateTimeMode.TIME) Icons.Outlined.Schedule else Icons.Outlined.CalendarMonth,
        maxBodyHeight = 520.dp,
        actions = {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onCancel,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = stringResource(R.string.web_prompt_done),
                onClick = {
                    val formatted = when (request.mode) {
                        EngineDateTimeMode.DATE -> formatEpochMillisAsDate(datePickerState.selectedDateMillis)
                        EngineDateTimeMode.TIME -> String.format(Locale.US, "%02d:%02d", timePickerState.hour, timePickerState.minute)
                        EngineDateTimeMode.DATETIME_LOCAL -> {
                            val d = formatEpochMillisAsDate(datePickerState.selectedDateMillis)
                            val t = String.format(Locale.US, "%02d:%02d", timePickerState.hour, timePickerState.minute)
                            "${d}T$t"
                        }
                        EngineDateTimeMode.MONTH, EngineDateTimeMode.WEEK -> rawMonthOrWeek.trim()
                    }
                    onConfirm(formatted)
                },
                modifier = Modifier.weight(1f)
            )
        }
    ) {
        if (usesDatePicker) {
            DatePicker(state = datePickerState, title = null, headline = null, showModeToggle = false)
        }
        if (usesTimePicker) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TimePicker(state = timePickerState)
            }
        }
        if (!usesDatePicker && !usesTimePicker) {
            OrbitTextField(
                value = rawMonthOrWeek,
                onValueChange = { rawMonthOrWeek = it },
                placeholder = if (request.mode == EngineDateTimeMode.MONTH) "2026-12" else "2026-W50"
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColorPromptDialog(
    request: EngineWebPromptRequest.Color,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit
) {
    var hexInput by remember(request) { mutableStateOf(normalizeHexColor(request.defaultValue)) }
    val paletteColors = remember(request) {
        (request.predefinedValues + DEFAULT_COLOR_SWATCHES)
            .map(::normalizeHexColor)
            .distinct()
            .take(12)
    }

    OrbitDialog(
        onDismissRequest = onCancel,
        title = request.title.ifBlank { stringResource(R.string.web_prompt_color_title) },
        icon = Icons.Outlined.ColorLens,
        actions = {
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onCancel,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = stringResource(R.string.web_prompt_done),
                onClick = { onConfirm(normalizeHexColor(hexInput)) },
                modifier = Modifier.weight(1f)
            )
        }
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            paletteColors.forEach { hex ->
                val color = parseColorOrNull(hex) ?: MaterialTheme.colorScheme.primary
                val selected = hex.equals(normalizeHexColor(hexInput), ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(color)
                        .border(
                            width = if (selected) 3.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                            shape = CircleShape
                        )
                        .clickable { hexInput = hex },
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = if (isLightColor(color)) Color.Black else Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        OrbitTextField(
            value = hexInput,
            onValueChange = { hexInput = it.take(7) },
            placeholder = stringResource(R.string.web_prompt_color_hex_label)
        )
    }
}

private val DEFAULT_COLOR_SWATCHES = listOf(
    "#2563EB", "#0EA5E9", "#10B981", "#84CC16",
    "#F59E0B", "#EF4444", "#EC4899", "#8B5CF6",
    "#111827", "#6B7280", "#E5E7EB", "#FFFFFF"
)

private fun parseInitialDateMillis(value: String): Long {
    val datePart = value.substringBefore('T').trim()
    val parsed = runCatching { LocalDate.parse(datePart) }.getOrNull() ?: LocalDate.now()
    return parsed.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}

private fun formatEpochMillisAsDate(millis: Long?): String {
    val date = if (millis != null) {
        Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
    } else {
        LocalDate.now()
    }
    return date.toString()
}

private fun parseInitialTime(value: String): Pair<Int, Int> {
    val timePart = value.substringAfter('T', value).trim()
    val pieces = timePart.split(':')
    val h = pieces.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 12
    val m = pieces.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    return h to m
}

private fun normalizeHexColor(raw: String): String {
    val cleaned = raw.trim().let { if (it.startsWith("#")) it else "#$it" }
    return if (Regex("^#[0-9a-fA-F]{6}$").matches(cleaned)) cleaned.uppercase(Locale.US) else "#2563EB"
}

private fun parseColorOrNull(hex: String): Color? = runCatching { Color(AndroidColor.parseColor(hex)) }.getOrNull()

private fun isLightColor(color: Color): Boolean =
    (0.299f * color.red + 0.587f * color.green + 0.114f * color.blue) > 0.6f
