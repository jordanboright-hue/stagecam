package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic stage clips: background noise, "Shooter ready / Standby" voice-like sounds, our 2 kHz
 * beep, then shots (noise bursts that decay like a bang). Sound is band-limited like the glasses'
 * Bluetooth mic and can be clipped like real gunfire.
 */
class ShotDetectorTest {
  private val sr = 44_100

  private class Clip(seconds: Double, val sr: Int, seed: Int = 1) {
    val x = FloatArray((seconds * sr).toInt())
    val rnd = Random(seed)

    fun noise(level: Float) {
      for (i in x.indices) x[i] += (rnd.nextFloat() * 2 - 1) * level
    }

    /** A voice-like sound: a low buzz with harmonics and a wobbling pitch. */
    fun voice(at: Double, len: Double, level: Float) {
      val i0 = (at * sr).toInt()
      val n = (len * sr).toInt()
      var ph = 0.0
      for (k in 0 until n) {
        val f0 = 140.0 + 30 * sin(2 * PI * 3 * k / sr)
        ph += 2 * PI * f0 / sr
        var v = 0.0
        for (h in 1..12) v += sin(h * ph) / h
        val env = sin(PI * k / n)
        x[i0 + k] += (v * env * level * 0.5).toFloat()
      }
    }

    fun beep(at: Double, hz: Double = 2000.0, len: Double = 0.4, level: Float = 0.3f) {
      val i0 = (at * sr).toInt()
      for (k in 0 until (len * sr).toInt()) x[i0 + k] += (sin(2 * PI * hz * k / sr) * level).toFloat()
    }

    /** A gunshot: a broadband burst with a ~2 ms attack and ~15 ms decay, plus a weaker echo tail. */
    fun shot(at: Double, level: Float = 1.5f, tailMs: Double = 15.0, echo: Float = 0.08f) {
      val i0 = (at * sr).toInt()
      val n = (0.25 * sr).toInt()
      for (k in 0 until n) {
        if (i0 + k >= x.size) break
        val t = k.toDouble() / sr
        val env = (if (t < 0.002) t / 0.002 else exp(-(t - 0.002) * 1000 / tailMs)) + echo * exp(-t * 1000 / 60.0) * (if (t > 0.01) 1.0 else 0.0)
        x[i0 + k] += ((rnd.nextFloat() * 2 - 1) * env * level).toFloat()
      }
    }

    /** Simple low-pass (a few one-pole passes), like a Bluetooth mic's narrow band. */
    fun lowPass(hz: Double) {
      val a = (1 - exp(-2 * PI * hz / sr)).toFloat()
      repeat(3) {
        var y = 0f
        for (i in x.indices) {
          y += a * (x[i] - y)
          x[i] = y
        }
      }
    }

    fun clip(limit: Float = 1f) {
      for (i in x.indices) x[i] = x[i].coerceIn(-limit, limit)
    }
  }

  private fun stage(shots: List<Double>, beepAt: Double = 4.0, seed: Int = 1, band: Double = 7000.0): Clip {
    val c = Clip(beepAt + (shots.maxOrNull() ?: 0.0) + 1.5, sr, seed)
    c.noise(0.004f)
    c.voice(0.5, 0.8, 0.25f) // "Shooter ready"
    c.voice(2.3, 0.6, 0.25f) // "Standby"
    c.beep(beepAt)
    shots.forEach { c.shot(beepAt + it) }
    c.lowPass(band)
    c.clip()
    return c
  }

  private fun assertTimes(expected: List<Double>, actual: List<Double>, tol: Double = 0.01) {
    assertEquals("shot count, got $actual", expected.size, actual.size)
    expected.zip(actual).forEach { (e, a) -> assertTrue("expected $e got $a", abs(e - a) < tol) }
  }

  @Test
  fun findsBeepAndShots() {
    val shots = listOf(1.20, 1.45, 1.71, 2.60, 2.85, 3.90)
    val c = stage(shots)
    val r = ShotDetector.analyze(c.x, sr, beepHint = 4.1)
    assertTrue(r.beepHeard)
    assertEquals(4.0, r.beepAt!!, 0.02)
    assertTimes(shots, r.shots, tol = 0.02)
    assertEquals(1.20, r.firstShot!!, 0.02)
    assertEquals(0.25, r.bestSplit!!, 0.02)
  }

