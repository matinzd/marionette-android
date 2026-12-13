package com.itsmatin.marionette.android.demo

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itsmatin.marionette.android.vnc.RemoteInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DemoConnectionTest {
    @Test
    fun drawsAFrameAndRedrawsOnInput() {
        val demo = DemoConnection()
        val first = demo.frame.value
        assertNotNull(first)
        first!!
        assertEquals(demo.info.width, first.bitmap.width)
        assertEquals(demo.info.height, first.bitmap.height)
        demo.send(RemoteInput.Pointer(10, 10, 0))
        assertNotEquals(first.version, demo.frame.value!!.version)
    }
}
