package com.itsmatin.marionette.android.ui.library

import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.ui.HelpSheet
import com.itsmatin.marionette.android.ui.theme.MarionetteTheme
import com.itsmatin.marionette.android.vnc.HelpTopic

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onConnect: (String) -> Unit,
    onSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LibraryScreen(
        state = state,
        onAdd = onAdd,
        onEdit = onEdit,
        onConnect = onConnect,
        onDuplicate = viewModel::duplicate,
        onDelete = viewModel::delete,
        onSettings = onSettings,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryScreen(
    state: LibraryUiState,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onConnect: (String) -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSettings: () -> Unit = {},
) {
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var helpTopic by rememberSaveable { mutableStateOf<HelpTopic?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.library_title)) },
                actions = {
                    IconButton(onClick = onAdd) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.add_computer))
                    }
                    IconButton(onClick = { helpTopic = HelpTopic.ENABLE_SCREEN_SHARING }) {
                        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = stringResource(R.string.help_screen_sharing_title))
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.isLoading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.computers.isEmpty() -> EmptyLibrary(
                    onAdd = onAdd,
                    onHelp = { helpTopic = HelpTopic.ENABLE_SCREEN_SHARING },
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 280.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(state.computers, key = { it.id }) { computer ->
                        ComputerCard(
                            computer = computer,
                            onConnect = { onConnect(computer.id) },
                            onEdit = { onEdit(computer.id) },
                            onDuplicate = { onDuplicate(computer.id) },
                            onDelete = { pendingDelete = computer.id },
                        )
                    }
                }
            }
        }
    }

    helpTopic?.let { HelpSheet(it, onDismiss = { helpTopic = null }) }

    pendingDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.delete_title)) },
            confirmButton = {
                TextButton(onClick = { onDelete(id); pendingDelete = null }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun EmptyLibrary(onAdd: () -> Unit, onHelp: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.library_empty_title), style = MaterialTheme.typography.headlineSmall)
        Text(
            stringResource(R.string.library_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onAdd) { Text(stringResource(R.string.add_computer)) }
        TextButton(onClick = onHelp) { Text(stringResource(R.string.help_screen_sharing_title)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ComputerCard(
    computer: Computer,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onConnect, onLongClick = { menuOpen = true }),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    computer.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    lastConnectedText(computer.lastConnected),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more_actions))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.connect)) }, onClick = { menuOpen = false; onConnect() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.edit)) }, onClick = { menuOpen = false; onEdit() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.duplicate)) }, onClick = { menuOpen = false; onDuplicate() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun lastConnectedText(lastConnected: Long?): String =
    if (lastConnected == null) {
        stringResource(R.string.never_connected)
    } else {
        stringResource(
            R.string.connected_ago,
            DateUtils.getRelativeTimeSpanString(lastConnected, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
        )
    }

@Preview(showBackground = true)
@Composable
private fun LibraryPreview() {
    MarionetteTheme {
        LibraryScreen(
            state = LibraryUiState(
                isLoading = false,
                computers = listOf(
                    Computer("1", "Studio", 0, config = ComputerConfig(host = "studio.local")),
                    Computer("2", "", 1, lastConnected = System.currentTimeMillis() - 300_000, config = ComputerConfig(host = "192.168.1.20")),
                ),
            ),
            onAdd = {}, onEdit = {}, onConnect = {}, onDuplicate = {}, onDelete = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun EmptyLibraryPreview() {
    MarionetteTheme {
        LibraryScreen(LibraryUiState(isLoading = false), onAdd = {}, onEdit = {}, onConnect = {}, onDuplicate = {}, onDelete = {})
    }
}
