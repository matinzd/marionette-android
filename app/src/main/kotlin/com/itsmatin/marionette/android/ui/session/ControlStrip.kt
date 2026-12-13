package com.itsmatin.marionette.android.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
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
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SignalWifiBad
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.VerticalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Room the docked strip takes from the remote screen: the floating toolbar (64dp) and its 8dp
 * margin. Labelled buttons make a row 8dp taller, and a column as wide as a button (80dp) and the
 * toolbar's padding.
 */
fun stripReserve(labelled: Boolean, vertical: Boolean) = when {
    !labelled -> 72.dp
    vertical -> 104.dp
    else -> 80.dp
}

/**
 * The session's controls on [edge] of a full-size box: a Material floating toolbar that can be
 * dragged by its grip to another edge and folded to a handle.
 */
@Composable
fun BoxScope.DockedControls(
    state: SessionUiState,
    edge: ControlsEdge,
    /** Folds and hinges that split the window, in window pixels. */
    hinges: List<Rect>,
    viewModel: SessionViewModel,
    onKeyboard: () -> Unit,
    onDisconnect: () -> Unit,
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var boxOrigin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.matchParentSize().onSizeChanged { boxSize = it }.onGloballyPositioned { boxOrigin = it.positionInWindow() })
    // Off the fold: the strip, or its handle, stays in the half after it.
    val (spanStart, spanEnd) = stripSpan(
        edge,
        boxSize.width.toFloat(),
        boxSize.height.toFloat(),
        hinges.map { it.translate(-boxOrigin) },
    )
    val density = LocalDensity.current
    val span = with(density) {
        val before = spanStart.toDp()
        val after = ((if (edge.isVertical) boxSize.height else boxSize.width) - spanEnd).coerceAtLeast(0f).toDp()
        if (edge.isVertical) Modifier.padding(top = before, bottom = after) else Modifier.absolutePadding(left = before, right = after)
    }
    Box(Modifier.matchParentSize().then(span)) { StripOrHandle(state, edge, spanEnd - spanStart, boxSize, boxOrigin, viewModel, onKeyboard, onDisconnect) }
}

@Composable
private fun BoxScope.StripOrHandle(
    state: SessionUiState,
    edge: ControlsEdge,
    /** The strip's room along its edge, in pixels. */
    room: Float,
    boxSize: IntSize,
    boxOrigin: Offset,
    viewModel: SessionViewModel,
    onKeyboard: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val alignment = when (edge) {
        ControlsEdge.TOP -> Alignment.TopCenter
        ControlsEdge.LEFT -> AbsoluteAlignment.CenterLeft
        ControlsEdge.RIGHT -> AbsoluteAlignment.CenterRight
        ControlsEdge.BOTTOM, ControlsEdge.AUTO -> Alignment.BottomCenter
    }
    val weak by viewModel.link.collectWeak()
    if (state.controlsCollapsed) {
        ControlsHandle(edge, state.isNotSecure, weak, onShow = { viewModel.setControlsCollapsed(false) }, Modifier.align(alignment).padding(8.dp))
        return
    }
    // A floating toolbar stays whole on screen: what does not fit on a narrow phone goes into More.
    val length = with(LocalDensity.current) { room.toDp() }
    val item = when {
        !LocalStripLabels.current -> STRIP_ITEM
        edge.isVertical -> LABELLED_ITEM_HEIGHT
        else -> LABELLED_ITEM_WIDTH
    }
    val fits = if (boxSize == IntSize.Zero) OPTIONAL_ITEMS else stripFits(length, state.isNotSecure, weak, state.displays != null, item)
    var drag by remember(edge) { mutableStateOf(Offset.Zero) }
    StripToolbar(
        vertical = edge.isVertical,
        modifier = Modifier
            .align(alignment)
            .padding(8.dp)
            .offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) },
        leading = {
            StripGrip(
                edge,
                boxSize,
                boxOrigin,
                onDrag = { drag = it },
                onDrop = { target -> if (target != edge) viewModel.setControlsEdge(target) },
            )
        },
        trailing = {
            IconButton(onClick = { viewModel.setControlsCollapsed(true) }) {
                EdgeArrow(edge, stringResource(R.string.hide_controls))
            }
        },
    ) {
        StripItems(fits, state, viewModel, keyboardShown = false, onKeyboard = onKeyboard, onDisconnect = onDisconnect)
    }
}

