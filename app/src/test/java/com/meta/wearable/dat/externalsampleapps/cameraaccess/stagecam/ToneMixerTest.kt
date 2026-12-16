package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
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
}
