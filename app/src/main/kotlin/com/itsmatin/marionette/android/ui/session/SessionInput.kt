package com.itsmatin.marionette.android.ui.session

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.input.KeyCode
import com.itsmatin.marionette.android.input.Modifier as KeyModifier
import com.itsmatin.marionette.android.input.ModifierLatch
import com.itsmatin.marionette.android.input.PointerMapper
import com.itsmatin.marionette.android.input.TwoFingerIntent
import com.itsmatin.marionette.android.input.ViewPoint
import com.itsmatin.marionette.android.session.SessionChoice
import com.itsmatin.marionette.android.session.SessionChoiceRequest
import com.itsmatin.marionette.android.session.UnencryptedReason
import kotlin.math.hypot

private enum class GesturePhase { PENDING, MOVING, LONG_PRESSED, TWO_PENDING, SCROLLING, ZOOMING }

/**
 * Recognises the gestures [com.itsmatin.marionette.android.input.PointerMapper] understands: tap,
 * long press (then lift or drag), one-finger move, two-finger tap, two-finger scroll and pinch.
 */
fun Modifier.remoteGestures(viewModel: SessionViewModel, onLongPress: () -> Unit): Modifier = pointerInput(viewModel) {
    val slop = viewConfiguration.touchSlop
    val longPress = viewConfiguration.longPressTimeoutMillis
    val minFling = viewConfiguration.minimumFlingVelocity
    var fling: Job? = null
    coroutineScope {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false)
            // A finger on the screen stops a moving picture, as in any scrolling view.
            fling?.cancel()
            val velocity = VelocityTracker()
            velocity.addPosition(first.uptimeMillis, first.position)
            var phase = GesturePhase.PENDING
            var last = first.position
            var twoStart = Offset.Zero
            var twoLast = Offset.Zero
            var spanStart = 0f
            var spanLast = 0f
            var twoStartTime = 0L
            var dragging = false
            while (true) {
                val event: PointerEvent? = if (phase == GesturePhase.PENDING) {
                    val remaining = longPress - (currentEvent.changes.first().uptimeMillis - first.uptimeMillis)
                    withTimeoutOrNull(remaining.coerceAtLeast(1)) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent()
                }
                if (event == null) {
                    phase = GesturePhase.LONG_PRESSED
                    // Felt, since lifting now right-clicks and moving drags.
                    onLongPress()
                    viewModel.gesture { longPress(last.view()) }
                    continue
                }
                val pressed = event.changes.filter { it.pressed }
                event.changes.forEach { it.consume() }
                if (pressed.isEmpty()) {
                    when (phase) {
                        GesturePhase.PENDING -> viewModel.gesture { tap(last.view()) }
                        GesturePhase.MOVING, GesturePhase.LONG_PRESSED -> {
                            viewModel.gesture { release() }
                            // A pan of a zoomed picture carries on and slows down, stopping at its edges.
                            val speed = velocity.calculateVelocity()
                            if (phase == GesturePhase.MOVING && hypot(speed.x, speed.y) > minFling && viewModel.canPan()) {
                                fling = launch {
                                    var previous = Offset.Zero
                                    AnimationState(Offset.VectorConverter, Offset.Zero, Offset(speed.x, speed.y))
                                        .animateDecay(exponentialDecay()) {
                                            val step = value - previous
                                            previous = value
                                            if (!viewModel.pan(step.view())) cancelAnimation()
                                        }
                                }
                            }
                        }
                        GesturePhase.TWO_PENDING ->
                            if (event.changes.first().uptimeMillis - twoStartTime < TWO_FINGER_TAP_MS) {
                                viewModel.twoFingerTap(twoLast.view())
                            }
                        GesturePhase.SCROLLING -> viewModel.gesture { scrollEnded(); PointerMapper.Output(emptyList()) }
                        GesturePhase.ZOOMING -> viewModel.zoomEnded()
                    }
                    break
                }
                if (pressed.size >= 2 && (phase == GesturePhase.PENDING || phase == GesturePhase.MOVING)) {
                    if (phase == GesturePhase.MOVING) viewModel.gesture { release() }
                    phase = GesturePhase.TWO_PENDING
                    twoStart = centroid(pressed.map { it.position })
                    twoLast = twoStart
                    spanStart = span(pressed.map { it.position }, twoStart)
                    spanLast = spanStart
                    twoStartTime = event.changes.first().uptimeMillis
                    continue
                }
                when (phase) {
                    GesturePhase.PENDING, GesturePhase.MOVING, GesturePhase.LONG_PRESSED -> {
                        val finger = event.changes.firstOrNull { it.id == first.id && it.pressed } ?: continue
                        val position = finger.position
                        // A resting finger always jitters: a long press becomes a drag only past the slop.
                        val beyondSlop = (position - first.position).getDistance() > slop
                        if (phase == GesturePhase.PENDING) {
                            if (!beyondSlop) continue
                            phase = GesturePhase.MOVING
                        } else if (phase == GesturePhase.LONG_PRESSED && !dragging) {
                            if (!beyondSlop) continue
                            dragging = true
                        }
                        velocity.addPosition(finger.uptimeMillis, position)
                        val delta = position - last
                        last = position
                        viewModel.gesture { drag(position.view(), delta.view()) }
                    }
                    GesturePhase.TWO_PENDING, GesturePhase.SCROLLING, GesturePhase.ZOOMING -> {
                        if (pressed.size < 2) continue
                        val points = pressed.map { it.position }
                        val center = centroid(points)
                        val spread = span(points, center)
                        val before = phase
                        val intent = when (phase) {
                            GesturePhase.SCROLLING -> TwoFingerIntent.SCROLL
                            GesturePhase.ZOOMING -> TwoFingerIntent.ZOOM
                            else -> TwoFingerIntent.UNDECIDED
                        }.next(spanStart, spread, (center - twoStart).getDistance(), slop)
                        phase = when (intent) {
                            TwoFingerIntent.UNDECIDED -> GesturePhase.TWO_PENDING
                            TwoFingerIntent.SCROLL -> GesturePhase.SCROLLING
                            TwoFingerIntent.ZOOM -> GesturePhase.ZOOMING
                        }
                        if (before == GesturePhase.SCROLLING && phase == GesturePhase.ZOOMING) {
                            viewModel.gesture { scrollEnded(); PointerMapper.Output(emptyList()) }
                        }
                        when (phase) {
                            GesturePhase.SCROLLING -> {
                                val delta = center - twoLast
                                viewModel.gesture { scroll(center.view(), delta.view()) }
                            }
                            GesturePhase.ZOOMING -> {
                                // From where the fingers landed on the first step, so the picture stays under them.
                                val from = if (before == GesturePhase.TWO_PENDING) twoStart else twoLast
                                val fromSpread = if (before == GesturePhase.TWO_PENDING) spanStart else spanLast
                                if (fromSpread > 0f) viewModel.zoom(spread / fromSpread, from.view(), (center - from).view())
                            }
                            else -> Unit
                        }
                        twoLast = center
                        spanLast = spread
                    }
                }
            }
        }
    }
}

