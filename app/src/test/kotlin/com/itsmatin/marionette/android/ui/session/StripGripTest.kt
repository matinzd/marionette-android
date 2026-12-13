package com.itsmatin.marionette.android.ui.session

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.itsmatin.marionette.android.data.ControlsEdge
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

/** docs/UX.md item 5: dragging the strip's grip to an edge. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp-mdpi")
class StripGripTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aDropUsesTheBoxSizeAtTheTimeOfTheDrop() {
        // The box starts wide, then becomes 400 × 800 px with the strip still at the bottom (the
        // system bars came back, say). The grip was already used once before the change.
        var boxSize by mutableStateOf(IntSize(1600, 800))
        val drops = mutableListOf<ControlsEdge>()
        compose.setContent {
            var drag by remember { mutableStateOf(Offset.Zero) }
            Box(Modifier.size(400.dp, 800.dp)) {
                Box(Modifier.align(Alignment.BottomCenter).offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }.testTag("grip")) {
                    StripGrip(ControlsEdge.BOTTOM, boxSize, Offset.Zero, onDrag = { drag = it }, onDrop = { drops += it })
                }
            }
        }
        val grip = compose.onNodeWithTag("grip")
        grip.performTouchInput { down(center); moveBy(Offset(40f, 0f)); up() }
        compose.waitForIdle()
        assertEquals(listOf(ControlsEdge.BOTTOM), drops)

        boxSize = IntSize(400, 800)
        compose.waitForIdle()
        // The grip starts at (200, 776). Dropped at (380, 400): 20 px from the right edge.
        grip.performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(18f, -37.6f)) }
        }
        // Laid out at the drop point before the finger lifts, as on a device.
        compose.waitForIdle()
        grip.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf(ControlsEdge.BOTTOM, ControlsEdge.RIGHT), drops)
    }
}
