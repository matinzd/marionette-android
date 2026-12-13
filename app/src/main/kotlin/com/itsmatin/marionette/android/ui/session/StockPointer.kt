// The arrow's outline follows Marionette for iOS (Packages/RemoteDesktopMedia/Sources/RemoteDesktopRender/Imaging.swift,
// `stockArrow`), Copyright © 2026 Turing Software, LLC, licensed under the Apache License, Version 2.0.
package com.itsmatin.marionette.android.ui.session

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.input.InputMode

/**
 * A plain arrow drawn at the pointer when nothing else shows where it is: in trackpad mode the
 * pointer is the only way to aim, and some servers send no shape for it.
 */
object StockPointer {
    /**
     * Whether the arrow is drawn: in trackpad mode (in touch mode the finger shows where it
     * aims), with no [shape] from the server, a pointer the Mac has not [hidden], and a server
     * that does not paint its own pointer into the picture ([drawnByServer]).
     */
    fun shows(mode: InputMode, shape: CursorShape?, hidden: Boolean, drawnByServer: Boolean): Boolean =
        mode == InputMode.TRACKPAD && shape == null && !hidden && !drawnByServer

    /** The outline in dp, with the tip, which is the hotspot, at (0, 0). */
    val outline: List<Offset> = listOf(
        Offset(0f, 0f),
        Offset(0f, 17f),
        Offset(4.4f, 12.9f),
        Offset(7.4f, 19.9f),
        Offset(10.4f, 18.6f),
        Offset(7.5f, 11.8f),
        Offset(13.4f, 11.8f),
    )
}

/** Draws the stock arrow with its tip at [tip]: black with a white edge, so it shows on any desktop. */
fun DrawScope.drawStockPointer(tip: Offset) {
    val scale = density
    val path = Path().apply {
        StockPointer.outline.forEachIndexed { index, point ->
            val at = tip + point * scale
            if (index == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y)
        }
        close()
    }
    drawPath(path, Color.Black)
    drawPath(path, Color.White, style = Stroke(width = 1.25f * scale, join = StrokeJoin.Round))
}
