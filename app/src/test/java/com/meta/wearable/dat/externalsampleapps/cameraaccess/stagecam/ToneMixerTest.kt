package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToneMixerTest {
  private val sr = 44_100

  /** Feeds [seconds] of quiet noise through [mixer] in mic-sized chunks; returns the samples. */
  private fun run(mixer: ToneMixer, seconds: Double, scheduleAtS: Double, leadS: Double): Pair<ShortArray, Double> {
    val total = (seconds * sr).toInt()
    val out = ShortArray(total)
    val rnd = Random(3)
    val chunk = 1764 // 20 ms
    val buf = ByteArray(chunk * 2 + 6)
    var landed = -1.0
    var pos = 0
    while (pos < total) {
      if (landed < 0 && pos >= scheduleAtS * sr) {
        landed = mixer.schedule(BeepTone.make(sr, BeepTone.CLIP_LEVEL), leadS)
      }
      val n = minOf(chunk, total - pos)
      // Offset 6 into the buffer to check offsets are honoured.
      for (i in 0 until n) {
        val v = rnd.nextInt(-300, 300)
        buf[6 + 2 * i] = v.toByte()
        buf[6 + 2 * i + 1] = (v shr 8).toByte()
      }
      mixer.process(buf, 6, n * 2)
      for (i in 0 until n) {
        out[pos + i] = ((buf[6 + 2 * i].toInt() and 0xFF) or (buf[6 + 2 * i + 1].toInt() shl 8)).toShort()
      }
      pos += n
    }
    return out to landed
  }

  @Test
  fun beepLandsWhereScheduledAndIsFoundThere() {
    val (pcm, landed) = run(ToneMixer(sr), seconds = 4.0, scheduleAtS = 1.5, leadS = 0.15)
    assertEquals(1.65, landed, 0.03)
    val x = FloatArray(pcm.size) { pcm[it] / 32768f }
    val beep = ShotDetector.findBeep(x, sr, landed)
    assertNotNull(beep)
    assertEquals(landed, beep!!.first, 0.03)
    // Loud during the beep, quiet before it.
    val at = (landed * sr).toInt() + sr / 10
    assertTrue((at until at + 200).maxOf { abs(pcm[it].toInt()) } > 12_000)
    assertTrue((0 until sr).maxOf { abs(pcm[it].toInt()) } < 400)
  }

  @Test
  fun clipsInsteadOfWrappingAround() {
    val mixer = ToneMixer(sr)
    mixer.schedule(ShortArray(10) { 30_000 }, 0.0)
    val buf = ByteArray(20)
    for (i in 0 until 10) {
      buf[2 * i] = 0x10
      buf[2 * i + 1] = 0x27 // 10000
    }
    mixer.process(buf, 0, 20)
    for (i in 0 until 10) {
      val v = (buf[2 * i].toInt() and 0xFF) or (buf[2 * i + 1].toInt() shl 8)
      assertEquals(32767, v)
    }
  }

  @Test
  fun resetStartsTheCountAgain() {
    val mixer = ToneMixer(sr)
    mixer.process(ByteArray(sr * 2), 0, sr * 2)
    assertEquals(1.0, mixer.schedule(ShortArray(1), 0.0), 1e-9)
    mixer.reset()
    assertEquals(0.5, mixer.schedule(ShortArray(1), 0.5), 1e-9)
  }

  /**
   * A stage as the clip holds it: the app's beep mixed in at 4.0 s, and the same beep as the
   * glasses mic heard it [realLag] s later at [realLevel] (0 = echo cancelling removed it). Shots
   * come 1.30 and 1.60 s after the beep the shooter heard. Returns the clip and where the beep was
   * mixed in.
   */
  private fun stageClip(realLag: Double, realLevel: Float): Pair<FloatArray, Double> {
    val rnd = Random(7)
    val total = 8 * sr
    val mic = ShortArray(total) { rnd.nextInt(-130, 130).toShort() }
    fun add(i: Int, v: Int) {
      mic[i] = (mic[i] + v).coerceIn(-32768, 32767).toShort()
    }
    val mixedAt = 4.0
    val real = BeepTone.make(sr, realLevel)
    val realStart = ((mixedAt + realLag) * sr).toInt()
    for (i in real.indices) add(realStart + i, real[i].toInt())
    for (t in listOf(1.30, 1.60)) {
      val i0 = ((mixedAt + realLag + t) * sr).toInt()
      for (k in 0 until sr / 4) {
        val s = k.toDouble() / sr
        val env = if (s < 0.002) s / 0.002 else Math.exp(-(s - 0.002) * 1000 / 15.0)
        add(i0 + k, ((rnd.nextFloat() * 2 - 1) * env * 49_000).toInt())
      }
    }
    val buf = ByteArray(total * 2)
    for (i in 0 until total) {
      buf[2 * i] = mic[i].toByte()
      buf[2 * i + 1] = (mic[i].toInt() shr 8).toByte()
    }
    val mixer = ToneMixer(sr)
    val chunk = 1764
    var landed = -1.0
    var pos = 0
    while (pos < total) {
      val n = minOf(chunk, total - pos)
      // Asked for exactly on a chunk edge, 0.15 s ahead, as the recorder does.
      if (landed < 0 && pos == ((mixedAt - 0.14) * sr).toInt() / chunk * chunk) {
        landed = mixer.schedule(BeepTone.make(sr, BeepTone.CLIP_LEVEL), mixedAt - pos.toDouble() / sr)
      }
      mixer.process(buf, pos * 2, n * 2)
      pos += n
    }
    assertEquals(mixedAt, landed, 1e-3)
    val x = FloatArray(total) { ((buf[2 * it].toInt() and 0xFF) or (buf[2 * it + 1].toInt() shl 8)).toShort() / 32768f }
    return x to landed
  }

  private fun assertShots(expected: List<Double>, r: StageResult) {
    assertEquals("shots ${r.shots}", expected.size, r.shots.size)
    expected.zip(r.shots).forEach { (e, a) -> assertEquals(e, a, 0.025) }
  }

  @Test
  fun timesRunFromTheBeepTheShooterHeardNotTheMixedCopy() {
    // The real beep reaches the mic a little after the app mixes its copy in (Bluetooth both
    // ways). The shooter went on the real one, so that is where the clock starts.
    for (lag in listOf(0.1, 0.2, 0.35, 0.5)) {
      for (level in listOf(0.15f, 0.5f)) {
        val (x, mixedAt) = stageClip(lag, level)
        val r = ShotDetector.analyze(x, sr, mixedAt, beepMixedIn = true, realBeepLag = lag)
        assertTrue("lag $lag", r.beepHeard)
        assertEquals("lag $lag", mixedAt + lag, r.beepAt!!, 0.025)
        assertShots(listOf(1.30, 1.60), r)
      }
    }
  }

  @Test
  fun realBeepJustAheadOfTheMixedCopyStartsTheClock() {
    val (x, mixedAt) = stageClip(-0.05, 0.5f)
    val r = ShotDetector.analyze(x, sr, mixedAt, beepMixedIn = true, realBeepLag = -0.05)
    assertTrue(r.beepHeard)
    assertEquals(mixedAt - 0.05, r.beepAt!!, 0.025)
    assertShots(listOf(1.30, 1.60), r)
  }

  @Test
  fun withOnlyTheMixedCopyTheResultSaysTheBeepWasNotHeard() {
    val (x, mixedAt) = stageClip(0.0, 0f)
    val r = ShotDetector.analyze(x, sr, mixedAt, beepMixedIn = true, realBeepLag = null)
    assertFalse(r.beepHeard)
    assertEquals(mixedAt, r.beepAt!!, 0.025)
    assertShots(listOf(1.30, 1.60), r)
  }
}
