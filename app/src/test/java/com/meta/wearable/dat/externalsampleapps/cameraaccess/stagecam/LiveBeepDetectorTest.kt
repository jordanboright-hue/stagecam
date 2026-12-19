package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The RO's timer beep heard live, fed the way the glasses mic delivers it: 16-bit PCM chunks. */
class LiveBeepDetectorTest {
  private val sr = 44_100
  private val rnd = Random(3)

  private fun silence(seconds: Double) = FloatArray((seconds * sr).toInt()) { (rnd.nextFloat() * 2 - 1) * 0.004f }

  private fun FloatArray.beep(at: Double, hz: Double, len: Double = 0.4, level: Float = 0.3f) {
    val i0 = (at * sr).toInt()
    for (k in 0 until (len * sr).toInt()) this[i0 + k] += (sin(2 * PI * hz * k / sr) * level).toFloat()
  }

  private fun FloatArray.voice(at: Double, len: Double) {
    val i0 = (at * sr).toInt()
    val n = (len * sr).toInt()
    var ph = 0.0
    for (k in 0 until n) {
      ph += 2 * PI * (140.0 + 30 * sin(2 * PI * 3 * k / sr)) / sr
      var v = 0.0
      for (h in 1..12) v += sin(h * ph) / h
      this[i0 + k] += (v * sin(PI * k / n) * 0.12).toFloat()
    }
  }

  private fun FloatArray.shot(at: Double) {
    val i0 = (at * sr).toInt()
    for (k in 0 until (0.25 * sr).toInt()) {
      if (i0 + k >= size) break
      val t = k.toDouble() / sr
      val env = if (t < 0.002) t / 0.002 else exp(-(t - 0.002) * 1000 / 15.0)
      this[i0 + k] = (this[i0 + k] + (rnd.nextFloat() * 2 - 1) * env * 1.5).toFloat().coerceIn(-1f, 1f)
    }
  }

  /** Feeds [x] in mic-sized chunks of 16-bit PCM; returns the beep start in seconds, or null. */
  private fun listen(x: FloatArray): Double? {
    var at: Long? = null
    var calls = 0
    val d = LiveBeepDetector(sr) { start, _ -> at = start; calls++ }
    val pcm = ByteArray(x.size * 2)
    x.forEachIndexed { i, v ->
      val s = (v.coerceIn(-1f, 1f) * 32767).toInt()
      pcm[2 * i] = s.toByte()
      pcm[2 * i + 1] = (s shr 8).toByte()
    }
    val chunk = 3_528 // a typical AudioRecord read
    var o = 0
    while (o < pcm.size) {
      val n = minOf(chunk, pcm.size - o)
      d.feedPcm16(pcm, o, n)
      o += n
    }
    assertFalse("fired more than once", calls > 1)
    return at?.let { it / sr.toDouble() }
  }

  @Test
  fun hearsTheTimerBeep() {
    for (hz in listOf(1800.0, 2800.0, 3400.0)) {
      val x = silence(6.0)
      x.voice(0.6, 0.9)
      x.voice(1.9, 0.6)
      x.beep(3.0, hz)
      x.shot(4.3)
      x.shot(4.6)
      val at = listen(x)
      assertNotNull("$hz Hz", at)
      assertEquals("$hz Hz", 3.0, at!!, 0.02)
    }
  }

  @Test
  fun voicesAndShotsAreNotABeep() {
    val x = silence(6.0)
    x.voice(0.6, 0.9)
    x.voice(1.9, 0.6)
    listOf(3.0, 3.3, 3.6, 4.5).forEach { x.shot(it) }
    assertNull(listen(x))
  }

  @Test
  fun gunfireFromTheNextBayJustBeforeTheBeepDoesNotHideIt() {
    val x = silence(6.0)
    listOf(2.3, 2.5, 2.7, 2.85).forEach { x.shot(it) }
    x.beep(3.0, 2800.0)
    val at = listen(x)
    assertNotNull(at)
    assertEquals(3.0, at!!, 0.02)
  }

  @Test
  fun aPopAsTheMicStartsDoesNotHideTheBeep() {
    val x = silence(4.0)
    for (k in 0 until 400) x[k] = if (k % 2 == 0) 0.9f else -0.9f
    x.beep(0.6, 2800.0)
    val at = listen(x)
    assertNotNull(at)
    assertEquals(0.6, at!!, 0.02)
  }

  /** The app's own beep heard back on the mic: only our pitch, and only once it has been played. */
  private fun listenForOurs(x: FloatArray, playedAt: Double): Double? {
    var at: Long? = null
    val d = LiveBeepDetector(sr, expectHz = BeepTone.HZ) { start, _ -> at = start }
    d.listenFrom = Long.MAX_VALUE
    val played = (playedAt * sr).toInt()
    d.feed(x, 0, played)
    d.listenFrom = played - sr / 5L
    d.listenUntil = played + sr.toLong()
    d.feed(x, played)
    return at?.let { it / sr.toDouble() }
  }

  @Test
  fun hearsOurOwnBeepOnlyAfterItIsPlayed() {
    val x = silence(6.0)
    x.beep(1.0, 2000.0) // the next bay uses the same timer pitch, well before ours
    x.beep(3.1, 2000.0) // ours, 0.1 s after the app played it
    assertEquals(3.1, listenForOurs(x, playedAt = 3.0)!!, 0.02)
  }

  @Test
  fun anotherPitchIsNotOurBeep() {
    val x = silence(6.0)
    x.beep(3.1, 3200.0)
    assertNull(listenForOurs(x, playedAt = 3.0))
  }

  @Test
  fun aToneLongAfterOurBeepIsNotIt() {
    val x = silence(6.0)
    x.beep(4.5, 2000.0)
    assertNull(listenForOurs(x, playedAt = 3.0))
  }

  @Test
  fun aBlipIsNotABeep() {
    val x = silence(3.0)
    x.beep(1.0, 2800.0, len = 0.04) // a beep is 60 ms or more
    assertNull(listen(x))
  }
}
