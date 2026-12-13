package com.itsmatin.marionette.android.demo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import com.itsmatin.marionette.android.ard.CursorShape
import com.itsmatin.marionette.android.ard.DisplayLayout
import com.itsmatin.marionette.android.session.RemoteConnection
import com.itsmatin.marionette.android.vnc.DisconnectReason
import com.itsmatin.marionette.android.vnc.Frame
import com.itsmatin.marionette.android.vnc.RemoteInput
import com.itsmatin.marionette.android.vnc.ServerInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The demo computer (SPEC F24): a session with no network behind it, for trying the app, Play
 * review and UI tests. It draws a desktop that shows the input it receives. Call [send] from the
 * main thread; the frame is drawn there too, which is cheap at this size.
 */
class DemoConnection : RemoteConnection {
    private var desktop = DemoDesktop()
    private val bitmap: Bitmap = createBitmap(desktop.width, desktop.height)
    private var version = 0L
    private val _frame = MutableStateFlow<Frame?>(null)

    override val info = ServerInfo(desktopName = NAME, width = desktop.width, height = desktop.height, isMac = true)
    override val frame: StateFlow<Frame?> = _frame.asStateFlow()
    override val cursor: StateFlow<CursorShape?> = MutableStateFlow(null)
    override val displays: StateFlow<DisplayLayout?> = MutableStateFlow(null)
    override val supportsClipboard = true

    /** Its arrow is part of the desktop it draws. */
    override val drawsPointer = true

    /** Nothing crosses a network, so nothing can be read on the way. */
    override val isEncrypted = true
    override val isServerAuthenticated = true

    override fun onEnded(handler: (DisconnectReason) -> Unit) = Unit

    override fun onClipboard(handler: (String) -> Unit) = Unit

    override fun send(input: RemoteInput) {
        val next = desktop.apply(input)
        if (next == desktop) return
        desktop = next
        draw()
    }

    override fun selectDisplay(id: Long?) = Unit

    override fun close() = Unit

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 26f; color = 0xFF1C1C1E.toInt() }
    private val label = Paint(text).apply { color = 0xFF6E6E73.toInt() }
    private val title = Paint(text).apply { textSize = 34f; typeface = Typeface.DEFAULT_BOLD }

    // After the paints above: properties are set in the order they are written.
    init {
        draw()
    }

    private fun draw() {
        val canvas = Canvas(bitmap)
        val w = desktop.width.toFloat()
        val h = desktop.height.toFloat()
        paint.shader = LinearGradient(0f, 0f, w, h, 0xFF2E5BBA.toInt(), 0xFF7A3FB0.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // Menu bar.
        paint.color = 0xE6F2F2F7.toInt()
        canvas.drawRect(0f, 0f, w, MENU_BAR, paint)
        canvas.drawText(NAME, 20f, 28f, Paint(text).apply { typeface = Typeface.DEFAULT_BOLD; textSize = 22f })

        // Panel with what arrived.
        val panel = RectF(w / 2 - 380, 110f, w / 2 + 380, 620f)
        paint.color = 0xF2FFFFFF.toInt()
        canvas.drawRoundRect(panel, 24f, 24f, paint)
        var y = panel.top + 60
        canvas.drawText("This is the demo computer.", panel.left + 36, y, title)
        y += 40
        canvas.drawText("It shows what you type, click and scroll.", panel.left + 36, y, label)
        y += 30
        val rows = listOf(
            "Typed" to desktop.typed.replace('\n', '⏎').takeLast(40).ifEmpty { "—" },
            "Last key" to desktop.lastKey,
            "Modifiers" to desktop.modifiers,
            "Pointer" to "${desktop.pointerX}, ${desktop.pointerY}",
            "Buttons" to desktop.buttonNames,
            "Scroll" to desktop.scroll,
            "Clipboard" to desktop.clipboard.replace('\n', ' ').take(40),
        )
        for ((name, value) in rows) {
            y += 48
            canvas.drawText(name, panel.left + 36, y, label)
            canvas.drawText(value, panel.left + 220, y, text)
        }

        // Where clicks landed, newest brightest.
        desktop.clicks.forEachIndexed { index, (x, cy) ->
            paint.color = 0xFFFFCC00.toInt()
            paint.alpha = 80 + 175 * (index + 1) / desktop.clicks.size
            canvas.drawCircle(x.toFloat(), cy.toFloat(), 14f, paint)
        }
        paint.alpha = 255

        drawPointer(canvas, desktop.pointerX.toFloat(), desktop.pointerY.toFloat())
        _frame.value = Frame.copyOf(bitmap, ++version)
    }

    private fun drawPointer(canvas: Canvas, x: Float, y: Float) {
        val arrow = Path().apply {
            moveTo(x, y)
            lineTo(x, y + 30)
            lineTo(x + 8, y + 23)
            lineTo(x + 14, y + 36)
            lineTo(x + 19, y + 34)
            lineTo(x + 13, y + 21)
            lineTo(x + 23, y + 21)
            close()
        }
        paint.style = Paint.Style.FILL
        paint.color = 0xFF000000.toInt()
        canvas.drawPath(arrow, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawPath(arrow, paint)
        paint.style = Paint.Style.FILL
    }

    private companion object {
        const val NAME = "Marionette Demo"
        const val MENU_BAR = 40f
    }
}
