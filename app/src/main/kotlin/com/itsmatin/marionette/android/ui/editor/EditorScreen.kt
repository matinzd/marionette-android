package com.itsmatin.marionette.android.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.ConnectionMode
import com.itsmatin.marionette.android.data.SecretStore
import com.itsmatin.marionette.android.ui.DeviceUnlock
import com.itsmatin.marionette.android.ui.theme.MarionetteTheme

@Composable
fun EditorScreen(viewModel: EditorViewModel, onDone: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.isDone) { if (state.isDone) onDone() }
    val context = LocalContext.current
    val confirmTitle = stringResource(R.string.confirm_to_save)
    EditorScreen(
        state = state,
        canProtect = remember { DeviceUnlock.isAvailable(context) },
        onEdit = viewModel::edit,
        onAddressFocusLost = viewModel::commitAddress,
        onSave = {
            if (state.needsUnlockToSave) {
                DeviceUnlock.request(context, confirmTitle) { ok -> if (ok) viewModel.save() }
            } else {
                viewModel.save()
            }
        },
        onCancel = onDone,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorScreen(
    state: EditorUiState,
    canProtect: Boolean,
    onEdit: ((EditorFields) -> EditorFields) -> Unit,
    onAddressFocusLost: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    var confirmsDiscard by rememberSaveable { mutableStateOf(false) }
    val cancel = { if (state.hasChanges) confirmsDiscard = true else onCancel() }
    // Only with changes to lose: otherwise Back is the system's, with its predictive animation.
    BackHandler(enabled = state.hasChanges, onBack = cancel)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (state.isNew) R.string.editor_new_title else R.string.editor_edit_title)) },
                navigationIcon = {
                    IconButton(onClick = cancel) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel))
                    }
                },
                actions = {
                    TextButton(onClick = onSave, enabled = state.canSave) { Text(stringResource(R.string.save)) }
                },
            )
        },
    ) { padding ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding)) { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
            return@Scaffold
        }
        val fields = state.fields
        Column(
            modifier = Modifier
                .fillMaxSize()
                .consumeWindowInsets(padding)
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = fields.address,
                    onValueChange = { value -> onEdit { it.copy(address = value) } },
                    label = { Text(stringResource(R.string.field_address)) },
                    placeholder = { Text(stringResource(R.string.field_address_placeholder)) },
                    isError = state.showsAddressProblem,
                    supportingText = if (state.showsAddressProblem) {
                        { Text(stringResource(R.string.address_problem)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { if (!it.isFocused) onAddressFocusLost() },
                )
                OutlinedTextField(
                    value = fields.name,
                    onValueChange = { value -> onEdit { it.copy(name = value) } },
                    label = { Text(stringResource(R.string.field_name)) },
                    placeholder = { Text(state.namePlaceholder ?: stringResource(R.string.optional)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = fields.username,
                    onValueChange = { value -> onEdit { it.copy(username = value) } },
                    label = { Text(stringResource(R.string.field_username)) },
                    placeholder = { Text(stringResource(R.string.optional)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                PasswordSection(state, canProtect, onEdit)
                OutlinedTextField(
                    value = fields.port,
                    onValueChange = { value -> onEdit { it.copy(port = value.filter(Char::isDigit).take(5)) } },
                    label = { Text(stringResource(R.string.field_port)) },
                    placeholder = { Text(ComputerConfig.DEFAULT_PORT.toString()) },
                    isError = !state.isPortValid,
                    supportingText = if (!state.isPortValid) {
                        { Text(stringResource(R.string.port_problem)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    stringResource(R.string.field_mode),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                val modes = listOf(ConnectionMode.AUTOMATIC to R.string.mode_automatic, ConnectionMode.STANDARD to R.string.mode_standard)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { index, (mode, label) ->
                        SegmentedButton(
                            selected = fields.mode == mode,
                            onClick = { onEdit { it.copy(mode = mode) } },
                            shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                        ) { Text(stringResource(label)) }
                    }
                }

                SwitchRow(stringResource(R.string.field_view_only), fields.viewOnly) { value -> onEdit { it.copy(viewOnly = value) } }
                SwitchRow(stringResource(R.string.field_share_clipboard), fields.shareClipboard) { value ->
                    onEdit { it.copy(shareClipboard = value) }
                }
            }
        }
    }

    if (confirmsDiscard) {
        AlertDialog(
            onDismissRequest = { confirmsDiscard = false },
            title = { Text(stringResource(R.string.discard_title)) },
            confirmButton = {
                TextButton(onClick = { confirmsDiscard = false; onCancel() }) { Text(stringResource(R.string.discard)) }
            },
            dismissButton = { TextButton(onClick = { confirmsDiscard = false }) { Text(stringResource(R.string.keep_editing)) } },
        )
    }
}

@Composable
private fun PasswordSection(state: EditorUiState, canProtect: Boolean, onEdit: ((EditorFields) -> EditorFields) -> Unit) {
    val fields = state.fields
    val hasSaved = state.passwordStatus != SecretStore.Status.NONE && !fields.forgetPassword
    val supporting = when {
        state.passwordFailed -> R.string.unlock_failed
        hasSaved && fields.password.isEmpty() && state.addressChanged -> R.string.password_address_changed
        else -> null
    }
    OutlinedTextField(
        value = fields.password,
        onValueChange = { value -> onEdit { it.copy(password = value, forgetPassword = false) } },
        label = { Text(stringResource(R.string.field_password)) },
        placeholder = { Text(stringResource(if (hasSaved) R.string.password_saved else R.string.optional)) },
        isError = state.passwordFailed,
        supportingText = supporting?.let { { Text(stringResource(it)) } },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Next),
        trailingIcon = if (hasSaved && fields.password.isEmpty()) {
            {
                TextButton(onClick = { onEdit { it.copy(forgetPassword = true) } }) { Text(stringResource(R.string.forget_password)) }
            }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    )
    val canToggle = canProtect && fields.password.isNotEmpty()
    // One target for TalkBack and touch: the row, read as its label, its explanation and the switch.
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(fields.protectPassword, enabled = canToggle, role = Role.Switch) { value -> onEdit { it.copy(protectPassword = value) } }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.field_require_unlock), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (canProtect) R.string.require_unlock_body else R.string.require_unlock_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Applies to a newly typed password: a saved one cannot be re-sealed without unlocking it.
        Switch(checked = fields.protectPassword, onCheckedChange = null, enabled = canToggle)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Preview(showBackground = true)
@Composable
private fun EditorPreview() {
    MarionetteTheme {
        EditorScreen(
            state = EditorUiState(isNew = true, fields = EditorFields(address = "alex@studio.local:5901")),
            canProtect = true,
            onEdit = {}, onAddressFocusLost = {}, onSave = {}, onCancel = {},
        )
    }
}