/**
 * The strip's grip: dragging it moves the strip by [onDrag]'s offset, and letting go drops it on
 * the edge of the [boxSize] box nearest the grip.
 */
@Composable
internal fun StripGrip(
    edge: ControlsEdge,
    boxSize: IntSize,
    /** Where the box is in the window. */
    boxOrigin: Offset,
    onDrag: (Offset) -> Unit,
    onDrop: (ControlsEdge) -> Unit,
) {
    var drag by remember(edge) { mutableStateOf(Offset.Zero) }
    // The grip is under the finger, so its centre says where the strip was dropped. The pill's
    // centre does not: a side strip in landscape is nearly as tall as the screen.
    var gripCentre by remember { mutableStateOf(Offset.Zero) }
    // The drag handler outlives a recomposition, so it reads the box size the strip has now.
    val box by rememberUpdatedState(boxSize)
    val grip = Modifier.pointerInput(edge) {
        detectDragGestures(
            onDragEnd = {
                val target = ControlsEdge.nearest(gripCentre.x, gripCentre.y, box.width.toFloat(), box.height.toFloat())
                drag = Offset.Zero
                onDrag(drag)
                onDrop(target)
            },
            onDragCancel = { drag = Offset.Zero; onDrag(drag) },
        ) { change, amount ->
            change.consume()
            drag += amount
            onDrag(drag)
        }
    }
    // At a side edge the grip is in the system Back gesture's zone: a drag here moves the strip.
    Box(
        grip.systemGestureExclusion().size(48.dp).onGloballyPositioned { gripCentre = it.boundsInWindow().center - boxOrigin },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.DragIndicator, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The strip as a row over the system keyboard and the key bar. */
@Composable
fun KeyboardControls(
    state: SessionUiState,
    viewModel: SessionViewModel,
    keyboardShown: Boolean,
    onKeyboard: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.padding(8.dp), contentAlignment = Alignment.Center) {
        StripToolbar(vertical = false, Modifier) {
            StripItems(OPTIONAL_ITEMS, state, viewModel, keyboardShown, onKeyboard, onDisconnect)
        }
    }
}

/**
 * Material's floating toolbar, always expanded: folding is the strip's own handle. [leading] and
 * [trailing] (the grip and Hide) always show; the items between them scroll rather than clip if a
 * cutout or an odd window still leaves too little room.
 *
 * All three go in the toolbar's content, in one row or column, and its own slots stay empty. The
 * toolbar puts its content in a row of its own that takes all the room the leading slot leaves,
 * so a scrolling middle there pushed a trailing slot out (Hide was cut to nothing). Empty slots are
 * still given: with none the toolbar pads its middle to balance it, which here made the strip far
 * taller than 64dp. They also keep TalkBack's "Collapse toolbar" action from hiding the grip and Hide.
 */
@Composable
internal fun StripToolbar(
    vertical: Boolean,
    modifier: Modifier,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    if (vertical) {
        VerticalFloatingToolbar(
            expanded = true,
            modifier,
            leadingContent = {},
            trailingContent = {},
            expandedShadowElevation = STRIP_ELEVATION,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                leading()
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { content() }
                trailing()
            }
        }
    } else {
        HorizontalFloatingToolbar(
            expanded = true,
            modifier,
            leadingContent = {},
            trailingContent = {},
            expandedShadowElevation = STRIP_ELEVATION,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                leading()
                Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState())) { content() }
                trailing()
            }
        }
    }
}

/** It floats over a black surround as much as over the picture: a shadow keeps its outline. */
private val STRIP_ELEVATION = 6.dp

/** The buttons that may go into More when the strip is too short: keyboard, input mode, zoom, paste, shortcuts. */
private const val OPTIONAL_ITEMS = 5

private val STRIP_ITEM = 48.dp

/** A button with a label under its icon, on an expanded-width window. */
private val LABELLED_ITEM_WIDTH = 80.dp
private val LABELLED_ITEM_HEIGHT = 56.dp

