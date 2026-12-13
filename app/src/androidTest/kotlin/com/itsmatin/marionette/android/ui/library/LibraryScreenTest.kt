package com.itsmatin.marionette.android.ui.library

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itsmatin.marionette.android.data.Computer
import com.itsmatin.marionette.android.data.ComputerConfig
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun emptyLibraryOffersToAddAComputer() {
        var added = 0
        compose.setContent {
            LibraryScreen(LibraryUiState(isLoading = false), onAdd = { added++ }, onEdit = {}, onConnect = {}, onDuplicate = {}, onDelete = {})
        }
        compose.onNodeWithText("No Computers").assertIsDisplayed()
        compose.onNodeWithText("Add Computer").performClick()
        assertEquals(1, added)
    }

    @Test
    fun tappingACardConnects() {
        var connected: String? = null
        val computer = Computer("1", "", 0, config = ComputerConfig(host = "studio.local"))
        compose.setContent {
            LibraryScreen(
                LibraryUiState(isLoading = false, computers = listOf(computer)),
                onAdd = {}, onEdit = {}, onConnect = { connected = it }, onDuplicate = {}, onDelete = {},
            )
        }
        compose.onNodeWithText("studio.local").performClick()
        assertEquals("1", connected)
    }
}
