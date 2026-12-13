package com.itsmatin.marionette.android.ui.settings

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.data.AppPreferences
import com.itsmatin.marionette.android.data.ClipboardMode
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.ui.theme.MarionetteTheme
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit, onLicences: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }
            .map { "${it.versionName} (${it.longVersionCode})" }
            .getOrDefault("–")
    }
    SettingsScreen(
        preferences = state.preferences,
        version = version,
        onBack = onBack,
        onLicences = onLicences,
        onInputMode = viewModel::setInputMode,
        onNaturalScrolling = viewModel::setNaturalScrolling,
        onPointerSpeed = viewModel::setPointerSpeed,
        onClipboardMode = viewModel::setClipboardMode,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    preferences: AppPreferences?,
    version: String,
    onBack: () -> Unit,
    onLicences: () -> Unit,
    onInputMode: (InputMode) -> Unit,
    onNaturalScrolling: (Boolean) -> Unit,
    onPointerSpeed: (Float) -> Unit,
    onClipboardMode: (ClipboardMode) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = { BackButton(onBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        if (preferences == null) return@Scaffold
        LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(padding), contentPadding = padding) {
            item { SectionHeader(stringResource(R.string.settings_input)) }
            item { SectionHeader(stringResource(R.string.settings_default_input), small = true) }
            item {
                Column(Modifier.selectableGroup()) {
                    RadioRow(stringResource(R.string.input_touch), stringResource(R.string.input_touch_body), preferences.inputMode == InputMode.TOUCH) {
                        onInputMode(InputMode.TOUCH)
                    }
                    RadioRow(stringResource(R.string.input_trackpad), stringResource(R.string.input_trackpad_body), preferences.inputMode == InputMode.TRACKPAD) {
                        onInputMode(InputMode.TRACKPAD)
                    }
                }
            }
            item {
                ListItem(
                    modifier = Modifier.toggleable(preferences.naturalScrolling, role = Role.Switch, onValueChange = onNaturalScrolling),
                    headlineContent = { Text(stringResource(R.string.natural_scrolling)) },
                    supportingContent = { Text(stringResource(R.string.natural_scrolling_body)) },
                    trailingContent = { Switch(checked = preferences.naturalScrolling, onCheckedChange = null) },
                )
            }
            item { SpeedRow(preferences.pointerSpeed, onPointerSpeed) }
            item { HorizontalDivider() }
            item { SectionHeader(stringResource(R.string.clipboard_sharing)) }
            item {
                Column(Modifier.selectableGroup()) {
                    ClipboardMode.entries.forEach { mode ->
                        RadioRow(clipboardTitle(mode), clipboardBody(mode), preferences.clipboardMode == mode) { onClipboardMode(mode) }
                    }
                }
            }
            item { HorizontalDivider() }
            item { SectionHeader(stringResource(R.string.settings_about)) }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.version)) },
                    supportingContent = { Text(version) },
                )
            }
            item {
                ListItem(
                    modifier = Modifier.clickable(role = Role.Button, onClick = onLicences),
                    headlineContent = { Text(stringResource(R.string.licences)) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                )
            }
        }
    }
}

@Composable
private fun SpeedRow(stored: Float, onChange: (Float) -> Unit) {
    // Kept here while dragging, and written once the finger lifts.
    var speed by remember(stored) { mutableFloatStateOf(stored) }
    val range = AppPreferences.POINTER_SPEED_RANGE
    val percent = (speed * 100).roundToInt()
    ListItem(
        headlineContent = { Text(stringResource(R.string.trackpad_speed)) },
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.slow), style = MaterialTheme.typography.labelMedium)
                val description = stringResource(R.string.percent, percent)
                Slider(
                    value = speed,
                    onValueChange = { speed = it },
                    onValueChangeFinished = { onChange(speed) },
                    valueRange = range,
                    steps = ((range.endInclusive - range.start) / AppPreferences.POINTER_SPEED_STEP).roundToInt() - 1,
                    modifier = Modifier.weight(1f).semantics { stateDescription = description },
                )
                Text(stringResource(R.string.fast), style = MaterialTheme.typography.labelMedium)
            }
        },
    )
}

@Composable
private fun RadioRow(title: String, body: String?, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        headlineContent = { Text(title) },
        supportingContent = body?.let { { Text(it) } },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
    )
}

@Composable
private fun SectionHeader(title: String, small: Boolean = false) {
    Text(
        text = title,
        style = if (small) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
        color = if (small) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
internal fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
    }
}

@Composable
private fun clipboardTitle(mode: ClipboardMode) = stringResource(
    when (mode) {
        ClipboardMode.WHEN_YOU_PASTE -> R.string.clipboard_when_you_paste
        ClipboardMode.AUTOMATIC -> R.string.clipboard_automatic
        ClipboardMode.OFF -> R.string.clipboard_off
    },
)

@Composable
private fun clipboardBody(mode: ClipboardMode) = stringResource(
    when (mode) {
        ClipboardMode.WHEN_YOU_PASTE -> R.string.clipboard_when_you_paste_body
        ClipboardMode.AUTOMATIC -> R.string.clipboard_automatic_body
        ClipboardMode.OFF -> R.string.clipboard_off_body
    },
)

/** The licence and the notices of the work the app includes (res/raw/notice.txt). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicencesScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    val notice = remember(resources) { resources.openRawResource(R.raw.notice).bufferedReader().use { it.readText() } }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.licences)) }, navigationIcon = { BackButton(onBack) }) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .consumeWindowInsets(padding)
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.licence_statement), style = MaterialTheme.typography.bodyMedium)
            SelectionContainer {
                Text(notice, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Preview(showBackground = true)
@Preview(name = "Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SettingsPreview() {
    MarionetteTheme {
        SettingsScreen(AppPreferences(), "1.0 (1)", {}, {}, {}, {}, {}, {})
    }
}