/**
 * How many optional buttons fit on a strip [length] long. The open lock and the display button
 * never go into More, so their room is kept; the weak link mark takes its room while it shows.
 */
fun stripFits(length: Dp, notSecure: Boolean, weak: Boolean, displays: Boolean, item: Dp = STRIP_ITEM): Int {
    val fixed = listOf(notSecure, weak, displays).count { it }
    // The grip and Hide stay icon buttons; More is a strip button like the rest.
    val frame = STRIP_ITEM * 2 + item + 32.dp
    return ((length - frame - item * fixed) / item).toInt().coerceIn(0, OPTIONAL_ITEMS)
}

/** The strip's buttons; the first [fits] optional ones show, the rest are in More. */
@Composable
private fun StripItems(
    fits: Int,
    state: SessionUiState,
    viewModel: SessionViewModel,
    keyboardShown: Boolean,
    onKeyboard: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val trackpad = state.inputMode == InputMode.TRACKPAD
    val toggleInputMode = { viewModel.setInputMode(if (trackpad) InputMode.TOUCH else InputMode.TRACKPAD) }
    var shortcutsOpen by remember { mutableStateOf(false) }
    var securityDetails by remember { mutableStateOf(false) }
    var linkDetails by remember { mutableStateOf(false) }
    val weak by viewModel.link.collectWeak()
    // Comes in as the "Not Secure" banner goes, and stays: the warning without covering the picture.
    AnimatedVisibility(state.isNotSecure && !state.notSecureBanner, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
        StripButton(Icons.Filled.LockOpen, stringResource(R.string.not_secure), onClick = { securityDetails = true }, tint = MaterialTheme.colorScheme.error)
    }
    // On the strip as the lock is, not over the picture, and only while nothing comes.
    AnimatedVisibility(weak, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
        StripButton(
            Icons.Filled.SignalWifiBad,
            stringResource(R.string.strip_weak),
            description = stringResource(R.string.weak_connection),
            onClick = { linkDetails = true },
            tint = MaterialTheme.colorScheme.error,
        )
    }
    state.displays?.let { DisplayButton(it, onDisplay = viewModel::selectDisplay) }
    if (fits > 0) {
        StripButton(Icons.Filled.Keyboard, stringResource(R.string.keyboard), onClick = onKeyboard, checked = keyboardShown)
    }
    if (fits > 1) {
        StripButton(
            if (trackpad) Icons.Filled.Mouse else Icons.Filled.TouchApp,
            stringResource(if (trackpad) R.string.strip_trackpad else R.string.strip_touch),
            description = stringResource(if (trackpad) R.string.switch_to_touch else R.string.switch_to_trackpad),
            onClick = toggleInputMode,
        )
    }
    if (fits > 2) ZoomButton(state.zoomMode, onNext = viewModel::nextZoomMode)
    if (fits > 3) PasteMenu(state.hasLoginPassword, onPaste = viewModel::paste, onPassword = viewModel::typeLoginPassword)
    if (fits > 4) {
        Box {
            StripButton(Icons.Filled.KeyboardCommandKey, stringResource(R.string.shortcuts), onClick = { shortcutsOpen = true })
            ShortcutMenu(shortcutsOpen, onDismiss = { shortcutsOpen = false }, onShortcut = viewModel::shortcut)
        }
    }
    MoreMenu(
        overflow = {
            if (fits <= 0) {
                DropdownMenuItem(text = { Text(stringResource(R.string.keyboard)) }, onClick = { it(); onKeyboard() })
            }
            if (fits <= 1) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (trackpad) R.string.switch_to_touch else R.string.switch_to_trackpad)) },
                    onClick = { it(); toggleInputMode() },
                )
            }
            // Zoom has its own place in More: the zoom modes below.
            if (fits <= 3) {
                DropdownMenuItem(text = { Text(stringResource(R.string.paste_from_device)) }, onClick = { it(); viewModel.paste() })
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.paste_login_password)) },
                    onClick = { it(); viewModel.typeLoginPassword() },
                    enabled = state.hasLoginPassword,
                )
            }
            if (fits <= 4) {
                DropdownMenuItem(text = { Text(stringResource(R.string.shortcuts)) }, onClick = { it(); shortcutsOpen = true })
            }
            if (fits < OPTIONAL_ITEMS) HorizontalDivider()
        },
        shortcuts = { if (fits <= 4) ShortcutMenu(shortcutsOpen, onDismiss = { shortcutsOpen = false }, onShortcut = viewModel::shortcut) },
        link = viewModel.link,
        zoomMode = state.zoomMode,
        onZoom = viewModel::setZoomMode,
        fullScreen = state.fullScreen,
        onFullScreen = viewModel::setFullScreen,
        controlsEdge = state.controlsEdge,
        onControlsEdge = viewModel::setControlsEdge,
        onDisconnect = onDisconnect,
    )
    if (securityDetails && state.isNotSecure) NotSecureDialog(onDismiss = { securityDetails = false })
    if (linkDetails) WeakConnectionDialog(viewModel.link, onDismiss = { linkDetails = false })
}

