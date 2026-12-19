// ShotDetector - finds the start beep and the shots in a stage clip's sound
//
// Ported from Jordan's Shot Timer (index.html, findBeep / findShots), which was checked against a
// real range clip, the same clip with indoor echo, a clip with talking and beeps, and 162 recorded
// shots from a public gunshot dataset. Changes for StageCam:
//  - The beep search knows our own beep (2 kHz) and roughly when the app played it, so the
//    "Shooter ready / Standby" voice prompts and other bays' timers can't be taken for it.
//  - If the glasses never hear the beep (their echo cancelling can remove it), the app's own beep
//    time is used instead, and the result says so.
//  - Timed by the RO's own timer (no app beep, so no hint): the closest loud beep is taken, not
//    simply the first, so a quieter timer in the next bay going off first isn't taken for it.
//  - Clipped shots: gunfire saturates the glasses mic, so a shot that comes while the last one is
//    still ringing can't rise 5x over it. A clipped peak only has to rise 3x.
//
// Pure Kotlin with no Android calls, so it runs in JVM unit tests.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One stage's result. Shot times are seconds from the beep. */
data class StageResult(
    /** Beep time in the clip, in seconds from the start of its sound. */
    val beepAt: Double?,
    /** True when the beep was heard in the clip; false when the app's own beep time was used. */
    val beepHeard: Boolean,
    val shots: List<Double>,
) {
  val count: Int
    get() = shots.size

  val firstShot: Double?
    get() = shots.firstOrNull()

  /** Total time: beep to last shot. */
  val total: Double?
    get() = shots.lastOrNull()

  /** Split before each shot after the first. */
  val splits: List<Double>
    get() = shots.zipWithNext { a, b -> b - a }

  val bestSplit: Double?
    get() = splits.minOrNull()

  /** Plain-text summary for a sidecar file or sharing. */
  fun summary(name: String): String = buildString {
    appendLine(name)
    if (beepAt == null) {
      appendLine("No beep found, so no times.")
      return@buildString
    }
    appendLine("Time: ${fmt(total)}   Shots: $count   First shot: ${fmt(firstShot)}")
    if (!beepHeard) appendLine("(Beep not heard on the glasses; timed from the app's beep, may be off by ~0.2 s)")
    appendLine("Best split: ${fmt(bestSplit)}")
    appendLine()
    appendLine("Shot   Time   Split")
    shots.forEachIndexed { i, t ->
      val split = if (i == 0) "-" else fmt(t - shots[i - 1])
      appendLine(String.format(java.util.Locale.US, "%4d  %5s  %5s", i + 1, fmt(t), split))
    }
  }

  companion object {
    fun fmt(t: Double?): String =
        if (t == null) "–" else String.format(java.util.Locale.US, "%.2f", t)
  }
}

object ShotDetector {
  const val BEEP_HZ = 2_000.0

  /**
   * Analyses a stage clip's sound.
   *
   * @param x mono samples, -1..1
   * @param sr sample rate
   * @param beepHint where the app thinks it played the beep, seconds from the start of the sound
   *   (null if unknown)
   * @param sensitivity 1..10, like Shot Timer's Video tab: higher keeps quieter bangs
   * @param beepMixedIn the app mixed its own copy of the beep into the sound at [beepHint]
   * @param realBeepLag with [beepMixedIn]: how long after that copy the mic heard the real beep, in
   *   seconds (negative if before it; null if the mic never heard it)
   */
  fun analyze(
      x: FloatArray,
      sr: Int,
      beepHint: Double?,
      sensitivity: Int = 5,
      beepMixedIn: Boolean = false,
      realBeepLag: Double? = null,
  ): StageResult {
    // A hint before the clip's sound starts: the RO's timer beeped before the clip did (heard live
    // with voice commands on). The beep isn't in the clip, so time from the hint itself.
    val beep = if (beepHint != null && beepHint < 0) null else findBeep(x, sr, beepHint)
    val found = beep?.first ?: beepHint
    if (found == null) return StageResult(null, false, emptyList())
    if (!beepMixedIn) {
      // Look for shots just after the beep ends (or ~0.45 s after the app's beep, its full length).
      val from = (beep?.second ?: (found + 0.45)) + 0.05
      val shots = findShots(x, sr, from, sensitivity).map { it - found }
      // A beep before the clip was heard live, as it happened, so its time is as good as one found.
      return StageResult(found, beep != null || found < 0, shots)
    }
    // The app mixed its own copy of the beep into the clip at beepHint, so a beep is always found
    // there. But that spot is an estimate of when the sound reached the glasses. The beep the
    // shooter went on is the one the mic heard, realBeepLag after the copy (the two usually
    // overlap and are found as one tone starting at whichever came first). Time from that one.
    // If the mic never heard it, the copy is all there is, and the result says so.
    val beepStart = found + max(realBeepLag ?: 0.0, 0.0)
    val from = max(beep?.second ?: 0.0, beepStart + 0.45) + 0.05
    val shots = findShots(x, sr, from, sensitivity).map { it - beepStart }
    return StageResult(beepStart, realBeepLag != null, shots)
  }

