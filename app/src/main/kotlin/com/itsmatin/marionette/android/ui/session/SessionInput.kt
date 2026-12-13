package com.itsmatin.marionette.android.ui.session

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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.withFrameNanos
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
import com.itsmatin.marionette.android.session.SessionChoice
import com.itsmatin.marionette.android.session.SessionChoiceRequest
import com.itsmatin.marionette.android.session.UnencryptedReason

/**
 * Feeds the screen's touches to a [TouchGestures] per gesture, and runs the fling it may end with.
 */
fun Modifier.remoteGestures(viewModel: SessionViewModel, onLongPress: () -> Unit): Modifier = pointerInput(viewModel) {
    val longPress = viewConfiguration.longPressTimeoutMillis
    var flinging: Job? = null
    coroutineScope {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false)
            // A finger on the screen stops a moving picture, as in any scrolling view.
            flinging?.cancel()
            val gesture = TouchGestures(
                viewModel,
                viewConfiguration.touchSlop,
                viewConfiguration.minimumFlingVelocity,
                viewConfiguration.maximumFlingVelocity,
                // Android's double-tap slop.
                100.dp.toPx(),
                onLongPress,
                // The iOS app's 44 points and 900 points a second.
                autoPanEdge = 44.dp.toPx(),
                autoPanSpeed = 900.dp.toPx(),
            )
            // Moves the picture while a held drag rests near an edge, where no events come.
            var autoPanning: Job? = null
            gesture.down(Touch(first.id.value, first.position, true), first.uptimeMillis)
            var ended = false
            try {
                while (true) {
                    val event: PointerEvent? = if (gesture.waitsForLongPress) {
                        val remaining = longPress - (currentEvent.changes.first().uptimeMillis - first.uptimeMillis)
                        withTimeoutOrNull(remaining.coerceAtLeast(1)) { awaitPointerEvent() }
                    } else {
                        awaitPointerEvent()
                    }
                    if (event == null) {
                        gesture.longPress()
                        continue
                    }
                    // A cancelled stream (the system took the touch, for an edge swipe say) arrives as
                    // every finger lifted and already consumed. It is not a tap or the end of a drag.
                    if (event.changes.none { it.pressed } && event.changes.any { it.isConsumed }) break
                    event.changes.forEach { it.consume() }
                    val touches = event.changes.map { Touch(it.id.value, it.position, it.pressed) }
                    if (gesture.event(touches, event.changes.first().uptimeMillis)) {
                        ended = true
                        gesture.fling?.let { speed -> flinging = launch { fling(viewModel, speed) } }
                        break
                    }
                    if (gesture.autoPans && autoPanning?.isActive != true) {
                        autoPanning = launch {
                            var previous = withFrameNanos { it }
                            while (true) {
                                val now = withFrameNanos { it }
                                if (!gesture.tick((now - previous) / 1_000_000_000f)) break
                                previous = now
                            }
                        }
                    }
                }
            } finally {
                autoPanning?.cancel()
                // Also when the screen goes mid-gesture (a rotation): no button stays down on the server.
                if (!ended) gesture.cancel()
            }
        }
    }
}

/** The bar above the system keyboard: latching ⌃ ⌥ ⇧ ⌘ fn, then Esc, Tab and the arrows. */
@Composable
fun KeyBar(modifiers: ModifierLatch, onModifier: (KeyModifier) -> Unit, onKey: (KeyCode) -> Unit, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier) {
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
