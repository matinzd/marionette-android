package com.itsmatin.marionette.android.ui.library

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LastConnectedTextTest {
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources
    private val now = 1_800_000_000_000L

    @Test
    fun aSessionUnderAMinuteAgoIsJustNow() {
        assertEquals("Connected just now", lastConnectedText(resources, now - 20_000, now))
    }

    @Test
    fun olderSessionsSayHowLongAgo() {
        assertEquals("Connected 5 minutes ago", lastConnectedText(resources, now - 5 * 60_000, now))
        assertEquals("Never connected", lastConnectedText(resources, null, now))
    }
}
