package com.itsmatin.marionette.android.ui.session

import com.itsmatin.marionette.android.data.inMemoryDatabase
import com.itsmatin.marionette.android.data.testRepository
import com.itsmatin.marionette.android.ui.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** docs/UX.md item 16: updates a second, the round trip and the weak link mark. */
@RunWith(RobolectricTestRunner::class)
class LinkMeterTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val db = inMemoryDatabase()
    private val repository = testRepository(db)

    @After
    fun closeDb() = db.close()

    private val s = 1_000_000_000L

    @Test
    fun updatesASecondComeFromTheFrameVersions() {
        val meter = LinkMeter()
        meter.start(0)
        assertNull(meter.sample(s, 10, s, null, false).updatesPerSecond)
        assertEquals(30, meter.sample(2 * s, 40, 2 * s, null, false).updatesPerSecond)
        // Half a second late: counted over the time that went by.
        assertEquals(20, meter.sample(3 * s + s / 2, 70, 3 * s, null, false).updatesPerSecond)
        assertEquals(0, meter.sample(4 * s + s / 2, 70, 4 * s, null, false).updatesPerSecond)
    }

    @Test
    fun aSmallerVersionIsANewSessionAndIsNotCounted() {
        val meter = LinkMeter()
        meter.start(0)
        meter.sample(s, 500, s, null, false)
        assertNull(meter.sample(2 * s, 3, 2 * s, null, false).updatesPerSecond)
        assertEquals(5, meter.sample(3 * s, 8, 3 * s, null, false).updatesPerSecond)
    }

    @Test
    fun theLinkIsWeakAfterSixSecondsOfSilence() {
        val meter = LinkMeter()
        meter.start(0)
        assertFalse(meter.sample(6 * s - 1, 1, 0, null, false).weak)
        val weak = meter.sample(7 * s + s / 2, 1, 0, null, false)
        assertTrue(weak.weak)
        assertEquals(7, weak.silentSeconds)
        // Something came: all is well again.
        assertFalse(meter.sample(8 * s, 2, 8 * s - 1, null, false).weak)
    }

    @Test
    fun aSilenceBeforeSamplingStartedDoesNotCount() {
        val meter = LinkMeter()
        // Last heard at 0, then the app was in the background until 100 s.
        meter.start(100 * s)
        assertFalse(meter.sample(105 * s, 1, 0, null, false).weak)
        assertTrue(meter.sample(106 * s, 1, 0, null, false).weak)
    }

    @Test
    fun aBriefStopLikeARotationKeepsTheSilence() {
        val meter = LinkMeter()
        meter.start(0)
        assertFalse(meter.sample(5 * s, 1, 0, 18, true).weak)
        // The activity is made again: sampling stops and starts a moment later.
        meter.stop(5 * s)
        meter.start(5 * s + s / 5)
        assertTrue(meter.sample(7 * s, 1, 0, 18, true).weak)
        // A real stay in the background still does not count.
        meter.stop(8 * s)
        meter.start(60 * s)
        assertFalse(meter.sample(61 * s, 1, 0, 18, true).weak)
    }

    @Test
    fun aWeakLinkShowsNoOldRoundTrip() {
        val meter = LinkMeter()
        meter.start(0)
        assertEquals(18, meter.sample(s, 1, s, 18, true).roundTripMillis)
        // Nothing for 10 s: the 18 ms measured before says nothing about the link now.
        val stats = meter.sample(11 * s, 1, s, 18, true)
        assertTrue(stats.weak)
        assertNull(stats.roundTripMillis)
    }

    @Test
    fun aConnectionThatWatchesNothingIsNeverWeak() {
        val meter = LinkMeter()
        meter.start(0)
        val stats = meter.sample(60 * s, 1, null, null, false)
        assertFalse(stats.weak)
        assertNull(stats.roundTripMillis)
    }

    @Test
    fun theSessionReportsWhatItsConnectionMeasured() = runTest {
        val remote = RecordingRemote()
        val viewModel = connectedSession(repository, folder.root, remote)
        viewModel.startLinkSampling(0)
        remote.heardAt = 0
        remote.roundTripMillis = 35
        viewModel.sampleLink(s)
        remote.sendFrame(25)
        viewModel.sampleLink(2 * s)
        assertEquals(LinkStats(updatesPerSecond = 24, roundTripMillis = 35, silentSeconds = null), viewModel.link.value)
        viewModel.sampleLink(9 * s)
        assertEquals(9, viewModel.link.value.silentSeconds)
        viewModel.disconnect()
        assertEquals(LinkStats(), viewModel.link.value)
    }
}
