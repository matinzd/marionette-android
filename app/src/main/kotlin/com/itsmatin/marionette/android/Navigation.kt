package com.itsmatin.marionette.android

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.itsmatin.marionette.android.ui.editor.EditorScreen
import com.itsmatin.marionette.android.ui.editor.EditorViewModel
import com.itsmatin.marionette.android.ui.library.LibraryScreen
import com.itsmatin.marionette.android.ui.library.LibraryViewModel
import com.itsmatin.marionette.android.ui.session.SessionScreen
import com.itsmatin.marionette.android.ui.session.SessionViewModel

@Composable
fun MainNavigation() {
    val backStack = rememberNavBackStack(LibraryKey)
    val computers = LocalContext.current.app.computers

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        // The ViewModel decorator gives each entry its own ViewModels, so two editors never share one.
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = entryProvider {
            entry<LibraryKey> {
                LibraryScreen(
                    viewModel = viewModel { LibraryViewModel(computers) },
                    onAdd = { backStack.add(EditorKey()) },
                    onEdit = { id -> backStack.add(EditorKey(id)) },
                    onConnect = { id -> backStack.add(SessionKey(id)) },
                )
            }
            entry<EditorKey> { key ->
                EditorScreen(
                    viewModel = viewModel { EditorViewModel(computers, key.computerId) },
                    onDone = { backStack.removeLastOrNull() },
                )
            }
            entry<SessionKey> { key ->
                SessionScreen(
                    viewModel = viewModel { SessionViewModel(computers, key.computerId) },
                    onDisconnect = { backStack.removeLastOrNull() },
                )
            }
        },
    )
}