  /**
   * The start beep: a steady, pure tone above the background ([isBeep]). Returns (start, end) in
   * seconds.
   * With [hint], only tones from 2 s before to 1.5 s after it count, they must be within
   * [HINT_HZ_TOLERANCE] of our 2 kHz, and the closest one is taken. The window reaches further back
   * than forward because the hint runs late: the mic takes a moment to start after the clip does.
   *
   * Without a hint (the RO's timer gave the start), any pitch above 1 kHz counts. The RO stands
   * right behind the shooter, so their timer is the loudest beep in the clip; only beeps at least
   * [LOUD_SHARE] as loud as the loudest count, which skips a quieter timer in the next bay. Of
   * those, the last one before the first shot is taken: that is the start beep even if the timer
   * went off earlier (a false start) or beeps again later on (a timer's review beeps, say).
   */
  fun findBeep(x: FloatArray, sr: Int, hint: Double? = null, beepHz: Double = BEEP_HZ): Pair<Double, Double>? {
    val fr = (sr * 0.01).roundToInt()
    val n = x.size / fr
    if (n < MIN_TONE_FRAMES) return null
    val rms = FloatArray(n)
    val pk = FloatArray(n)
    for (f in 0 until n) {
      var s2 = 0.0
      var p = 0f
      for (i in f * fr until (f + 1) * fr) {
        val a = abs(x[i])
        s2 += a * a
        if (a > p) p = a
      }
      rms[f] = sqrt(s2 / fr).toFloat()
      pk[f] = p
    }
    val sorted = rms.sortedArray()
    val noise = sorted[(n * 0.5).toInt()].takeIf { it > 0f } ?: 1e-4f
    fun tone(f: Int) = isToneFrame(rms[f], pk[f], noise)
    val lo = if (hint == null) 0 else max(0, ((hint - HINT_BEFORE_S) * 100).toInt())
    val hi = if (hint == null) n else min(n, ((hint + HINT_AFTER_S) * 100).toInt())
    var best: Pair<Double, Double>? = null
    var bestErr = Double.MAX_VALUE
    // Without a hint: every beep found and how loud it was.
    val heard = ArrayList<Pair<Pair<Double, Double>, Float>>()
    var f = lo
    // The window can open part-way through a tone. Back up to where that tone starts, or the beep
    // would be timed late and every shot time would come out short.
    if (f < hi && tone(f)) while (f > 0 && tone(f - 1)) f--
    while (f < hi) {
      if (!tone(f)) {
        f++
        continue
      }
      var e = f
      var miss = 0
      while (e + 1 < n && (tone(e + 1) || (miss++ < 1 && e + 2 < n && tone(e + 2)))) {
        e++
        if (tone(e)) miss = 0
      }
      if (e - f + 1 >= MIN_TONE_FRAMES) {
        val mid = (f + e) / 2 * fr
        if (isBeep(x, sr, mid, e - f + 1)) {
          val span = f * fr / sr.toDouble() to (e + 1) * fr / sr.toDouble()
          if (hint == null) {
            var level = 0f
            for (k in f..e) level += rms[k]
            heard += span to level / (e - f + 1)
            f = e + 1
            continue
          }
          val err = abs(peakHz(x, sr, mid) - beepHz)
          // Another bay's timer has its own pitch. Without this, it would be taken for ours
          // whenever the glasses' echo cancelling removed our beep.
          if (err <= HINT_HZ_TOLERANCE && err < bestErr) {
            bestErr = err
            best = span
          }
        }
      }
      f = e + 1
    }
    if (hint == null) {
      val loudest = heard.maxOfOrNull { it.second } ?: return null
      val loud = heard.filter { it.second >= loudest * LOUD_SHARE }.map { it.first }
      // The start beep is the last loud beep before the shooting begins. Taking the first one
      // would time the stage from a false start, or from the RO trying the timer beforehand.
      val firstShot = findShots(x, sr, loud.first().second).firstOrNull() ?: return loud.first()
      return loud.last { it.first < firstShot }
    }
    return best
  }

