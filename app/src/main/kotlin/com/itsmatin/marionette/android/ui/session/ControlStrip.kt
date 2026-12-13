package com.itsmatin.marionette.android.ui.session

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardCommandKey
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.data.ControlsEdge
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.input.Shortcut
import com.itsmatin.marionette.android.input.ZoomMode
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Room the docked strip takes from the remote screen: a 48dp button, the pill's padding and a margin. */
val STRIP_RESERVE = 72.dp

/**
 * The session's controls on [edge] of a full-size box: a pill that can be dragged by its grip to
 * another edge and folded to a handle. (Material's floating toolbar needs a newer Material 3 than
 * the BOM has, so this is a Surface of icon buttons.)
 */
@Composable
fun BoxScope.DockedControls(
    state: SessionUiState,
    edge: ControlsEdge,
    viewModel: SessionViewModel,
    onKeyboard: () -> Unit,
    onDisconnect: () -> Unit,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.matchParentSize().onSizeChanged { boxSize = it })
    val alignment = when (edge) {
        ControlsEdge.TOP -> Alignment.TopCenter
        ControlsEdge.LEFT -> AbsoluteAlignment.CenterLeft
        ControlsEdge.RIGHT -> AbsoluteAlignment.CenterRight
        ControlsEdge.BOTTOM, ControlsEdge.AUTO -> Alignment.BottomCenter
    }
    if (state.controlsCollapsed) {
        ControlsHandle(edge, onShow = { viewModel.setControlsCollapsed(false) }, Modifier.align(alignment).padding(8.dp))
        return
    }
    var drag by remember(edge) { mutableStateOf(Offset.Zero) }
    var centre by remember { mutableStateOf(Offset.Zero) }
    val grip = Modifier.pointerInput(edge) {
        detectDragGestures(
            onDragEnd = {
                val target = ControlsEdge.nearest(centre.x, centre.y, boxSize.width.toFloat(), boxSize.height.toFloat())
                drag = Offset.Zero
                if (target != edge) viewModel.setControlsEdge(target)
            },
            onDragCancel = { drag = Offset.Zero },
        ) { change, amount ->
            change.consume()
            drag += amount
        }
    }
    StripSurface(
        Modifier
            .align(alignment)
            .padding(8.dp)
            .offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }
            .onGloballyPositioned { centre = it.boundsInParent().center },
    ) {
        StripItems(
            vertical = edge.isVertical,
            state = state,
            viewModel = viewModel,
            keyboardShown = false,
            onKeyboard = onKeyboard,
            onDisconnect = onDisconnect,
            leading = {
                Box(grip.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.DragIndicator, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            trailing = {
                IconButton(onClick = { viewModel.setControlsCollapsed(true) }) {
                    EdgeArrow(edge, stringResource(R.string.hide_controls))
                }
            },
        )
    }
}

/** The strip as a row over the system keyboard and the key bar. */
@Composable
fun KeyboardControls(state: SessionUiState, viewModel: SessionViewModel, keyboardShown: Boolean, onKeyboard: () -> Unit, onDisconnect: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
        StripSurface(Modifier) {
            StripItems(false, state, viewModel, keyboardShown, onKeyboard, onDisconnect, leading = {}, trailing = {})
        }
    }
}

@Composable
private fun StripSurface(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 6.dp,
        content = content,
    )
}

