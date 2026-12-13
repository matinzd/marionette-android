package com.itsmatin.marionette.android.ui.session

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardCommandKey
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.input.HardwareKeys
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.input.Shortcut
import com.itsmatin.marionette.android.input.Viewport
import com.itsmatin.marionette.android.input.ZoomMode
import com.itsmatin.marionette.android.ui.DeviceUnlock
import com.itsmatin.marionette.android.ui.HelpSheet
import com.itsmatin.marionette.android.ui.LocalNetwork
import com.itsmatin.marionette.android.ui.rememberLocalNetworkPermission
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.HelpTopic
import com.itsmatin.marionette.android.vnc.RecoveryAction
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionScreen(viewModel: SessionViewModel, onClose: () -> Unit, onEdit: (String) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Read only while drawing, so a new frame redraws the picture without recomposing the screen.
    val frame = viewModel.frame.collectAsStateWithLifecycle()
    val cursor by viewModel.cursor.collectAsStateWithLifecycle()
    val close = {
        viewModel.disconnect()
        onClose()
    }
    BackHandler(onBack = close)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onBackground() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onForeground() }

    val context = LocalContext.current
    var helpTopic by rememberSaveable { mutableStateOf<HelpTopic?>(null) }
    // Asked once on the way in if still open: without it a computer at home cannot be reached.
    val localNetwork = rememberLocalNetworkPermission { granted ->
        if (granted && viewModel.uiState.value.status is SessionStatus.Failed) viewModel.retry()
    }
    val isDemo = state.computer?.isDemo
    LaunchedEffect(isDemo) { if (isDemo == false && !localNetwork.isGranted) localNetwork.request() }
    val unlockTitle = stringResource(R.string.unlock_title)
    // Taken away when the screen goes (Back, rotation): a rotated screen asks again, a closed one not at all.
    DisposableEffect(state.needsUnlock) {
        val cancel = if (state.needsUnlock) DeviceUnlock.request(context, unlockTitle, viewModel::unlocked) else null
        onDispose { cancel?.invoke() }
    }

    // The remote screen is drawn on black in both themes, so the system bar icons stay light here.
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val lightStatus = controller?.isAppearanceLightStatusBars
        val lightNavigation = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        onDispose {
            lightStatus?.let { controller.isAppearanceLightStatusBars = it }
            lightNavigation?.let { controller.isAppearanceLightNavigationBars = it }
        }
    }
    // A person watching or typing on a hardware keyboard does not touch the screen.
    val view = LocalView.current
    val connected = state.status == SessionStatus.Connected
    // Full screen only while the remote screen shows: prompts and failures keep the bars.
    val immersive = state.fullScreen && (connected || state.status is SessionStatus.Reconnecting)
    DisposableEffect(activity, immersive) {
        val controller = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (immersive) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (immersive) controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(view, connected) {
        view.keepScreenOn = connected
        onDispose { view.keepScreenOn = false }
    }

    var keyboardWanted by rememberSaveable { mutableStateOf(false) }
    // Counts requests to show the keyboard, so a second request after Back hid it shows it again.
    var keyboardRequests by remember { mutableIntStateOf(0) }
    val imeVisible = WindowInsets.isImeVisible

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val viewport = state.viewport
        val cursorImage = remember(cursor) {
            cursor?.takeIf { it.width > 0 && it.height > 0 }?.let { shape ->
                android.graphics.Bitmap.createBitmap(shape.argb, shape.width, shape.height, android.graphics.Bitmap.Config.ARGB_8888)
                    .asImageBitmap()
            }
        }
        val screenLabel = stringResource(R.string.remote_screen, state.computer?.displayName.orEmpty())
        // A hardware keyboard types into the remote screen whenever the system keyboard is not up,
        // so the screen holds the focus then.
        val screenFocus = remember { FocusRequester() }
        LaunchedEffect(connected, keyboardWanted) {
            if (connected && !keyboardWanted) screenFocus.requestFocus()
        }
        Box(
            Modifier
                .fillMaxSize()
                // Clear of the system bars, the cutout and the keyboard: what is typed stays in view,
                // and the edges are not under the status bar or the gesture bar.
                .windowInsetsPadding(WindowInsets.safeDrawing)
                // TalkBack cannot read a picture of a desktop; it can at least say what it is.
                .semantics { contentDescription = screenLabel }
                .onSizeChanged { viewModel.layout(it.width.toFloat(), it.height.toFloat()) }
                .focusRequester(screenFocus)
                .onKeyEvent { event ->
                    val native = event.nativeKeyEvent
                    val action = HardwareKeys.translate(
                        native.keyCode, native.unicodeChar,
                        ctrl = native.isCtrlPressed, alt = native.isAltPressed, meta = native.isMetaPressed, shift = native.isShiftPressed,
                    ) ?: return@onKeyEvent false
                    // Down sends the stroke; the matching up is only taken, so the system does not act on it.
                    if (event.type == KeyEventType.KeyDown) viewModel.hardwareKey(action)
                    true
                }
                .focusable()
                .remoteGestures(viewModel),
        ) {
            if (viewport != null) {
                // Clipped: a zoomed picture stays in its box, off the bars and the controls.
                Canvas(Modifier.fillMaxSize().clipToBounds()) {
                    val current = frame.value ?: return@Canvas
                    drawImage(
                        current.bitmap.asImageBitmap(),
                        dstOffset = IntOffset(viewport.offset.x.roundToInt(), viewport.offset.y.roundToInt()),
                        dstSize = IntSize(viewport.contentWidth.roundToInt(), viewport.contentHeight.roundToInt()),
                        filterQuality = if (viewport.scale < 1f) FilterQuality.Low else FilterQuality.None,
                    )
                    // The Mac sends its pointer as a shape for the viewer to draw where the pointer is.
                    val shape = cursor
                    val pointer = state.pointer
                    if (shape != null && cursorImage != null && pointer != null) {
                        val at = viewport.toView(pointer)
                        val scale = viewport.scale
                        drawImage(
                            cursorImage,
                            dstOffset = IntOffset(
                                (at.x - shape.hotspotX * scale).roundToInt(),
                                (at.y - shape.hotspotY * scale).roundToInt(),
                            ),
                            dstSize = IntSize((shape.width * scale).roundToInt().coerceAtLeast(1), (shape.height * scale).roundToInt().coerceAtLeast(1)),
                        )
                    }
                }
            }
        }

        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            StatusBanner(state, onDismiss = viewModel::dismissUnencryptedNotice, onDismissPasswordNotice = viewModel::dismissPasswordNotSaved)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (val status = state.status) {
                    SessionStatus.Loading, SessionStatus.Connecting -> if (
                        state.credentialPrompt == null && state.sessionChoice == null && state.unencryptedWarning == null
                    ) {
                        ConnectingCard(state.computer?.displayName.orEmpty(), state.waitingFor, onCancel = close)
                    }
                    is SessionStatus.Failed -> FailureCard(
                        title = if (status.localNetworkBlocked) stringResource(R.string.local_network_off_title) else failureTitle(status.failure),
                        message = if (status.localNetworkBlocked) {
                            stringResource(R.string.local_network_off)
                        } else {
                            failureMessage(status.failure, state.computer?.config?.host.orEmpty())
                        },
                        actions = if (status.localNetworkBlocked) LOCAL_NETWORK_ACTIONS else status.failure.recoveryActions,
                        onAction = { action ->
                            when (action) {
                                RecoveryAction.OPEN_SETTINGS -> LocalNetwork.openAppSettings(context)
                                RecoveryAction.SHOW_SCREEN_SHARING_HELP, RecoveryAction.SHOW_LOCAL_NETWORK_HELP -> helpTopic = action.helpTopic
                                RecoveryAction.RETRY -> viewModel.retry()
                                RecoveryAction.EDIT_CONNECTION, RecoveryAction.EDIT_CREDENTIALS -> {
                                    viewModel.disconnect()
                                    state.computer?.let { onEdit(it.id) }
                                }
                                RecoveryAction.CONNECT_WITHOUT_VERIFYING -> viewModel.connectWithoutVerifying()
                            }
                        },
                        onClose = close,
                    )
                    is SessionStatus.Ended -> FailureCard(
                        title = endTitle(status.reason),
                        message = endMessage(status.reason),
                        actions = listOf(RecoveryAction.RETRY),
                        retryLabel = stringResource(R.string.reconnect),
                        onAction = { viewModel.retry() },
                        onClose = close,
                    )
                    SessionStatus.Missing -> FailureCard(
                        title = stringResource(R.string.computer_missing),
                        message = "",
                        actions = emptyList(),
                        onAction = {},
                        onClose = close,
                    )
                    is SessionStatus.Reconnecting, SessionStatus.Connected -> Unit
                }
            }
            if (state.status == SessionStatus.Connected || state.status is SessionStatus.Reconnecting) {
                if (keyboardWanted && imeVisible) {
                    KeyBar(
                        modifiers = state.modifiers,
                        onModifier = viewModel::tapModifier,
                        onKey = viewModel::pressKey,
                    )
                }
                ControlStrip(
                    state = state,
                    keyboardShown = keyboardWanted && imeVisible,
                    onKeyboard = {
                        if (keyboardWanted && imeVisible) {
                            keyboardWanted = false
                        } else {
                            keyboardWanted = true
                            keyboardRequests++
                        }
                    },
                    viewModel = viewModel,
                    onDisconnect = close,
                )
            }
        }

        // The system keyboard types into this invisible field (see KeyboardInput).
        KeyboardInput(
            visible = keyboardWanted,
            requests = keyboardRequests,
            onHidden = { keyboardWanted = false },
            onText = viewModel::typeText,
            onDelete = viewModel::deleteBackward,
            onKey = viewModel::pressKey,
        )

        state.credentialPrompt?.let { prompt ->
            SignInDialog(
                computerName = state.computer?.displayName.orEmpty(),
                prompt = prompt,
                onSubmit = viewModel::submitCredentials,
                onCancel = viewModel::cancelCredentials,
            )
        }
        helpTopic?.let { HelpSheet(it, onDismiss = { helpTopic = null }) }
        state.sessionChoice?.let { request ->
            SessionChoiceDialog(request, onChoose = viewModel::chooseSession, onCancel = close)
        }
        state.unencryptedWarning?.let { reason ->
            UnencryptedWarningDialog(
                computerName = state.computer?.displayName.orEmpty(),
                reason = reason,
                onAnswer = viewModel::answerUnencrypted,
            )
        }
    }
}