  /**
   * Shot start times (seconds into the clip) after [from]. The checks, as in Shot Timer:
   *  1. Onset: the level jumps 3x over the previous 30 ms and peaks 5x or more within 45 ms
   *     (3x if the peak is clipped).
   *  2. Not a tone: a beep packs its energy into one pitch; a shot spreads it out.
   *  3. Fades like a bang 40-100 ms after its peak. How far it must fade adapts to the clip's
   *     loudest bang, so echoey indoor bays still work.
   *  4. Loud like your own shots, which keeps shots from other bays out ([sensitivity] 1..10).
   */
  fun findShots(x: FloatArray, sr: Int, from: Double, sensitivity: Int = 5, lockMs: Int = 80): List<Double> {
    val fr = max(1, (sr / 1000.0).roundToInt())
    val n = x.size / fr
    val pk = FloatArray(n)
    for (f in 0 until n) {
      var p = 0f
      for (i in f * fr until (f + 1) * fr) {
        val a = abs(x[i])
        if (a > p) p = a
      }
      pk[f] = p
    }
    fun avg(a: Int, b: Int): Float {
      var s = 0f
      var c = 0
      for (f in max(0, a) until min(n, b)) {
        s += pk[f]
        c++
      }
      return if (c > 0) s / c else 0f
    }

    data class Cand(val t: Double, val e: Double, val dec: Float)
    val cands = ArrayList<Cand>()
    var last = -1_000_000_000
    val lock = min(lockMs, 80) // fast pairs can be 0.10 s apart
    var f = max(30, floor(from * 1000).toInt())
    while (f < n - 150) {
      if (f - last < lock) {
        f++
        continue
      }
      val before = avg(f - 30, f - 2) // recent level; right after a shot this is its fading echo
      if (pk[f] < 0.02f || pk[f] < before * 3) {
        f++
        continue
      }
      var p = 0f
      var at = f
      for (j in f until min(n, f + 45)) if (pk[j] > p) {
        p = pk[j]
        at = j
      }
      val rise = if (p >= CLIP) 3f else 5f
      if (p < before * rise) {
        f++
        continue
      }
      // The shot starts where the main bang begins, not at any faint sound just before it.
      var on = f
      while (on < at && pk[on] < p * 0.3f) on++
      if (peakinessAt(x, sr, at * fr) > 0.8) {
        f++
        continue
      }
      // Fade: any 20 ms stretch 40-100 ms after the peak is quiet, so a quick follow-up shot
      // doesn't hide it.
      val dec = min(avg(at + 40, at + 60), min(avg(at + 60, at + 80), avg(at + 80, at + 100))) / p
      if (dec > 1f) { // not a bang at all (e.g. a faint click just before a louder sound)
        f++
        continue
      }
      last = on
      val i0 = on * fr
      val i1 = min(x.size, i0 + (sr * 0.03).roundToInt())
      var e2 = 0.0
      for (i in i0 until i1) e2 += x[i].toDouble() * x[i]
      cands += Cand(on * fr / sr.toDouble(), sqrt(e2 / max(1, i1 - i0)), dec)
      f++
    }
    if (cands.isEmpty()) return emptyList()
    val sharp = cands.filter { it.dec < 0.5f }
    val ref = (sharp.ifEmpty { cands }).maxBy { it.e }
    val decMax = min(0.8f, max(0.5f, ref.dec * 1.5f))
    val fading = cands.filter { it.dec <= decMax }
    if (fading.isEmpty()) return emptyList()
    val top = fading.maxOf { it.e }
    val rel = 0.85 - 0.05 * (sensitivity.coerceIn(1, 10) - 1)
    return fading.filter { it.e >= top * rel }.map { it.t }
  }

  /**
   * A 10 ms frame that could be part of a beep: louder than the background and steady (its peak is
   * under 3x its RMS, as for a sine; a bang's is far higher).
   *
   * The floor is low because the glasses' mic is quiet and gated: between sounds it sends digital
   * silence, and an RO's timer a metre behind came through at an RMS of only 0.005-0.02.
   */
  fun isToneFrame(rms: Float, peak: Float, noise: Float): Boolean =
      rms > max(noise * 5, MIN_TONE_RMS) && peak / rms < 3