@Composable
private fun StripItems(
    vertical: Boolean,
    state: SessionUiState,
    viewModel: SessionViewModel,
    keyboardShown: Boolean,
    onKeyboard: () -> Unit,
    onDisconnect: () -> Unit,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val items = @Composable {
        leading()
        IconToggleButton(checked = keyboardShown, onCheckedChange = { onKeyboard() }) {
            Icon(Icons.Filled.Keyboard, contentDescription = stringResource(R.string.keyboard))
        }
        val trackpad = state.inputMode == InputMode.TRACKPAD
        IconButton(onClick = { viewModel.setInputMode(if (trackpad) InputMode.TOUCH else InputMode.TRACKPAD) }) {
            Icon(
                if (trackpad) Icons.Filled.Mouse else Icons.Filled.TouchApp,
                contentDescription = stringResource(if (trackpad) R.string.switch_to_touch else R.string.switch_to_trackpad),
            )
        }
        ZoomButton(state.zoomMode, onNext = viewModel::nextZoomMode)
        PasteMenu(state.hasLoginPassword, onPaste = viewModel::paste, onPassword = viewModel::typeLoginPassword)
        ShortcutMenu(onShortcut = viewModel::shortcut)
        MoreMenu(
            zoomMode = state.zoomMode,
            onZoom = viewModel::setZoomMode,
            displays = state.displays,
            onDisplay = viewModel::selectDisplay,
            fullScreen = state.fullScreen,
            onFullScreen = viewModel::setFullScreen,
            controlsEdge = state.controlsEdge,
            onControlsEdge = viewModel::setControlsEdge,
            onDisconnect = onDisconnect,
        )
        trailing()
    }
    // Scrolls rather than clips where a short landscape screen or a large font leaves too little room.
    if (vertical) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 8.dp)) { items() }
    } else {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) { items() }
    }
}

/**
 * The folded strip: a small button on the edge that fades after a few seconds, so little is left
 * over the picture. Not with TalkBack, which cannot find a button by sight.
 */
@Composable
private fun ControlsHandle(edge: ControlsEdge, onShow: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val touchExploration = remember { context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true }
    var faded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(HANDLE_FADE_MS)
        faded = !touchExploration
    }
    val alpha by animateFloatAsState(if (faded) 0.35f else 1f, label = "handle")
    Surface(
        onClick = onShow,
        modifier = modifier.alpha(alpha),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 6.dp,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            EdgeArrow(edge, stringResource(R.string.show_controls), inward = true)
        }
    }
}

private const val HANDLE_FADE_MS = 4_000L

/** An arrow pointing at [edge], or away from it into the screen. Left and right are the screen's, in any language. */
@Composable
private fun EdgeArrow(edge: ControlsEdge, description: String, inward: Boolean = false) {
    val degrees = when (edge) {
        ControlsEdge.TOP -> 0f
        ControlsEdge.RIGHT -> 90f
        ControlsEdge.BOTTOM, ControlsEdge.AUTO -> 180f
        ControlsEdge.LEFT -> 270f
    } + if (inward) 180f else 0f
    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = description, modifier = Modifier.rotate(degrees))
}

@Composable
private fun PasteMenu(hasLoginPassword: Boolean, onPaste: () -> Unit, onPassword: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.ContentPaste, contentDescription = stringResource(R.string.paste))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.paste_from_device)) }, onClick = { open = false; onPaste() })
            DropdownMenuItem(
                text = { Text(stringResource(R.string.paste_login_password)) },
                onClick = { open = false; onPassword() },
                enabled = hasLoginPassword,
            )
        }
    }
}

