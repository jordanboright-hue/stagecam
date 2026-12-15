package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitTimelineTest {
  // Beep 3 s into the clip; shots at 1.50, 1.80, 2.30, 2.55 s after it.
  private val result = StageResult(beepAt = 3.0, beepHeard = true, shots = listOf(1.50, 1.80, 2.30, 2.55))
  private val timeline = SplitTimeline(result)

  @Test
  fun beforeTheBeepShowsZero() {
    val f = timeline.at(1.0)
    assertEquals("0.00", f.timer)
    assertEquals(0, f.shots)
    assertFalse(f.finished)
  }

  @Test
  fun timerRunsFromTheBeep() {
    val f = timeline.at(4.0)
    assertEquals("1.00", f.timer)
    assertEquals(0, f.shots)
    assertNull(f.newSplit)
  }

  @Test
  fun firstShotHasNoSplit() {
    val f = timeline.at(3.0 + 1.6)
    assertEquals(1, f.shots)
    assertNull(f.newSplit)
    assertTrue(f.recentSplits.isEmpty())
  }

  @Test
  fun newSplitFlashesThenMovesToTheList() {
    val fresh = timeline.at(3.0 + 1.9)
    assertEquals(2, fresh.shots)
    assertEquals("0.30", fresh.newSplit)
    assertTrue(fresh.recentSplits.isEmpty())

    val third = timeline.at(3.0 + 2.35)
    assertEquals(3, third.shots)
    assertEquals("0.50", third.newSplit)
    assertEquals(listOf("0.30"), third.recentSplits)
  }

  @Test
  fun timerHoldsOnLastShotThenShowsSummary() {
    val ringing = timeline.at(3.0 + 2.8)
    assertEquals("2.55", ringing.timer)
    assertFalse(ringing.finished)

    val done = timeline.at(3.0 + 5.0)
    assertTrue(done.finished)
    assertEquals("2.55", done.timer)
    assertEquals(4, done.shots)
    assertEquals("4 shots  First 1.50  Best 0.25", done.summary)
    assertEquals(listOf("0.25", "0.50", "0.30"), done.recentSplits)
  }

  @Test
  fun noShotsKeepsRunning() {
    val t = SplitTimeline(StageResult(1.0, true, emptyList()))
    assertEquals("4.00", t.at(5.0).timer)
    assertFalse(t.at(5.0).finished)
  }

  @Test
  fun noBeepShowsDash() {
    val t = SplitTimeline(StageResult(null, false, emptyList()))
    assertEquals("–", t.at(5.0).timer)
  }
}