private const val TWO_FINGER_TAP_MS = 300L

private fun Offset.view() = ViewPoint(x, y)

private fun centroid(points: List<Offset>): Offset =
    Offset(points.sumOf { it.x.toDouble() }.toFloat() / points.size, points.sumOf { it.y.toDouble() }.toFloat() / points.size)

private fun span(points: List<Offset>, center: Offset): Float =
    points.map { hypot(it.x - center.x, it.y - center.y) }.average().toFloat()

/** The bar above the system keyboard: latching ⌃ ⌥ ⇧ ⌘ fn, then Esc, Tab and the arrows. */
@Composable
fun KeyBar(modifiers: ModifierLatch, onModifier: (KeyModifier) -> Unit, onKey: (KeyCode) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (modifier in KeyModifier.entries) {
                val state = modifiers.state(modifier)
                val name = stringResource(modifierName(modifier))
                val description = when (state) {
                    ModifierLatch.State.OFF -> name
                    ModifierLatch.State.ONE_SHOT -> stringResource(R.string.modifier_state_one_shot, name)
                    ModifierLatch.State.LOCKED -> stringResource(R.string.modifier_state_locked, name)
                }
                KeyCap(modifier.symbol, description, state, onClick = { onModifier(modifier) })
            }
            KeyCap("esc", stringResource(R.string.key_escape), onClick = { onKey(KeyCode.ESCAPE) })
            KeyCap("⇥", stringResource(R.string.key_tab), onClick = { onKey(KeyCode.TAB) })
            KeyCap("←", stringResource(R.string.key_left), onClick = { onKey(KeyCode.LEFT) })
            KeyCap("↑", stringResource(R.string.key_up), onClick = { onKey(KeyCode.UP) })
            KeyCap("↓", stringResource(R.string.key_down), onClick = { onKey(KeyCode.DOWN) })
            KeyCap("→", stringResource(R.string.key_right), onClick = { onKey(KeyCode.RIGHT) })
        }
    }
}