private val LOCAL_NETWORK_ACTIONS = listOf(RecoveryAction.RETRY, RecoveryAction.OPEN_SETTINGS, RecoveryAction.SHOW_LOCAL_NETWORK_HELP)

@Composable
private fun StatusBanner(state: SessionUiState, onDismiss: () -> Unit, onDismissPasswordNotice: () -> Unit) {
    if (state.unencryptedFallback && state.status == SessionStatus.Connected) {
        Notice(stringResource(R.string.unencrypted_fallback_title), stringResource(R.string.unencrypted_fallback), onDismiss)
    }
    if (state.passwordNotSaved && state.status == SessionStatus.Connected) {
        Notice(stringResource(R.string.password_not_saved_title), stringResource(R.string.password_not_saved), onDismissPasswordNotice)
    }
    Row(
        Modifier.fillMaxWidth().padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        val status = state.status
        if (status is SessionStatus.Reconnecting) {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.inverseSurface) {
                Text(
                    stringResource(R.string.reconnecting, status.attempt, status.of),
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        if (status == SessionStatus.Connected && !state.isEncrypted) {
            // Plain VNC is never encrypted; Apple's protocol is (docs/SPEC.md).
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                // A colour with changed alpha is not a theme role, so Surface cannot pick its content colour.
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.LockOpen, contentDescription = null, Modifier.size(16.dp))
                    Text(stringResource(R.string.not_secure), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun Notice(title: String, message: String, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
        Surface(Modifier.widthIn(max = 480.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
            Column(Modifier.padding(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(message, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onDismiss, Modifier.align(Alignment.End)) { Text(stringResource(R.string.dismiss)) }
            }
        }
    }
}

@Composable
private fun BoxCard(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Card(Modifier.widthIn(max = 420.dp)) { content() }
    }
}

@Composable
private fun ConnectingCard(name: String, waitingFor: String?, onCancel: () -> Unit) = BoxCard {
    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CircularProgressIndicator()
        Text(stringResource(R.string.connecting_to, name), style = MaterialTheme.typography.titleMedium)
        if (waitingFor != null) {
            Text(stringResource(R.string.waiting_for_user, waitingFor.ifBlank { stringResource(R.string.session_someone) }))
        }
        TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun FailureCard(
    title: String,
    message: String,
    actions: List<RecoveryAction>,
    onAction: (RecoveryAction) -> Unit,
    onClose: () -> Unit,
    retryLabel: String = stringResource(R.string.retry),
) = BoxCard {
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodyMedium)
        // Wraps: a failure can offer four ways forward, more than a phone's width holds.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
            actions.forEachIndexed { index, action ->
                val label = when (action) {
                    RecoveryAction.RETRY -> retryLabel
                    RecoveryAction.EDIT_CONNECTION -> stringResource(R.string.edit_connection)
                    RecoveryAction.EDIT_CREDENTIALS -> stringResource(R.string.edit_credentials)
                    RecoveryAction.CONNECT_WITHOUT_VERIFYING -> stringResource(R.string.connect_anyway)
                    RecoveryAction.OPEN_SETTINGS -> stringResource(R.string.open_settings)
                    RecoveryAction.SHOW_SCREEN_SHARING_HELP, RecoveryAction.SHOW_LOCAL_NETWORK_HELP -> stringResource(R.string.help)
                }
                when {
                    index == 0 -> Button(onClick = { onAction(action) }) { Text(label) }
                    action.helpTopic != null -> TextButton(onClick = { onAction(action) }) { Text(label) }
                    else -> OutlinedButton(onClick = { onAction(action) }) { Text(label) }
                }
            }
        }
    }
}

@Composable
private fun ControlStrip(
    state: SessionUiState,
    keyboardShown: Boolean,
    onKeyboard: () -> Unit,
    viewModel: SessionViewModel,
    onDisconnect: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
        // A floating pill of controls. (Material's floating toolbar needs a newer Material 3 than the BOM has.)
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = 6.dp,
        ) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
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
                ZoomButton(state.viewport, onMode = viewModel::setZoomMode)
                PasteMenu(state.hasLoginPassword, onPaste = viewModel::paste, onPassword = viewModel::typeLoginPassword)
                ShortcutMenu(onShortcut = viewModel::shortcut)
                MoreMenu(
                    zoomMode = state.viewport?.mode,
                    onZoom = viewModel::setZoomMode,
                    displays = state.displays,
                    onDisplay = viewModel::selectDisplay,
                    fullScreen = state.fullScreen,
                    onFullScreen = viewModel::setFullScreen,
                    onDisconnect = onDisconnect,
                )
            }
        }
    }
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
                Text(
                    stringResource(category.title),
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
    zoomMode: ZoomMode?,
    onZoom: (ZoomMode) -> Unit,
    displays: DisplayLayout?,
    onDisplay: (Long?) -> Unit,
    fullScreen: Boolean,
    onFullScreen: (Boolean) -> Unit,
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

private fun zoomModeName(mode: ZoomMode) = when (mode) {
    ZoomMode.FIT, ZoomMode.FREE -> R.string.scale_to_fit
    ZoomMode.FILL -> R.string.fill_screen
    ZoomMode.ACTUAL_SIZE -> R.string.actual_size
}

/** Steps through fit, fill and actual size. The glyph shows the mode now in use. */
@Composable
private fun ZoomButton(viewport: Viewport?, onMode: (ZoomMode) -> Unit) {
    val mode = viewport?.mode ?: ZoomMode.FIT
    val current = if (mode == ZoomMode.FREE) stringResource(R.string.zoom) else stringResource(zoomModeName(mode))
    IconButton(
        onClick = { viewport?.let { onMode(it.nextMode()) } },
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
private fun failureTitle(failure: ConnectionFailure): String = stringResource(
    when (failure) {
        is ConnectionFailure.Unreachable -> R.string.failure_unreachable_title
        ConnectionFailure.TimedOut -> R.string.failure_timed_out_title
        is ConnectionFailure.AuthenticationFailed -> if (failure.cancelled) R.string.failure_sign_in_cancelled_title else R.string.failure_auth_title
        is ConnectionFailure.PermissionDenied -> R.string.failure_denied_title
        is ConnectionFailure.UnsupportedServer, is ConnectionFailure.OtherProtocol -> R.string.failure_unsupported_title
        is ConnectionFailure.Busy -> R.string.failure_busy_title
        is ConnectionFailure.ProtocolViolation -> R.string.ended_protocol_title
        ConnectionFailure.ServerNotAuthenticated -> R.string.failure_not_authenticated_title
        is ConnectionFailure.IdentityUnverifiable -> R.string.failure_identity_title
        is ConnectionFailure.NotEncrypted -> R.string.failure_not_encrypted_title
        ConnectionFailure.Cancelled -> R.string.cancel
    },
)

@Composable
private fun failureMessage(failure: ConnectionFailure, host: String): String = when (failure) {
    is ConnectionFailure.Unreachable -> withDetail(stringResource(R.string.failure_unreachable, host), failure.detail)
    ConnectionFailure.TimedOut -> stringResource(R.string.failure_timed_out)
    is ConnectionFailure.AuthenticationFailed -> when {
        failure.cancelled -> stringResource(R.string.failure_sign_in_cancelled)
        else -> failure.detail ?: stringResource(R.string.failure_auth)
    }
    is ConnectionFailure.PermissionDenied -> failure.detail ?: stringResource(R.string.failure_denied)
    is ConnectionFailure.UnsupportedServer -> withDetail(stringResource(R.string.failure_unsupported), failure.detail)
    is ConnectionFailure.OtherProtocol -> withDetail(stringResource(R.string.failure_other_protocol), failure.detail)
    is ConnectionFailure.Busy -> failure.detail
    is ConnectionFailure.ProtocolViolation -> withDetail(stringResource(R.string.ended_protocol), failure.detail)
    ConnectionFailure.ServerNotAuthenticated -> stringResource(R.string.failure_not_authenticated)
    is ConnectionFailure.IdentityUnverifiable -> if (failure.encryptedBefore) {
        stringResource(R.string.failure_identity_encrypted, failure.computerName)
    } else {
        stringResource(R.string.failure_identity, failure.computerName)
    }
    is ConnectionFailure.NotEncrypted -> withDetail(stringResource(R.string.failure_not_encrypted), failure.detail)
    ConnectionFailure.Cancelled -> ""
}

@Composable
private fun endTitle(reason: DisconnectReason): String = stringResource(
    when (reason) {
        is DisconnectReason.RemoteClosed, DisconnectReason.UserInitiated -> R.string.ended_remote_title
        is DisconnectReason.ConnectionLost -> R.string.ended_lost_title
        is DisconnectReason.ProtocolViolation -> R.string.ended_protocol_title
    },
)

@Composable
private fun endMessage(reason: DisconnectReason): String = when (reason) {
    is DisconnectReason.RemoteClosed -> reason.detail ?: stringResource(R.string.ended_remote)
    DisconnectReason.UserInitiated -> stringResource(R.string.ended_remote)
    is DisconnectReason.ConnectionLost -> withDetail(stringResource(R.string.ended_lost), reason.detail)
    is DisconnectReason.ProtocolViolation -> withDetail(stringResource(R.string.ended_protocol), reason.detail)
}

@Composable
private fun withDetail(message: String, detail: String?): String =
    if (detail.isNullOrBlank()) message else stringResource(R.string.failure_detail, message, detail)
