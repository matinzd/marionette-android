package com.itsmatin.marionette.android.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itsmatin.marionette.android.R
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.discovery.DiscoveredComputer
import com.itsmatin.marionette.android.ui.HelpSheet
import com.itsmatin.marionette.android.ui.LocalNetwork
import com.itsmatin.marionette.android.ui.rememberLocalNetworkPermission
import com.itsmatin.marionette.android.ui.theme.MarionetteTheme
import com.itsmatin.marionette.android.vnc.HelpTopic
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onConnect: (String) -> Unit,
    onSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Discovery needs local network access on Android 17. It is asked for here, where the person
    // looks for computers, as the iOS app does.
    val localNetwork = rememberLocalNetworkPermission()
    // Asked once when the library first opens, not each time it comes back into view: after a
    // "Don't allow", the card's Allow Access button asks again when the person wants it.
    var askedOnOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!askedOnOpen && !localNetwork.isGranted) localNetwork.request()
        askedOnOpen = true
    }
    LifecycleStartEffect(localNetwork.isGranted, localNetwork.wasAsked) {
        when {
            localNetwork.isGranted -> viewModel.startDiscovery()
            localNetwork.wasAsked -> viewModel.discoveryDenied()
        }
        onStopOrDispose { viewModel.stopDiscovery() }
    }
    LibraryScreen(
        state = state,
        onAdd = onAdd,
        onEdit = onEdit,
        onConnect = onConnect,
        onDuplicate = viewModel::duplicate,
        onDelete = viewModel::delete,
        onSettings = onSettings,
        onAddDiscovered = { viewModel.add(it) },
        onConnectDiscovered = { viewModel.add(it, then = onConnect) },
        onAllowLocalNetwork = localNetwork::request,
        onOpenSettings = { LocalNetwork.openAppSettings(context) },
        onTryDemo = { viewModel.addDemo(then = onConnect) },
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
    onAddDiscovered: (DiscoveredComputer) -> Unit = {},
    onConnectDiscovered: (DiscoveredComputer) -> Unit = {},
    onAllowLocalNetwork: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onTryDemo: () -> Unit = {},
) {
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var helpTopic by rememberSaveable { mutableStateOf<HelpTopic?>(null) }
    val showHelp = { helpTopic = HelpTopic.ENABLE_SCREEN_SHARING }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.library_title)) },
                actions = {
                    IconButton(onClick = onAdd) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.add_computer))
                    }
                    IconButton(onClick = showHelp) {
                        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = stringResource(R.string.help_screen_sharing_title))
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings))
                    }
                },
            )
        },
    ) { padding ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val direction = LocalLayoutDirection.current
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            modifier = Modifier.fillMaxSize().consumeWindowInsets(padding),
            // The grid scrolls behind the navigation bar; its last row rests clear of it.
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(direction) + 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                end = padding.calculateEndPadding(direction) + 16.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.computers.isEmpty() && state.discovered.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { EmptyLibrary(onAdd = onAdd, onHelp = showHelp, onTryDemo = onTryDemo) }
            }
            items(state.computers, key = { it.id }) { computer ->
                ComputerCard(
                    computer = computer,
                    isOnline = computer.id in state.onlineIds,
                    thumbnail = state.thumbnails[computer.id],
                    thumbnailVersion = state.thumbnailVersion,
                    onConnect = { onConnect(computer.id) },
                    onEdit = { onEdit(computer.id) },
                    onDuplicate = { onDuplicate(computer.id) },
                    onDelete = { pendingDelete = computer.id },
                )
            }
            if (state.discovery == DiscoveryStatus.DENIED) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "local-network-off") {
                    LocalNetworkOff(onAllow = onAllowLocalNetwork, onOpenSettings = onOpenSettings)
                }
            }
            if (state.discovered.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "on-this-network") {
                    Text(
                        stringResource(R.string.on_this_network),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 12.dp).semantics { heading() },
                    )
                }
                items(state.discovered, key = { "found-" + it.id }) { found ->
                    DiscoveredCard(found, onConnect = { onConnectDiscovered(found) }, onAdd = { onAddDiscovered(found) })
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
private fun EmptyLibrary(onAdd: () -> Unit, onHelp: () -> Unit, onTryDemo: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Computer, contentDescription = null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.library_empty_title), style = MaterialTheme.typography.headlineSmall)
        Text(
            stringResource(R.string.library_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onAdd) { Text(stringResource(R.string.add_computer)) }
        TextButton(onClick = onHelp) { Text(stringResource(R.string.help_screen_sharing_title)) }
        TextButton(onClick = onTryDemo) { Text(stringResource(R.string.try_demo)) }
    }
}