  /**
   * Whether a run of [frames] tone frames around sample [i] is a timer beep: a high, pure pitch
   * (voices are lower and richer). The glasses' noise suppression cuts a steady tone down within
   * about 100 ms, so a beep can be as short as [MIN_TONE_FRAMES]; a short one has to be very pure.
   */
  fun isBeep(x: FloatArray, sr: Int, i: Int, frames: Int): Boolean =
      peakHz(x, sr, i) > 1000 &&
          peakinessAt(x, sr, i) > (if (frames >= LONG_TONE_FRAMES) 0.4 else SHORT_TONE_PURITY)

  /** Shortest beep, in 10 ms frames. */
  const val MIN_TONE_FRAMES = 6

  /** A beep this long (in frames) only needs to be fairly pure; shorter ones must be very pure. */
  const val LONG_TONE_FRAMES = 12
  private const val SHORT_TONE_PURITY = 0.7
  private const val MIN_TONE_RMS = 0.002f

  private const val HINT_BEFORE_S = 2.0
  private const val HINT_AFTER_S = 1.5

  /** Without a hint, how loud a beep must be next to the loudest one to be the start beep. */
  private const val LOUD_SHARE = 0.4f

  /** With a hint, how far a tone's pitch may be from our beep's and still count as our beep. */
  const val HINT_HZ_TOLERANCE = 400.0

  /** A peak this close to full scale is treated as clipped. */
  private const val CLIP = 0.95f

  // In-place radix-2 FFT.
  private fun fft(re: DoubleArray, im: DoubleArray) {
    val n = re.size
    var j = 0
    for (i in 1 until n) {
      var bit = n shr 1
      while (j and bit != 0) {
        j = j xor bit
        bit = bit shr 1
      }
      j = j xor bit
      if (i < j) {
        var t = re[i]; re[i] = re[j]; re[j] = t
        t = im[i]; im[i] = im[j]; im[j] = t
      }
    }
    var len = 2
    while (len <= n) {
      val ang = -2 * PI / len
      val wr = cos(ang)
      val wi = kotlin.math.sin(ang)
      var i = 0
      while (i < n) {
        var cr = 1.0
        var ci = 0.0
        for (k in 0 until len / 2) {
          val a = i + k
          val b = a + len / 2
          val tr = re[b] * cr - im[b] * ci
          val ti = re[b] * ci + im[b] * cr
          re[b] = re[a] - tr
          im[b] = im[a] - ti
          re[a] += tr
          im[a] += ti
          val nr = cr * wr - ci * wi
          ci = cr * wi + ci * wr
          cr = nr
        }
        i += len
      }
      len = len shl 1
    }
  }

  private fun spectrum(x: FloatArray, start: Int): Pair<DoubleArray, DoubleArray> {
    val nn = 1024
    val re = DoubleArray(nn)
    val im = DoubleArray(nn)
    for (k in 0 until nn) {
      val idx = start + k
      val v = if (idx in x.indices) x[idx].toDouble() else 0.0
      re[k] = v * (0.5 - 0.5 * cos(2 * PI * k / (nn - 1)))
    }
    fft(re, im)
    return re to im
  }

  /** The loudest pitch around index [i], in Hz. */
  fun peakHz(x: FloatArray, sr: Int, i: Int): Double {
    val (re, im) = spectrum(x, i - 512)
    var best = 1
    var bp = 0.0
    for (k in 1 until 512) {
      val p = re[k] * re[k] + im[k] * im[k]
      if (p > bp) {
        bp = p
        best = k
      }
    }
    return best * sr / 1024.0
  }

  /**
   * Share of the sound's energy in its single strongest pitch (+-2 bins), 300 Hz to 10 kHz. A beep
   * puts most of its energy there; a gunshot spreads it everywhere.
   */
  fun peakinessAt(x: FloatArray, sr: Int, i: Int): Double {
    val nn = 1024
    val (re, im) = spectrum(x, i - 64)
    val lo = ceil(300.0 * nn / sr).toInt()
    val hi = min(nn / 2 - 1, floor(10_000.0 * nn / sr).toInt())
    val pw = DoubleArray(nn / 2)
    var tot = 0.0
    var best = lo
    var bp = 0.0
    for (k in lo..hi) {
      pw[k] = re[k] * re[k] + im[k] * im[k]
      tot += pw[k]
      if (pw[k] > bp) {
        bp = pw[k]
        best = k
      }
    }
    var near = 0.0
    for (k in max(lo, best - 2)..min(hi, best + 2)) near += pw[k]
    return if (tot > 0) near / tot else 1.0
  }

}
