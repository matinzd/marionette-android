package com.itsmatin.marionette.android.ui.session

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** docs/UX.md item 20: the grip and Hide always show; the buttons between them scroll. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp-mdpi")
class StripToolbarTest {
    @get:Rule
    val compose = createComposeRule()

    private fun strip(vertical: Boolean) {
        compose.setContent {
            Box(if (vertical) Modifier.size(100.dp, 300.dp) else Modifier.size(300.dp, 100.dp)) {
                StripToolbar(
                    vertical,
                    Modifier,
                    leading = { Box(Modifier.size(48.dp).testTag("grip")) },
                    trailing = { Box(Modifier.size(48.dp).testTag("hide")) },
                ) {
                    repeat(8) { Box(Modifier.size(48.dp)) }
                }
            }
        }
    }

    @Test
    fun aTooShortRowKeepsHideWhole() {
        strip(vertical = false)
        val hide = compose.onNodeWithTag("hide", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(48f, (hide.right - hide.left).value, 0.5f)
        assertTrue("Hide ends at ${hide.right}", hide.right.value <= 300f)
    }

    @Test
    fun aTooShortColumnKeepsHideWhole() {
        strip(vertical = true)
        val hide = compose.onNodeWithTag("hide", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(48f, (hide.bottom - hide.top).value, 0.5f)
        assertTrue("Hide ends at ${hide.bottom}", hide.bottom.value <= 300f)
    }
}