@Composable
private fun ShortcutMenu(onShortcut: (Shortcut) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.KeyboardCommandKey, contentDescription = stringResource(R.string.shortcuts))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Shortcut.Category.entries.forEachIndexed { index, category ->
                if (index > 0) HorizontalDivider()
                MenuHeading(stringResource(category.title))
                Shortcut.catalog.filter { it.category == category }.forEach { shortcut ->
                    DropdownMenuItem(
                        text = { Text(stringResource(shortcut.title)) },
                        trailingIcon = { Text(shortcut.symbols, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        onClick = { open = false; onShortcut(shortcut) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreMenu(
    zoomMode: ZoomMode,
    onZoom: (ZoomMode) -> Unit,
    displays: DisplayLayout?,
    onDisplay: (Long?) -> Unit,
    fullScreen: Boolean,
    onFullScreen: (Boolean) -> Unit,
    controlsEdge: ControlsEdge,
    onControlsEdge: (ControlsEdge) -> Unit,
    onDisconnect: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (mode in listOf(ZoomMode.FIT, ZoomMode.FILL, ZoomMode.ACTUAL_SIZE)) {
                DisplayItem(stringResource(zoomModeName(mode)), zoomMode == mode) { open = false; onZoom(mode) }
            }
            HorizontalDivider()
            DisplayItem(stringResource(R.string.full_screen), fullScreen) { open = false; onFullScreen(!fullScreen) }
            HorizontalDivider()
            // The way to move the strip without dragging it, for TalkBack and switch access.
            MenuHeading(stringResource(R.string.controls_position))
            for (edge in ControlsEdge.entries) {
                DisplayItem(stringResource(edgeName(edge)), controlsEdge == edge) { open = false; onControlsEdge(edge) }
            }
            if (displays != null) {
                HorizontalDivider()
                DisplayItem(stringResource(R.string.all_displays), displays.currentScreen == null) { open = false; onDisplay(null) }
                displays.screens.forEachIndexed { index, screen ->
                    DisplayItem(stringResource(R.string.display_number, index + 1), displays.currentScreen == screen.id) {
                        open = false
                        onDisplay(screen.id)
                    }
                }
                HorizontalDivider()
            }
            DropdownMenuItem(text = { Text(stringResource(R.string.disconnect)) }, onClick = { open = false; onDisconnect() })
        }
    }
}

/**
 * The zoom as a share of actual size, shown for a moment whenever it changes, with the mode's name
 * when it is one. Reads the live display itself, so only this chip recomposes during a pinch.
 */
@Composable
fun ZoomChip(display: StateFlow<SessionDisplay>, modifier: Modifier) {
    val viewport = display.collectAsStateWithLifecycle().value.viewport ?: return
    val percent = (viewport.scale * 100).roundToInt()
    var shown by remember { mutableStateOf(false) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(percent, viewport.mode) {
        // Not when the session opens: only a change the person made.
        if (first) {
            first = false
            return@LaunchedEffect
        }
        shown = true
        kotlinx.coroutines.delay(ZOOM_CHIP_MS)
        shown = false
    }
    AnimatedVisibility(shown, modifier, enter = fadeIn(), exit = fadeOut()) {
        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.inverseSurface) {
            val label = if (viewport.mode == ZoomMode.FREE) {
                stringResource(R.string.zoom_percent, percent)
            } else {
                stringResource(R.string.zoom_mode_percent, stringResource(zoomModeName(viewport.mode)), percent)
            }
            Text(
                label,
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

private const val ZOOM_CHIP_MS = 1_200L

private fun zoomModeName(mode: ZoomMode) = when (mode) {
    ZoomMode.FIT, ZoomMode.FREE -> R.string.scale_to_fit
    ZoomMode.FILL -> R.string.fill_screen
    ZoomMode.ACTUAL_SIZE -> R.string.actual_size
}

/** Steps through fit, fill and actual size. The glyph shows the mode now in use. */
@Composable
private fun ZoomButton(mode: ZoomMode, onNext: () -> Unit) {
    val current = if (mode == ZoomMode.FREE) stringResource(R.string.zoom) else stringResource(zoomModeName(mode))
    IconButton(
        onClick = onNext,
        modifier = Modifier.semantics { stateDescription = current },
    ) {
        Icon(
            when (mode) {
                ZoomMode.FIT -> Icons.Filled.FitScreen
                ZoomMode.FILL -> Icons.Filled.Fullscreen
                ZoomMode.ACTUAL_SIZE -> Icons.Filled.CropFree
                ZoomMode.FREE -> Icons.Filled.ZoomIn
            },
            contentDescription = stringResource(R.string.zoom),
        )
    }
}

@Composable
private fun DisplayItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = { if (selected) Icon(Icons.Filled.Check, contentDescription = null) },
        onClick = onClick,
    )
}


@Composable
private fun MenuHeading(text: String) {
    Text(
        text,
        Modifier.padding(horizontal = 12.dp, vertical = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun edgeName(edge: ControlsEdge) = when (edge) {
    ControlsEdge.AUTO -> R.string.controls_auto
    ControlsEdge.BOTTOM -> R.string.controls_bottom
    ControlsEdge.TOP -> R.string.controls_top
    ControlsEdge.LEFT -> R.string.controls_left
    ControlsEdge.RIGHT -> R.string.controls_right
}
