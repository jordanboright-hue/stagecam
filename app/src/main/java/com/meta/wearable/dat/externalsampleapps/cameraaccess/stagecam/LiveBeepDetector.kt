// LiveBeepDetector - hears the RO's shot timer beep while the stage is recording
//
// Fed the glasses mic as it records. Uses the same idea of a beep as ShotDetector.findBeep: a
// steady, pure tone above 1 kHz lasting 60 ms or more (ShotDetector.isToneFrame / isBeep). Fires once, with the sample where the
// tone started, so the app can start its clock and buzz the moment the stage begins.
//
// The live clock is only for the screen. The stage's official times still come from the whole clip
// once it is stopped, where ShotDetector can compare every beep it heard.
//
// Pure Kotlin with no Android calls, so it runs in JVM unit tests.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class LiveBeepDetector(
    private val sr: Int,
    /** If set, only a tone within [ShotDetector.HINT_HZ_TOLERANCE] of this pitch is the beep. */
    private val expectHz: Double? = null,
    /**
     * Called once, on the feeding thread, with the sample the beep began at and the sample it was
     * recognised at (both counted from the first sample fed). The gap is about 120 ms.
     */
    private val onBeep: (startSample: Long, heardAtSample: Long) -> Unit,
) {
  private val fr = max(1, sr / 100) // 10 ms frames
  private val frame = FloatArray(fr)
  private var inFrame = 0
  private var fed = 0L

  // The last WINDOW samples, for the pitch check.
  private val ring = FloatArray(WINDOW)
  private var ringPos = 0

  private var noise = -1f
  private var run = 0
  private var runStart = 0L

  @Volatile
  var heard = false
    private set

  /**
   * Only a tone that starts between these samples (counted from the first one fed) is the beep.
   * Listening for the app's own beep sets them once it has played; until then [listenFrom] is
   * Long.MAX_VALUE, so the detector follows the background level but can't fire. Can be set from
   * any thread.
   */
  @Volatile var listenFrom = 0L
  @Volatile var listenUntil = Long.MAX_VALUE

  /** 16-bit little-endian mono PCM, as the glasses mic delivers it. */
  fun feedPcm16(data: ByteArray, offset: Int, size: Int) {
    if (heard) return
    var i = offset
    val end = offset + size - 1
    while (i < end && !heard) {
      val s = (data[i].toInt() and 0xFF) or (data[i + 1].toInt() shl 8)
      add(s.toShort() / 32768f)
      i += 2
    }
  }

  /** Samples in -1..1. */
  fun feed(x: FloatArray, from: Int = 0, to: Int = x.size) {
    for (i in from until to) {
      if (heard) return
      add(x[i])
    }
  }

  private fun add(v: Float) {
    ring[ringPos] = v
    ringPos = (ringPos + 1) % WINDOW
    frame[inFrame++] = v
    fed++
    if (inFrame == fr) {
      inFrame = 0
      onFrame()
    }
  }

  private fun onFrame() {
    if (heard) return
    var s2 = 0.0
    var pk = 0f
    for (v in frame) {
      val a = abs(v)
      s2 += a * a
      if (a > pk) pk = a
    }
    val rms = sqrt(s2 / fr).toFloat()
    if (noise < 0f) noise = max(rms, 1e-4f)
    val tone = ShotDetector.isToneFrame(rms, pk, noise)
    if (!tone) {
      run = 0
      // Background level, only from non-tone frames. It drops to a quieter frame quickly and
      // rises slowly, so a pop as the mic starts or a burst of gunfire doesn't leave the detector
      // deaf to a beep that follows soon after.
      noise =
          if (rms < noise) max(1e-4f, noise * 0.8f + rms * 0.2f) else min(rms, noise * 1.01f)
      return
    }
    if (run == 0) runStart = fed - fr
    run++
    if (run >= ShotDetector.MIN_TONE_FRAMES && runStart >= listenFrom && runStart <= listenUntil) {
      // Pitch check on the newest samples, oldest first. peakHz looks 512 samples either side of
      // the middle, peakinessAt from 64 before its index: both cover exactly this window.
      val w = FloatArray(WINDOW) { ring[(ringPos + it) % WINDOW] }
      val hz = ShotDetector.peakHz(w, sr, WINDOW / 2)
      val ours = expectHz == null || abs(hz - expectHz) <= ShotDetector.HINT_HZ_TOLERANCE
      val purity = ShotDetector.peakinessAt(w, sr, 64)
      val needed = if (run >= ShotDetector.LONG_TONE_FRAMES) 0.4 else 0.7
      if (hz > 1000 && ours && purity > needed) {
        heard = true
        onBeep(runStart, fed)
      }
    }
  }

  companion object {
    private const val WINDOW = 1024
  }
}