/** Whether the link is weak, without recomposing for every new sample. */
@Composable
private fun StateFlow<LinkStats>.collectWeak(): State<Boolean> =
    remember(this) { map { it.weak }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)

/** How long nothing has come; it closes by itself once something does. */
@Composable
private fun WeakConnectionDialog(link: StateFlow<LinkStats>, onDismiss: () -> Unit) {
    val seconds = link.collectAsStateWithLifecycle().value.silentSeconds
    LaunchedEffect(seconds == null) { if (seconds == null) onDismiss() }
    if (seconds == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.SignalWifiBad, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.weak_connection)) },
        text = { Text(pluralStringResource(R.plurals.weak_connection_details, seconds, seconds)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/** What "Not Secure" means, from the strip's open lock. The banner it replaces had no actions either. */
@Composable
private fun NotSecureDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.LockOpen, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.not_secure)) },
        text = { Text(stringResource(R.string.not_secure_details)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/**
 * The folded strip: a small button on the edge that fades after a few seconds, so little is left
 * over the picture. Not with TalkBack, which cannot find a button by sight. On a session without
 * encryption, or while the link is weak, an error dot on it, which does not fade, keeps the
 * warning in sight.
 */
@Composable
private fun ControlsHandle(edge: ControlsEdge, notSecure: Boolean, weak: Boolean, onShow: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    // TalkBack can be turned on while the handle shows (for example with the volume key shortcut).
    var touchExploration by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val manager = context.getSystemService(AccessibilityManager::class.java)
        touchExploration = manager?.isTouchExplorationEnabled == true
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { touchExploration = it }
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    var faded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(HANDLE_FADE_MS)
        faded = true
    }
    val alpha by animateFloatAsState(if (faded && !touchExploration) 0.35f else 1f, label = "handle")
    val description = listOfNotNull(
        stringResource(R.string.show_controls),
        if (notSecure) stringResource(R.string.not_secure) else null,
        if (weak) stringResource(R.string.weak_connection) else null,
    ).joinToString(". ")
    Box(modifier) {
        Surface(
            onClick = onShow,
            modifier = Modifier.alpha(alpha),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
            // A faded handle must still stand out on a black desktop.
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shadowElevation = 6.dp,
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                EdgeArrow(edge, description, inward = true)
            }
        }
        // On the round handle's rim at the upper trailing corner, where Material puts a badge.
        if (notSecure || weak) Badge(Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 5.dp).size(8.dp))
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
        StripButton(Icons.Filled.ContentPaste, stringResource(R.string.paste), onClick = { open = true })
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
private fun ShortcutMenu(open: Boolean, onDismiss: () -> Unit, onShortcut: (Shortcut) -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        Shortcut.Category.entries.forEachIndexed { index, category ->
            if (index > 0) HorizontalDivider()
            MenuHeading(stringResource(category.title))
            Shortcut.catalog.filter { it.category == category }.forEach { shortcut ->
                DropdownMenuItem(
                    text = { Text(stringResource(shortcut.title)) },
                    trailingIcon = { Text(shortcut.symbols, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    onClick = { onDismiss(); onShortcut(shortcut) },
                )
            }
        }
    }
}

@Composable
private fun MoreMenu(
    /** Strip buttons that did not fit; each item gets a way to close the menu. */
    overflow: @Composable (close: () -> Unit) -> Unit,
    /** The shortcut menu, anchored here when its button did not fit. */
    shortcuts: @Composable () -> Unit,
    link: StateFlow<LinkStats>,
    zoomMode: ZoomMode,
    onZoom: (ZoomMode) -> Unit,
    fullScreen: Boolean,
    onFullScreen: (Boolean) -> Unit,
    controlsEdge: ControlsEdge,
    onControlsEdge: (ControlsEdge) -> Unit,
    onDisconnect: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        StripButton(Icons.Filled.MoreVert, stringResource(R.string.more), onClick = { open = true })
        shortcuts()
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            overflow { open = false }
            for (mode in listOf(ZoomMode.FIT, ZoomMode.FILL, ZoomMode.ACTUAL_SIZE)) {
                DisplayItem(stringResource(zoomModeName(mode)), zoomMode == mode) { open = false; onZoom(mode) }
            }
            HorizontalDivider()
            DisplayItem(stringResource(R.string.full_screen), fullScreen, toggle = true) { open = false; onFullScreen(!fullScreen) }
            HorizontalDivider()
            // The way to move the strip without dragging it, for TalkBack and switch access.
            MenuHeading(stringResource(R.string.controls_position))
            for (edge in ControlsEdge.entries) {
                DisplayItem(stringResource(edgeName(edge)), controlsEdge == edge) { open = false; onControlsEdge(edge) }
            }
            HorizontalDivider()
            LinkReadout(link)
            HorizontalDivider()
            DropdownMenuItem(text = { Text(stringResource(R.string.disconnect)) }, onClick = { open = false; onDisconnect() })
        }
    }
}

