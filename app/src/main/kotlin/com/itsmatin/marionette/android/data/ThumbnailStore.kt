package com.itsmatin.marionette.android.data

import android.graphics.Bitmap
import androidx.core.graphics.scale
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Library thumbnails: the last frame of each computer's last session, as JPEG files in
 * `filesDir/thumbnails/<id>.jpg` and not in the database (docs/SPEC.md 4.2). Room does not see a
 * file change, so [version] moves with every write, for the library to redraw.
 */
class ThumbnailStore(private val directory: File) {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun file(id: String): File = File(directory, "$id.jpg")

    /** The thumbnail if there is one. */
    fun existing(id: String): File? = file(id).takeIf { it.isFile }

    /** Writes [frame], already reduced with [reduce]. Blocking: call it off the main thread. */
    fun save(id: String, frame: Bitmap) {
        directory.mkdirs()
        val target = file(id)
        val partial = File(directory, "$id.jpg.tmp")
        partial.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        // Renamed into place, so the library never reads half a file.
        if (partial.renameTo(target)) _version.update { it + 1 } else partial.delete()
    }

    fun delete(id: String) {
        if (file(id).delete()) _version.update { it + 1 }
    }

    companion object {
        /** As the iOS app: at most 960 pixels on the longer side, JPEG quality 0.8. */
        const val MAX_DIMENSION = 960
        const val JPEG_QUALITY = 80

        /** The size a [width] × [height] frame is reduced to; never larger than it was. */
        fun reducedSize(width: Int, height: Int, max: Int = MAX_DIMENSION): Pair<Int, Int> {
            val longer = maxOf(width, height)
            if (longer <= max) return width to height
            val ratio = max.toDouble() / longer
            return maxOf(1, Math.round(width * ratio).toInt()) to maxOf(1, Math.round(height * ratio).toInt())
        }

        /** A small copy of [frame] to keep: the live frame goes on changing while it is written. */
        fun reduce(frame: Bitmap): Bitmap {
            val (width, height) = reducedSize(frame.width, frame.height)
            return if (width == frame.width && height == frame.height) frame.copy(Bitmap.Config.ARGB_8888, false) else frame.scale(width, height)
        }
    }
}
