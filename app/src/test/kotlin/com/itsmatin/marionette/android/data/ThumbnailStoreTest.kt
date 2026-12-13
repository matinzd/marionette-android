package com.itsmatin.marionette.android.data

import androidx.core.graphics.createBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThumbnailStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun framesAreReducedToAtMost960PixelsKeepingTheirShape() {
        assertEquals(960 to 720, ThumbnailStore.reducedSize(2048, 1536))
        assertEquals(540 to 960, ThumbnailStore.reducedSize(1080, 1920))
        assertEquals("a small frame keeps its size", 800 to 600, ThumbnailStore.reducedSize(800, 600))
        assertEquals(960 to 1, ThumbnailStore.reducedSize(4000, 2))
    }

    @Test
    fun savingAndDeletingMoveTheVersion() {
        val store = ThumbnailStore(folder.root.resolve("thumbnails"))
        assertNull(store.existing("a"))
        store.save("a", ThumbnailStore.reduce(createBitmap(1920, 1080)))
        assertNotNull(store.existing("a"))
        assertEquals(1L, store.version.value)
        store.delete("a")
        assertNull(store.existing("a"))
        assertEquals(2L, store.version.value)
        store.delete("a")
        assertEquals("nothing to delete", 2L, store.version.value)
    }
}
