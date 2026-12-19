package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Sound from a real StageCam clip (Dec 2026): an RO's shot timer going off behind the shooter, as
 * the glasses' mic heard it. Mono 16-bit at 22.05 kHz, 7.5 s, cut from 1.5 s into the clip.
 *
 * The timer beeps at about 4 kHz. The glasses' gating and noise suppression make it quiet (RMS
 * 0.005-0.009) and cut it down within ~100 ms, so the first versions, which wanted an RMS of 0.01
 * and 120 ms of tone, never heard it. It beeps at 4.61 s and 6.62 s here.
 */
class RealGlassesClipTest {
  private val sr = 22_050

  private fun pcm(): ByteArray =
      javaClass.classLoader!!.getResourceAsStream("ro_timer_glasses.s16")!!.use { it.readBytes() }

  private fun samples(): FloatArray {
    val b = pcm()
    return FloatArray(b.size / 2) {
      ((b[2 * it].toInt() and 0xFF) or (b[2 * it + 1].toInt() shl 8)).toShort() / 32768f
    }
  }

  @Test
  fun hearsTheTimerLive() {
    var at: Long? = null
    val d = LiveBeepDetector(sr) { start, _ -> if (at == null) at = start }
    val b = pcm()
    var o = 0
    while (o < b.size) {
      val n = minOf(1_764, b.size - o)
      d.feedPcm16(b, o, n)
      o += n
    }
    assertNotNull("timer beep not heard", at)
    assertEquals(4.61, at!! / sr.toDouble(), 0.03)
  }

  @Test
  fun findsTheTimerInTheClip() {
    val beep = ShotDetector.findBeep(samples(), sr, hint = null)
    assertNotNull("timer beep not found", beep)
    assertEquals(4.61, beep!!.first, 0.03)
  }
}
