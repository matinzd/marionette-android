package com.itsmatin.marionette.android.ui.session

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.data.ControlsEdge
import com.itsmatin.marionette.android.input.HardwareKeys
import com.itsmatin.marionette.android.ui.DeviceUnlock
import com.itsmatin.marionette.android.ui.HelpSheet
import com.itsmatin.marionette.android.ui.LocalNetwork
import com.itsmatin.marionette.android.ui.rememberLocalNetworkPermission
import com.itsmatin.marionette.android.vnc.ConnectionFailure
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.HelpTopic
import com.itsmatin.marionette.android.vnc.RecoveryAction
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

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
    // The link is measured only while the session shows: a silence in the background is not the link's.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.startLinkSampling()
            try {
                while (true) {
                    delay(LINK_SAMPLE_MS)
                    viewModel.sampleLink()
                }
            } finally {
                viewModel.stopLinkSampling()
            }
        }
    }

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
    // Put away another way (Back, or the keyboard's own button), the keyboard is no longer wanted:
    // the screen takes a hardware keyboard's keys again, and a rotation does not bring it back.
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            imeWasVisible = true
        } else if (imeWasVisible) {
            imeWasVisible = false
            keyboardWanted = false
        }
    }
    val keyboardUp = keyboardWanted && imeVisible
    val toggleKeyboard: () -> Unit = {
        if (keyboardUp) {
            keyboardWanted = false
        } else {
            keyboardWanted = true
            keyboardRequests++
        }
    }
    val showsRemote = connected || state.status is SessionStatus.Reconnecting
    var screenSize by remember { mutableStateOf(IntSize.Zero) }
    val controlsEdge = state.controlsEdge.resolve(
        screenSize.width.toFloat(),
        screenSize.height.toFloat(),
        state.remoteWidth,
        state.remoteHeight,
    )
    var screenBounds by remember { mutableStateOf(Rect.Zero) }
    var keyboardPanelTop by remember { mutableStateOf(Float.NaN) }
    // How much of the picture's box the keyboard, the key bar and the strip over them cover.
    val covered = if (keyboardUp && !keyboardPanelTop.isNaN()) (screenBounds.bottom - keyboardPanelTop).coerceAtLeast(0f) else 0f
    LaunchedEffect(screenBounds, covered) {
        if (!screenBounds.isEmpty) viewModel.layout(screenBounds.width, screenBounds.height, covered)
    }
    // The docked strip has its own room, so it covers none of the remote screen. The room stays
    // while the strip moves over the keyboard, so the keyboard does not change the picture's scale.
    // Tablets and open foldables get labelled buttons; a fold that splits the window keeps the strip off it.
    val adaptive = currentWindowAdaptiveInfoV2()
    val labelled = stripLabels(adaptive.windowSizeClass)
    val hinges = adaptive.windowPosture.hingeList.filter { it.isSeparating || it.isOccluding }.map { it.bounds }
    val reserve = if (showsRemote && !state.controlsCollapsed) stripReserve(labelled, controlsEdge.isVertical) else 0.dp
    // At the top edge the strip goes below the status banner, so it does not cover "Not Secure"
    // or a notice's Dismiss button.
    var bannerHeight by remember { mutableStateOf(0.dp) }
    val belowBanner = if (controlsEdge == ControlsEdge.TOP) bannerHeight else 0.dp
    val density = LocalDensity.current

    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { screenSize = it }) {
        // Read only while drawing, so a pinch or a pointer move redraws without recomposing the screen.
        val display = viewModel.display.collectAsStateWithLifecycle()
        val cursorImage = remember(cursor) {
            cursor?.takeIf { it.width > 0 && it.height > 0 }?.let { shape ->
                android.graphics.Bitmap.createBitmap(shape.argb, shape.width, shape.height, android.graphics.Bitmap.Config.ARGB_8888)
                    .asImageBitmap()
            }
        }
        val haptics = LocalHapticFeedback.current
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
                // Clear of the system bars and the cutout, so the edges are not under the status bar
                // or the gesture bar. Not of the keyboard: it covers the picture without shrinking
                // it, and the picture moves up so what is typed stays in view.
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
                .absolutePadding(
                    left = if (controlsEdge == ControlsEdge.LEFT) reserve else 0.dp,
                    top = if (controlsEdge == ControlsEdge.TOP) reserve + belowBanner else 0.dp,
                    right = if (controlsEdge == ControlsEdge.RIGHT) reserve else 0.dp,
                    bottom = if (controlsEdge == ControlsEdge.BOTTOM) reserve else 0.dp,
                )
                // TalkBack cannot read a picture of a desktop; it can at least say what it is.
                .semantics { contentDescription = screenLabel }
                .onGloballyPositioned { screenBounds = it.boundsInWindow() }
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
                .remoteGestures(viewModel, onLongPress = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }),
        ) {
            if (state.remoteWidth > 0) {
                // Clipped: a zoomed picture stays in its box, off the bars and the controls.
                Canvas(Modifier.fillMaxSize().clipToBounds()) {
                    val current = frame.value ?: return@Canvas
                    val viewport = display.value.viewport ?: return@Canvas
                    drawImage(
                        current.bitmap.asImageBitmap(),
                        dstOffset = IntOffset(viewport.offset.x.roundToInt(), viewport.offset.y.roundToInt()),
                        dstSize = IntSize(viewport.contentWidth.roundToInt(), viewport.contentHeight.roundToInt()),
                        filterQuality = if (viewport.scale < 1f) FilterQuality.Low else FilterQuality.None,
                    )
                    // The Mac sends its pointer as a shape for the viewer to draw where the pointer is.
                    val shape = cursor
                    val pointer = display.value.pointer
                    if (state.stockPointer && pointer != null) {
                        val at = viewport.toView(pointer)
                        drawStockPointer(androidx.compose.ui.geometry.Offset(at.x, at.y))
                    } else if (shape != null && cursorImage != null && pointer != null) {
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
                    display.value.loupe?.let { finger ->
                        drawLoupe(current.bitmap.asImageBitmap(), viewport, androidx.compose.ui.geometry.Offset(finger.x, finger.y))
                    }
                }
            }
        }

        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.onSizeChanged { bannerHeight = with(density) { it.height.toDp() } }) {
                StatusBanner(state, onDismiss = viewModel::dismissUnencryptedNotice, onDismissPasswordNotice = viewModel::dismissPasswordNotSaved)
            }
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
            if (showsRemote && keyboardUp) {
                val panel = Modifier.onGloballyPositioned { keyboardPanelTop = it.boundsInWindow().top }
                if (screenSize.width > screenSize.height) {
                    // In landscape the keyboard takes about half the height: the key bar and the
                    // strip share one row, so some of the picture stays in view above them.
                    Row(panel, verticalAlignment = Alignment.CenterVertically) {
                        KeyBar(state.modifiers, viewModel::tapModifier, viewModel::pressKey, Modifier.weight(1f))
                        // No labels here: labelled buttons would leave the key bar a few keys.
                        CompositionLocalProvider(LocalStripLabels provides false) {
                            KeyboardControls(state, viewModel, keyboardShown = true, onKeyboard = toggleKeyboard, onDisconnect = close)
                        }
                    }
                } else {
                    Column(panel) {
                        KeyBar(state.modifiers, viewModel::tapModifier, viewModel::pressKey, Modifier.fillMaxWidth())
                        CompositionLocalProvider(LocalStripLabels provides labelled) {
                            KeyboardControls(state, viewModel, keyboardShown = true, onKeyboard = toggleKeyboard, onDisconnect = close, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
        if (showsRemote) {
            // Below the banner, and below the strip when it is at the top.
            val chipTop = 16.dp + bannerHeight + if (controlsEdge == ControlsEdge.TOP) reserve else 0.dp
            ZoomChip(viewModel.display, Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = chipTop))
        }
        if (showsRemote && !keyboardUp) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(top = belowBanner)) {
                CompositionLocalProvider(LocalStripLabels provides labelled) {
                    DockedControls(state, controlsEdge, hinges, viewModel, onKeyboard = toggleKeyboard, onDisconnect = close)
                }
            }
        }

        if (connected && state.gestureHintsDue && !keyboardUp) GestureHints(onDismiss = viewModel::dismissGestureHints)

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
    val status = state.status
    if (status is SessionStatus.Reconnecting) {
        Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.inverseSurface) {
                Text(
                    stringResource(R.string.reconnecting, status.attempt, status.of),
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
    // Plain VNC is never encrypted; Apple's protocol is (docs/SPEC.md). Shown in full for a few
    // seconds, then it fades out and the strip's open lock keeps the warning off the picture.
    AnimatedVisibility(state.isNotSecure && state.notSecureBanner, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
            NotSecureChip()
        }
    }
}

@Composable
private fun NotSecureChip() {
    val label = stringResource(R.string.not_secure)
    // Read out once: a live region speaks when its text changes, not reliably when it appears.
    var announced by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(ANNOUNCE_DELAY_MS)
        announced = true
    }
    Surface(
        Modifier.clearAndSetSemantics {
            contentDescription = if (announced) label else ""
            liveRegion = LiveRegionMode.Polite
        },
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.LockOpen, contentDescription = null, Modifier.size(18.dp))
            Text(label, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}

private const val ANNOUNCE_DELAY_MS = 300L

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

/** Shown on the first session until put away: the gestures that are not obvious. */
@Composable
private fun GestureHints(onDismiss: () -> Unit) = BoxCard(Modifier.safeDrawingPadding()) {
    // Back puts the card away rather than closing the session under it.
    BackHandler(onBack = onDismiss)
    // Takes the touches on it, so reading it does not click the computer under it. Scrolls on a
    // short landscape screen or with a large font, so "Got It" can always be reached.
    Column(
        Modifier
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown().consume() } }
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.hints_title), style = MaterialTheme.typography.titleLarge)
        for ((title, body) in listOf(
            R.string.hint_pinch to R.string.hint_pinch_body,
            R.string.hint_scroll to R.string.hint_scroll_body,
            R.string.hint_right_click to R.string.hint_right_click_body,
            R.string.hint_controls to R.string.hint_controls_body,
        )) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Button(onClick = onDismiss, Modifier.align(Alignment.End)) { Text(stringResource(R.string.got_it)) }
    }
}

@Composable
private fun BoxCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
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

private const val LINK_SAMPLE_MS = 1_000L