/** What the zoom chip shows, and the view size it was for. */
private data class ZoomLevel(val percent: Int, val mode: ZoomMode, val viewWidth: Float, val viewHeight: Float)

/**
 * The zoom as a share of actual size, shown for a moment when the person changes it, with the
 * mode's name when it is one. Reads only the zoom from the live display, so a pan or a pointer
 * move does not recompose it, and a new view size (the session opening, a rotation, the strip
 * moving) does not show it.
 */
@Composable
fun ZoomChip(display: StateFlow<SessionDisplay>, modifier: Modifier) {
    val levels = remember(display) {
        display.mapNotNull { d ->
            d.viewport?.let { ZoomLevel((it.scale * 100).roundToInt(), it.mode, it.viewWidth, it.viewHeight) }
        }.distinctUntilChanged()
    }
    val level = levels.collectAsStateWithLifecycle(null).value ?: return
    var previous by remember { mutableStateOf<ZoomLevel?>(null) }
    var shown by remember { mutableStateOf(false) }
    // Read out once the zoom settles, not at every step of a pinch.
    var announced by remember { mutableStateOf("") }
    val label = if (level.mode == ZoomMode.FREE) {
        stringResource(R.string.zoom_percent, level.percent)
    } else {
        stringResource(R.string.zoom_mode_percent, stringResource(zoomModeName(level.mode)), level.percent)
    }
    LaunchedEffect(level) {
        val before = previous
        previous = level
        if (before == null || before.viewWidth != level.viewWidth || before.viewHeight != level.viewHeight) return@LaunchedEffect
        shown = true
        kotlinx.coroutines.delay(ZOOM_SETTLE_MS)
        announced = label
        kotlinx.coroutines.delay(ZOOM_CHIP_MS - ZOOM_SETTLE_MS)
        shown = false
    }
    AnimatedVisibility(shown, modifier, enter = fadeIn(), exit = fadeOut()) {
        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.inverseSurface) {
            Text(
                label,
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp).clearAndSetSemantics {
                    contentDescription = announced
                    liveRegion = LiveRegionMode.Polite
                },
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

private const val ZOOM_SETTLE_MS = 400L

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
    StripButton(
        when (mode) {
            ZoomMode.FIT -> Icons.Filled.FitScreen
            ZoomMode.FILL -> Icons.Filled.Fullscreen
            ZoomMode.ACTUAL_SIZE -> Icons.Filled.CropFree
            ZoomMode.FREE -> Icons.Filled.ZoomIn
        },
        stringResource(R.string.zoom),
        onClick = onNext,
        modifier = Modifier.semantics { stateDescription = current },
    )
}

/** The strip shows a label under each button: set on an expanded-width window (see [stripLabels]). */
val LocalStripLabels = staticCompositionLocalOf { false }

/**
 * A strip button: an icon button, or on a wide window a wider button with a short [label] under
 * its icon. [description] is what TalkBack reads; [checked] makes it a toggle.
 */
@Composable
private fun StripButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String = label,
    checked: Boolean? = null,
    tint: Color? = null,
    badge: (@Composable BoxScope.() -> Unit)? = null,
) {
    val glyph = @Composable {
        val color = tint ?: LocalContentColor.current
        if (badge == null) {
            Icon(icon, contentDescription = description, tint = color)
        } else {
            BadgedBox(badge = badge) { Icon(icon, contentDescription = description, tint = color) }
        }
    }
    if (!LocalStripLabels.current) {
        if (checked == null) {
            IconButton(onClick = onClick, modifier = modifier) { glyph() }
        } else {
            IconToggleButton(checked = checked, onCheckedChange = { onClick() }, modifier = modifier) { glyph() }
        }
        return
    }
    val action = if (checked == null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = { onClick() })
    }
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            // Taller at a large font size, so the label is not cut off.
            .width(LABELLED_ITEM_WIDTH)
            .heightIn(min = LABELLED_ITEM_HEIGHT)
            .clip(MaterialTheme.shapes.medium)
            .background(if (checked == true) colors.secondaryContainer else Color.Transparent)
            .then(action),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (checked == true) colors.onSecondaryContainer else LocalContentColor.current) {
            glyph()
            Text(
                label,
                // The icon already says it to TalkBack.
                Modifier.padding(top = 4.dp).clearAndSetSemantics {},
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** On the strip when the Mac has more than one display: which one shows, and a menu to change it. */
@Composable
private fun DisplayButton(displays: DisplayLayout, onDisplay: (Long?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val index = displays.screens.indexOfFirst { it.id == displays.currentScreen }
    val current = if (index < 0) stringResource(R.string.all_displays) else stringResource(R.string.display_number, index + 1)
    Box {
        StripButton(
            Icons.Filled.Monitor,
            if (index < 0) stringResource(R.string.strip_all_displays) else current,
            description = stringResource(R.string.displays),
            onClick = { open = true },
            modifier = Modifier.semantics { stateDescription = current },
            // TalkBack hears the display from the state description, so not the number again.
            badge = if (index >= 0) ({ Badge { Text("${index + 1}", Modifier.clearAndSetSemantics {}) } }) else null,
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DisplayItem(stringResource(R.string.all_displays), index < 0) { open = false; onDisplay(null) }
            displays.screens.forEachIndexed { i, screen ->
                DisplayItem(stringResource(R.string.display_number, i + 1), i == index) { open = false; onDisplay(screen.id) }
            }
        }
    }
}

@Composable
private fun DisplayItem(label: String, selected: Boolean, toggle: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        // The check mark is drawn only; TalkBack needs to hear which choice is on.
        modifier = Modifier.semantics {
            if (toggle) {
                role = Role.Checkbox
                toggleableState = ToggleableState(selected)
            } else {
                role = Role.RadioButton
                this.selected = selected
            }
        },
        trailingIcon = { if (selected) Icon(Icons.Filled.Check, contentDescription = null) },
        onClick = onClick,
    )
}


/** What was measured about the link, live while More is open. */
@Composable
private fun LinkReadout(link: StateFlow<LinkStats>) {
    val stats by link.collectAsStateWithLifecycle()
    MenuHeading(stringResource(R.string.link_heading))
    val updates = stats.updatesPerSecond
    MenuNote(if (updates == null) stringResource(R.string.link_updates_measuring) else stringResource(R.string.link_updates, updates))
    val roundTrip = stats.roundTripMillis
    MenuNote(
        when {
            roundTrip != null -> stringResource(R.string.link_round_trip, roundTrip)
            stats.measuresRoundTrip -> stringResource(R.string.link_round_trip_waiting)
            else -> stringResource(R.string.link_round_trip_none)
        },
    )
    if (stats.weak) MenuNote(stringResource(R.string.weak_connection), MaterialTheme.colorScheme.error)
}

@Composable
private fun MenuNote(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = color)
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
