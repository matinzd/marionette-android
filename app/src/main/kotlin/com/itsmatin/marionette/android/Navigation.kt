package com.itsmatin.marionette.android

import android.content.ClipboardManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.itsmatin.marionette.android.discovery.Discovery
import com.itsmatin.marionette.android.discovery.NsdServiceBrowser
import com.itsmatin.marionette.android.ui.LocalNetwork
import com.itsmatin.marionette.android.ui.editor.EditorScreen
import com.itsmatin.marionette.android.ui.editor.EditorViewModel
import com.itsmatin.marionette.android.ui.library.LibraryScreen
import com.itsmatin.marionette.android.ui.library.LibraryViewModel
import com.itsmatin.marionette.android.ui.session.SessionScreen
import com.itsmatin.marionette.android.ui.session.SessionViewModel
import com.itsmatin.marionette.android.ui.settings.LicencesScreen
import com.itsmatin.marionette.android.ui.settings.SettingsScreen
import com.itsmatin.marionette.android.ui.settings.SettingsViewModel

@Composable
fun MainNavigation() {
    val backStack = rememberNavBackStack(LibraryKey)
    // ViewModels outlive the Activity (a rotation), so they get the application's context.
    val context = LocalContext.current.applicationContext
    val computers = context.app.computers
    val secrets = context.app.secrets
    val preferences = context.app.preferences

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
                    viewModel = viewModel { LibraryViewModel(computers, secrets::forget, Discovery(NsdServiceBrowser(context)), context.app.thumbnails) },
                    onAdd = { backStack.add(EditorKey()) },
                    onEdit = { id -> backStack.add(EditorKey(id)) },
                    onConnect = { id -> backStack.add(SessionKey(id)) },
                    onSettings = { backStack.add(SettingsKey) },
                )
            }
            entry<EditorKey> { key ->
                EditorScreen(
                    viewModel = viewModel { EditorViewModel(computers, secrets, key.computerId) },
                    onDone = { backStack.removeLastOrNull() },
                )
            }
            entry<SessionKey> { key ->
                SessionScreen(
                    viewModel = viewModel {
                        SessionViewModel(
                            computers,
                            secrets,
                            context.getSystemService(ClipboardManager::class.java),
                            key.computerId,
                            loadPreferences = preferences::current,
                            localNetworkAllowed = { LocalNetwork.isGranted(context) },
                            touchExploration = {
                                context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
                            },
                            saveThumbnail = { frame -> context.app.saveThumbnail(key.computerId, frame) },
                            choices = preferences,
                        )
                    },
                    onClose = { backStack.removeLastOrNull() },
                    onEdit = { id ->
                        backStack.removeLastOrNull()
                        backStack.add(EditorKey(id))
                    },
                )
            }
            entry<SettingsKey> {
                SettingsScreen(
                    viewModel = viewModel { SettingsViewModel(preferences) },
                    onBack = { backStack.removeLastOrNull() },
                    onLicences = { backStack.add(LicencesKey) },
                )
            }
            entry<LicencesKey> { LicencesScreen(onBack = { backStack.removeLastOrNull() }) }
        },
    )
}