  @Test
  fun beepHeardLiveBeforeTheClipStartsTimesFromIt() {
    // Voice commands heard the RO's timer 0.3 s before the clip's sound began. The clip has no
    // beep, so shots are timed from that point.
    val shots = listOf(1.20, 1.45, 2.10)
    val c = Clip(4.0, sr)
    c.noise(0.004f)
    shots.forEach { c.shot(it - 0.3) }
    c.lowPass(7000.0)
    c.clip()
    val r = ShotDetector.analyze(c.x, sr, beepHint = -0.3)
    assertTrue(r.beepHeard)
    assertEquals(-0.3, r.beepAt!!, 1e-9)
    assertTimes(shots, r.shots, tol = 0.02)
  }

  @Test
  fun voicePromptsAreNotTheBeep() {
    val c = stage(listOf(1.0))
    val beep = ShotDetector.findBeep(c.x, sr, hint = null)
    assertNotNull(beep)
    assertEquals(4.0, beep!!.first, 0.02)
  }

  @Test
  fun fastPairsCount() {
    // Doubles 0.12 s apart, as on a close target.
    val shots = listOf(0.90, 1.02, 1.60, 1.72, 2.30, 2.42)
    val r = ShotDetector.analyze(stage(shots).x, sr, beepHint = 4.0)
    assertTimes(shots, r.shots, tol = 0.02)
  }

  @Test
  fun narrowbandBluetoothSoundStillWorks() {
    val shots = listOf(1.1, 1.5, 2.2)
    val r = ShotDetector.analyze(stage(shots, band = 3400.0).x, sr, beepHint = 4.0)
    assertTrue(r.beepHeard)
    assertTimes(shots, r.shots, tol = 0.02)
  }

  @Test
  fun otherBaysAreIgnored() {
    val shots = listOf(1.0, 1.4, 1.8)
    val c = Clip(8.0, sr)
    c.noise(0.004f)
    c.beep(4.0)
    shots.forEach { c.shot(4.0 + it) }
    c.shot(4.0 + 1.2, level = 0.12f) // distant shot from the next bay
    c.shot(4.0 + 2.5, level = 0.10f)
    c.clip()
    val r = ShotDetector.analyze(c.x, sr, beepHint = 4.0)
    assertTimes(shots, r.shots, tol = 0.02)
  }

  @Test
  fun beepRemovedByEchoCancellingFallsBackToAppTime() {
    val c = Clip(8.0, sr)
    c.noise(0.004f)
    c.voice(1.0, 0.6, 0.25f)
    listOf(1.3, 1.6).forEach { c.shot(4.0 + it) }
    c.clip()
    val r = ShotDetector.analyze(c.x, sr, beepHint = 4.05)
    assertFalse(r.beepHeard)
    assertEquals(4.05, r.beepAt!!, 1e-9)
    assertTimes(listOf(1.25, 1.55), r.shots, tol = 0.02)
  }

  @Test
  fun anotherTimersBeepIsSkippedWhenWeKnowRoughlyWhenOursWas() {
    val c = stage(listOf(1.0))
    c.beep(3.3, hz = 3200.0) // the next bay's timer, just before ours
    val beep = ShotDetector.findBeep(c.x, sr, hint = 4.1)
    assertEquals(4.0, beep!!.first, 0.02)
  }

  @Test
  fun anotherTimersBeepIsNotOursWhenOursWasRemoved() {
    // Echo cancelling took our beep out, and the next bay's timer went off 0.75 s before it.
    val c = Clip(8.0, sr)
    c.noise(0.004f)
    c.beep(3.3, hz = 3200.0)
    listOf(1.3, 1.6).forEach { c.shot(4.05 + it) }
    c.clip()
    val r = ShotDetector.analyze(c.x, sr, beepHint = 4.05)
    assertFalse(r.beepHeard)
    assertEquals(4.05, r.beepAt!!, 1e-9)
    assertTimes(listOf(1.3, 1.6), r.shots, tol = 0.02)
  }