/** Across the whole width, not in a card's cell: it is about the list, not one computer. */
@Composable
private fun LocalNetworkOff(onAllow: () -> Unit, onOpenSettings: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.WifiOff, contentDescription = null)
                Text(
                    stringResource(R.string.local_network_off_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Text(
                stringResource(R.string.local_network_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onAllow) { Text(stringResource(R.string.local_network_allow)) }
                OutlinedButton(onClick = onOpenSettings) { Text(stringResource(R.string.open_settings)) }
            }
        }
    }
}

/**
 * The last frame of a computer's screen, or a placeholder in the same shape. Decorative for
 * TalkBack. [online]: a green dot at its upper trailing corner, as in the iOS app; the card's
 * "On this network" text says the same to TalkBack.
 */
@Composable
private fun Thumbnail(file: File? = null, version: Long = 0, online: Boolean = false) {
    val image by produceState<ImageBitmap?>(null, file, version) {
        value = file?.let { withContext(Dispatchers.IO) { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        val current = image
        if (current != null) {
            Image(current, contentDescription = null, contentScale = ContentScale.Crop)
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Computer, contentDescription = null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (online) {
            Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.TopEnd) {
                // A ring of the card's colour keeps the dot apart from any picture under it.
                Box(
                    Modifier
                        .testTag(ONLINE_DOT_TAG)
                        .size(16.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow, CircleShape)
                        .padding(2.dp)
                        .background(if (isSystemInDarkTheme()) ONLINE_DARK else ONLINE_LIGHT, CircleShape),
                )
            }
        }
    }
}

const val ONLINE_DOT_TAG = "online-dot"

/** The iOS app's system green; the light one is darker, for contrast on a light card. */
private val ONLINE_LIGHT = Color(0xFF248A3D)
private val ONLINE_DARK = Color(0xFF30D158)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ComputerCard(
    computer: Computer,
    isOnline: Boolean,
    thumbnail: File?,
    thumbnailVersion: Long,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val connectLabel = stringResource(R.string.connect)
    val menuLabel = stringResource(R.string.more_actions)
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClickLabel = connectLabel,
                onLongClickLabel = menuLabel,
                onClick = onConnect,
                onLongClick = { menuOpen = true },
            ),
    ) {
        Thumbnail(thumbnail, thumbnailVersion, online = isOnline)
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isOnline) {
                    Text(
                        stringResource(R.string.on_this_network_mark),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = menuLabel)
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

/** A machine found on the network that is not saved yet. Tapping it saves it and connects. */
@Composable
private fun DiscoveredCard(computer: DiscoveredComputer, onConnect: () -> Unit, onAdd: () -> Unit) {
    val connectLabel = stringResource(R.string.connect)
    OutlinedCard(
        Modifier
            .fillMaxWidth()
            .clip(CardDefaults.outlinedShape)
            .clickable(onClickLabel = connectLabel, onClick = onConnect),
    ) {
        Thumbnail()
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(computer.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (computer.port == ComputerConfig.DEFAULT_PORT) computer.host else "${computer.host}:${computer.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // One tap saves it to the library without connecting.
            TextButton(onClick = onAdd) { Text(stringResource(R.string.add)) }
        }
    }
}

@Composable
private fun lastConnectedText(lastConnected: Long?): String =
    lastConnectedText(LocalContext.current.resources, lastConnected, System.currentTimeMillis())

/** "Connected 5 minutes ago". Under a minute, DateUtils would say "0 minutes ago". */
internal fun lastConnectedText(resources: Resources, lastConnected: Long?, now: Long): String = when {
    lastConnected == null -> resources.getString(R.string.never_connected)
    now - lastConnected < DateUtils.MINUTE_IN_MILLIS -> resources.getString(R.string.connected_just_now)
    else -> resources.getString(
        R.string.connected_ago,
        DateUtils.getRelativeTimeSpanString(lastConnected, now, DateUtils.MINUTE_IN_MILLIS),
    )
}

@Preview(showBackground = true)
@Preview(name = "Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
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
                onlineIds = setOf("2"),
                discovered = listOf(DiscoveredComputer("Kitchen iMac", "192.168.1.31", 5900)),
                discovery = DiscoveryStatus.SEARCHING,
            ),
            onAdd = {}, onEdit = {}, onConnect = {}, onDuplicate = {}, onDelete = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun EmptyLibraryPreview() {
    MarionetteTheme {
        LibraryScreen(
            LibraryUiState(isLoading = false, discovery = DiscoveryStatus.DENIED),
            onAdd = {}, onEdit = {}, onConnect = {}, onDuplicate = {}, onDelete = {},
        )
    }
}
