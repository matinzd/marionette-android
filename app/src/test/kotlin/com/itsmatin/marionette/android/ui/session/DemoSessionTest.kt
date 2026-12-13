package com.itsmatin.marionette.android.ui.session

import android.content.ClipboardManager
import androidx.test.core.app.ApplicationProvider
import com.itsmatin.marionette.android.data.AppPreferences
import com.itsmatin.marionette.android.data.ComputerConfig
import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.data.testSecrets
import com.itsmatin.marionette.android.input.InputMode
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DemoSessionTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    @Test
    fun theDemoConnectsWithoutANetworkAndLeavesNoTrace() = runTest {
        val demo = repository.add("Demo", ComputerConfig(host = "demo"))
        var thumbnails = 0
        val viewModel = SessionViewModel(
            repository,
            testSecrets(folder.root),
            ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(ClipboardManager::class.java),
            demo.id,
            loadPreferences = { AppPreferences(inputMode = InputMode.TRACKPAD) },
            localNetworkAllowed = { false },
            saveThumbnail = { thumbnails++ },
        )
        val state = viewModel.uiState.first { it.status == SessionStatus.Connected }
        assertEquals(InputMode.TRACKPAD, state.inputMode)
        assertTrue(state.isEncrypted)
        assertNotNull(viewModel.frame.first { it != null })

        viewModel.disconnect()
        assertEquals(0, thumbnails)
        assertNull("the demo is never marked as connected", repository.get(demo.id)?.lastConnected)
    }
}