  @Test
  fun beepIsTimedFromItsStartWhenTheHintRunsLate() {
    // The mic starts a moment after the clip, so the app's idea of the beep time runs late.
    val shots = listOf(1.3, 1.6)
    for (late in listOf(0.5, 0.9, 1.1, 1.3, 1.6)) {
      val r = ShotDetector.analyze(stage(shots).x, sr, beepHint = 4.0 + late)
      assertTrue("hint $late s late", r.beepHeard)
      assertEquals("hint $late s late", 4.0, r.beepAt!!, 0.02)
      assertTimes(shots, r.shots, tol = 0.02)
    }
  }

  /** A stage started by the RO's timer: no app beep, so no hint. */
  private fun roStage(
      shots: List<Double>,
      beepAt: Double = 3.0,
      hz: Double = 2800.0,
      band: Double = 7000.0,
      extra: Clip.() -> Unit = {},
  ): Clip {
    val c = Clip(beepAt + (shots.maxOrNull() ?: 0.0) + 2.0, sr)
    c.noise(0.004f)
    c.voice(0.6, 0.9, 0.25f) // RO: "Are you ready?"
    c.voice(1.9, 0.6, 0.25f) // RO: "Standby"
    c.beep(beepAt, hz = hz)
    shots.forEach { c.shot(beepAt + it) }
    c.extra()
    c.lowPass(band)
    c.clip()
    return c
  }

  @Test
  fun roTimerBeepStartsTheStageWithoutAHint() {
    val shots = listOf(1.35, 1.62, 1.90, 3.10)
    for (hz in listOf(1800.0, 2800.0, 3400.0)) {
      val r = ShotDetector.analyze(roStage(shots, hz = hz).x, sr, beepHint = null)
      assertTrue("$hz Hz beep heard", r.beepHeard)
      assertEquals("$hz Hz", 3.0, r.beepAt!!, 0.02)
      assertTimes(shots, r.shots, tol = 0.02)
    }
  }

  @Test
  fun roTimerBeepOverNarrowbandBluetooth() {
    val shots = listOf(1.3, 1.6)
    val r = ShotDetector.analyze(roStage(shots, hz = 2500.0, band = 3400.0).x, sr, beepHint = null)
    assertEquals(3.0, r.beepAt!!, 0.02)
    assertTimes(shots, r.shots, tol = 0.02)
  }

  @Test
  fun quieterTimerInTheNextBayIsNotTheRoTimer() {
    val shots = listOf(1.3, 1.6)
    val c = roStage(shots) { beep(2.55, hz = 3200.0, len = 0.3, level = 0.08f) }
    val r = ShotDetector.analyze(c.x, sr, beepHint = null)
    assertEquals(3.0, r.beepAt!!, 0.02)
    assertTimes(shots, r.shots, tol = 0.02)
  }

  @Test
  fun anEarlierTimerBeepIsNotTheStartBeep() {
    // The RO's timer went off once before the real start (a false start, or the RO checking it).
    // The start beep is the last one before the shooting begins.
    val shots = listOf(1.3, 1.6, 2.4)
    val c = roStage(shots, beepAt = 7.0) { beep(3.5, hz = 2800.0) }
    val r = ShotDetector.analyze(c.x, sr, beepHint = null)
    assertEquals(7.0, r.beepAt!!, 0.02)
    assertTimes(shots, r.shots, tol = 0.02)
  }

  @Test
  fun aLouderBeepAfterTheStageDoesNotReplaceTheStartBeep() {
    val shots = listOf(1.3, 1.6)
    val c = roStage(shots) { beep(3.0 + 3.0, hz = 2800.0, level = 0.5f) } // timer's review beep
    val r = ShotDetector.analyze(c.x, sr, beepHint = null)
    assertEquals(3.0, r.beepAt!!, 0.02)
    assertTimes(shots, r.shots, tol = 0.02)
  }

  @Test
  fun silenceGivesNoShots() {
    val c = Clip(6.0, sr)
    c.noise(0.003f)
    val r = ShotDetector.analyze(c.x, sr, beepHint = null)
    assertNull(r.beepAt)
    assertTrue(r.shots.isEmpty())
  }

  @Test
  fun summaryLists() {
    val r = StageResult(4.0, true, listOf(1.2, 1.5))
    val s = r.summary("Stage01")
    assertTrue(s, s.contains("Time: 1.50   Shots: 2   First shot: 1.20"))
    assertTrue(s, s.contains("0.30"))
  }
}