private fun modifierName(modifier: KeyModifier) = when (modifier) {
    KeyModifier.CONTROL -> R.string.modifier_control
    KeyModifier.OPTION -> R.string.modifier_option
    KeyModifier.SHIFT -> R.string.modifier_shift
    KeyModifier.COMMAND -> R.string.modifier_command
    KeyModifier.FUNCTION -> R.string.modifier_function
}

@Composable
private fun KeyCap(label: String, description: String, state: ModifierLatch.State? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = when (state) {
            ModifierLatch.State.ONE_SHOT -> colors.secondaryContainer
            ModifierLatch.State.LOCKED -> colors.primary
            else -> colors.surface
        },
        contentColor = if (state == ModifierLatch.State.LOCKED) colors.onPrimary else colors.onSurface,
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics {
            contentDescription = description
            if (state != null) stateDescription = description
        },
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** What the invisible field holds between keystrokes, so a backspace always has something to delete. */
private const val SENTINEL = "  "

/**
 * An invisible text field that brings up the system keyboard and turns what it types into
 * key events. After every change it goes back to [SENTINEL]; text added after it is typed, and
 * each character deleted from it is a backspace. Text being composed waits until committed.
 */
@Composable
fun KeyboardInput(
    visible: Boolean,
    requests: Int,
    onHidden: () -> Unit,
    onText: (String) -> Unit,
    onDelete: () -> Unit,
    onKey: (KeyCode) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var value by remember { mutableStateOf(TextFieldValue(SENTINEL, TextRange(SENTINEL.length))) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(visible, requests) {
        if (visible) {
            focus.requestFocus()
            keyboard?.show()
        } else if (focused) {
            keyboard?.hide()
        }
    }
    BasicTextField(
        value = value,
        onValueChange = { new ->
            if (new.composition != null) {
                value = new
                return@BasicTextField
            }
            val text = new.text
            when {
                text.startsWith(SENTINEL) -> onText(text.substring(SENTINEL.length))
                SENTINEL.startsWith(text) -> repeat(SENTINEL.length - text.length) { onDelete() }
                else -> onText(text.trimStart())
            }
            value = TextFieldValue(SENTINEL, TextRange(SENTINEL.length))
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false,
            imeAction = ImeAction.None,
        ),
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier
            .size(1.dp)
            .alpha(0f)
            .focusRequester(focus)
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused && visible) onHidden()
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val key = when (event.key) {
                    Key.Enter, Key.NumPadEnter -> KeyCode.RETURN
                    Key.Escape -> KeyCode.ESCAPE
                    Key.Tab -> KeyCode.TAB
                    Key.DirectionLeft -> KeyCode.LEFT
                    Key.DirectionRight -> KeyCode.RIGHT
                    Key.DirectionUp -> KeyCode.UP
                    Key.DirectionDown -> KeyCode.DOWN
                    Key.Backspace -> KeyCode.BACKSPACE
                    Key.Delete -> KeyCode.DELETE
                    else -> null
                } ?: return@onPreviewKeyEvent false
                onKey(key)
                true
            },
    )
}

