package com.example.feature.browser.ui

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ui.components.OrbitDialog
import com.example.core.ui.components.OrbitPrimaryButton
import com.example.core.ui.components.OrbitSecondaryButton
import com.example.core.ui.components.OrbitTextField
import com.example.core.ui.theme.orbitContrastInkFor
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
    val minDateMillis = remember(request.minValue) { parseOptionalDateMillis(request.minValue) }
    val maxDateMillis = remember(request.maxValue) { parseOptionalDateMillis(request.maxValue) }
    val initialDateMillis = remember(request, minDateMillis, maxDateMillis) {
        clampDateMillis(parseInitialDateMillis(request.defaultValue), minDateMillis, maxDateMillis)
    }
    val selectableDates = remember(minDateMillis, maxDateMillis) {
        buildSelectableDates(minDateMillis, maxDateMillis)
    }
    val (initialHour, initialMinute) = remember(request) { parseInitialTime(request.defaultValue) }
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialDateMillis,
        selectableDates = selectableDates
    )
    val timePickerState = rememberTimePickerState(initialHour = initialHour, initialMinute = initialMinute, is24Hour = true)
    var rawMonthOrWeek by remember(request) { mutableStateOf(request.defaultValue) }
    val normalizedMonthOrWeek = remember(rawMonthOrWeek, request.mode) {
        when (request.mode) {
            EngineDateTimeMode.MONTH -> normalizeMonthInput(rawMonthOrWeek)
            EngineDateTimeMode.WEEK -> normalizeWeekInput(rawMonthOrWeek)
            else -> null
        }
    }
    val isMonthOrWeekValid = usesDatePicker || usesTimePicker || rawMonthOrWeek.isBlank() || normalizedMonthOrWeek != null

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
        maxBodyHeight = 540.dp,
        actions = {
            TextButton(onClick = { onConfirm("") }) {
                Text(text = stringResource(R.string.action_clear))
            }
            OrbitSecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onCancel,
                modifier = Modifier.weight(1f)
            )
            OrbitPrimaryButton(
                text = stringResource(R.string.web_prompt_done),
                enabled = isMonthOrWeekValid,
                onClick = {
                    val formatted = when (request.mode) {
                        EngineDateTimeMode.DATE -> formatEpochMillisAsDate(datePickerState.selectedDateMillis)
                        EngineDateTimeMode.TIME -> String.format(Locale.US, "%02d:%02d", timePickerState.hour, timePickerState.minute)
                        EngineDateTimeMode.DATETIME_LOCAL -> {
                            val d = formatEpochMillisAsDate(datePickerState.selectedDateMillis)
                            val t = String.format(Locale.US, "%02d:%02d", timePickerState.hour, timePickerState.minute)
                            "${d}T$t"
                        }
                        EngineDateTimeMode.MONTH, EngineDateTimeMode.WEEK ->
                            if (rawMonthOrWeek.isBlank()) "" else normalizedMonthOrWeek.orEmpty()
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
            if (!isMonthOrWeekValid) {
                Text(
                    text = stringResource(
                        if (request.mode == EngineDateTimeMode.MONTH) R.string.web_prompt_month_hint
                        else R.string.web_prompt_week_hint
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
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
    var hexInput by remember(request) { mutableStateOf(normalizeHexColorOrNull(request.defaultValue) ?: "#2563EB") }
    val resolvedHex = remember(hexInput) { normalizeHexColorOrNull(hexInput) }
    val paletteColors = remember(request) {
        (request.predefinedValues + DEFAULT_COLOR_SWATCHES)
            .mapNotNull(::normalizeHexColorOrNull)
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
                enabled = resolvedHex != null,
                onClick = { resolvedHex?.let(onConfirm) },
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
                val selected = resolvedHex != null && hex.equals(resolvedHex, ignoreCase = true)
                val swatchDescription = stringResource(R.string.web_prompt_color_swatch_desc, hex)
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
                        .semantics { contentDescription = swatchDescription }
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { hexInput = hex }
                        )
                        .testTag("web_prompt_color_${hex.removePrefix("#").lowercase(Locale.US)}"),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = orbitContrastInkFor(color),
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
        if (resolvedHex == null) {
            Text(
                text = stringResource(R.string.web_prompt_color_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

private val DEFAULT_COLOR_SWATCHES = listOf(
    "#2563EB", "#0EA5E9", "#10B981", "#84CC16",
    "#F59E0B", "#EF4444", "#EC4899", "#8B5CF6",
    "#111827", "#6B7280", "#E5E7EB", "#FFFFFF"
)

internal fun parseOptionalDateMillis(value: String?): Long? {
    val datePart = value?.substringBefore('T')?.trim().orEmpty()
    if (datePart.isEmpty()) return null
    return runCatching { LocalDate.parse(datePart).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
}

internal fun clampDateMillis(target: Long, minMillis: Long?, maxMillis: Long?): Long {
    var clamped = target
    if (minMillis != null && clamped < minMillis) clamped = minMillis
    if (maxMillis != null && clamped > maxMillis) clamped = maxMillis
    return clamped
}

@OptIn(ExperimentalMaterial3Api::class)
internal fun buildSelectableDates(minMillis: Long?, maxMillis: Long?): SelectableDates =
    object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long): Boolean {
            if (minMillis != null && utcTimeMillis < minMillis) return false
            if (maxMillis != null && utcTimeMillis > maxMillis) return false
            return true
        }

        override fun isSelectableYear(year: Int): Boolean {
            val minYear = minMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).year }
            val maxYear = maxMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).year }
            if (minYear != null && year < minYear) return false
            if (maxYear != null && year > maxYear) return false
            return true
        }
    }

internal fun normalizeMonthInput(raw: String): String? {
    val match = Regex("^(\\d{4})-(\\d{1,2})$").matchEntire(raw.trim()) ?: return null
    val year = match.groupValues[1].toIntOrNull() ?: return null
    val month = match.groupValues[2].toIntOrNull() ?: return null
    if (year !in 1..9999 || month !in 1..12) return null
    return String.format(Locale.US, "%04d-%02d", year, month)
}

internal fun normalizeWeekInput(raw: String): String? {
    val match = Regex("^(\\d{4})-[Ww](\\d{1,2})$").matchEntire(raw.trim()) ?: return null
    val year = match.groupValues[1].toIntOrNull() ?: return null
    val week = match.groupValues[2].toIntOrNull() ?: return null
    if (year !in 1..9999 || week !in 1..53) return null
    return String.format(Locale.US, "%04d-W%02d", year, week)
}

private fun parseInitialDateMillis(value: String): Long =
    parseOptionalDateMillis(value) ?: LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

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

internal fun normalizeHexColorOrNull(raw: String): String? {
    val trimmed = raw.trim().removePrefix("#")
    val expanded = when {
        Regex("^[0-9a-fA-F]{6}$").matches(trimmed) -> trimmed
        Regex("^[0-9a-fA-F]{3}$").matches(trimmed) -> buildString(6) {
            trimmed.forEach { ch -> append(ch).append(ch) }
        }
        else -> return null
    }
    return "#${expanded.uppercase(Locale.US)}"
}

private fun parseColorOrNull(hex: String): Color? = runCatching { Color(AndroidColor.parseColor(hex)) }.getOrNull()