/**
 * Asks for a password, and for a Mac's account login the user name too. "Remember Password" is
 * not offered on a Mac's plain VNC rung: what is typed there is never saved.
 */
@Composable
fun SignInDialog(
    computerName: String,
    prompt: CredentialPrompt,
    onSubmit: (String, String, Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val request = prompt.request
    var username by rememberSaveable(request) { mutableStateOf(prompt.username) }
    // Not saveable: saved state goes to the system process and may be written to disk.
    var password by remember(request) { mutableStateOf("") }
    var remember by rememberSaveable { mutableStateOf(true) }
    val ready = password.isNotEmpty() && (!request.needsUsername || username.isNotBlank())
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.sign_in_title, computerName)) },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        when {
                            request.rejected -> R.string.password_not_accepted
                            request.needsUsername -> R.string.sign_in_account_body
                            request.fromFallbackRung -> R.string.sign_in_fallback_body
                            else -> R.string.sign_in_body
                        },
                    ),
                )
                if (request.needsUsername) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.field_username)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.field_password)) },
                    singleLine = true,
                    isError = request.rejected,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!request.fromFallbackRung) {
                    // One target: TalkBack reads the label with the state, and the label toggles too.
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(remember, role = Role.Checkbox, onValueChange = { remember = it })
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = remember, onCheckedChange = null)
                        Text(stringResource(R.string.remember_password))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(username, password, remember && !request.fromFallbackRung) }, enabled = ready) {
                Text(stringResource(R.string.sign_in))
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Someone is using the Mac: ask them to share their screen, or log in to a session of one's own. */
@Composable
fun SessionChoiceDialog(request: SessionChoiceRequest, onChoose: (SessionChoice) -> Unit, onCancel: () -> Unit) {
    val user = request.consoleUser.ifBlank { stringResource(R.string.session_someone) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.session_choice_title)) },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (request.declined) Text(stringResource(R.string.session_declined, user))
                Text(stringResource(R.string.session_in_use, user))
                if (SessionChoice.ASK_TO_SHARE in request.choices) {
                    TextButton(onClick = { onChoose(SessionChoice.ASK_TO_SHARE) }) { Text(stringResource(R.string.session_ask)) }
                    Text(stringResource(R.string.session_ask_body, user), style = MaterialTheme.typography.bodySmall)
                }
                if (SessionChoice.LOG_IN_AS_SELF in request.choices) {
                    TextButton(onClick = { onChoose(SessionChoice.LOG_IN_AS_SELF) }) { Text(stringResource(R.string.session_own)) }
                    Text(stringResource(R.string.session_own_body, user), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * A first session with a computer would not be encrypted. What sent it there travels in clear,
 * so the person decides; nothing, the saved password included, goes out before they agree.
 */
@Composable
fun UnencryptedWarningDialog(computerName: String, reason: UnencryptedReason, onAnswer: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        icon = { Icon(Icons.Filled.LockOpen, contentDescription = null) },
        title = { Text(stringResource(R.string.unencrypted_warning_title)) },
        text = {
            Text(
                stringResource(
                    when (reason) {
                        UnencryptedReason.NOT_A_MAC -> R.string.unencrypted_warning_not_a_mac
                        UnencryptedReason.NO_ENCRYPTED_LOGIN -> R.string.unencrypted_warning_no_login
                        UnencryptedReason.WILL_NOT_ENCRYPT -> R.string.unencrypted_warning_will_not_encrypt
                    },
                    computerName,
                ),
            )
        },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text(stringResource(R.string.connect_without_encryption)) } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.cancel)) } },
    )
}
