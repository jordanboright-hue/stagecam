// SplitTimeline - what the splits overlay shows at each moment of a stage clip
//
// Pure Kotlin with no Android calls, so it runs in JVM unit tests. SplitsVideoMaker draws it.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

/** The overlay at one moment of the clip. */
data class OverlayFrame(
    /** Big timer text: 0.00 before the beep, running after it, frozen on the total at the end. */
    val timer: String,
    /** Shots fired so far. */
    val shots: Int,
    /** The newest split, while it's fresh (null for the first shot or once it has faded). */
    val newSplit: String?,
    /** The splits before the newest, newest first, up to [SplitTimeline.HISTORY]. */
    val recentSplits: List<String>,
    /** True once the last shot is in: the box shows the final summary. */
    val finished: Boolean,
    /** Final summary line, e.g. "8 shots  First 1.42  Best 0.21" (only when [finished]). */
    val summary: String? = null,
)

class SplitTimeline(private val result: StageResult) {
  companion object {
    /** How long a new split stays highlighted, in seconds. */
    const val FLASH_S = 1.0

    /** Older splits listed under the newest one. */
    const val HISTORY = 3

    /** After the last shot, wait this long before freezing on the final summary. */
    const val FINISH_DELAY_S = 0.6
  }

  private val beep = result.beepAt
  private val shots = result.shots

  /** The overlay at [clipSeconds] from the start of the clip. */
  fun at(clipSeconds: Double): OverlayFrame {
    if (beep == null) return OverlayFrame("–", 0, null, emptyList(), finished = false)
    val t = clipSeconds - beep
    if (t < 0) return OverlayFrame(StageResult.fmt(0.0), 0, null, emptyList(), finished = false)
    val total = result.total
    if (total != null && t >= total + FINISH_DELAY_S) {
      val summary = buildString {
        append(if (shots.size == 1) "1 shot" else "${shots.size} shots")
        append("  First ${StageResult.fmt(result.firstShot)}")
        result.bestSplit?.let { append("  Best ${StageResult.fmt(it)}") }
      }
      return OverlayFrame(
          StageResult.fmt(total),
          shots.size,
          null,
          splitsBefore(shots.size).take(HISTORY + 1),
          finished = true,
          summary = summary,
      )
    }
    val fired = shots.count { it <= t }
    // While the last shot is still ringing, keep the timer on the last shot's time once it lands,
    // so the box doesn't keep counting past it for FINISH_DELAY_S.
    val shown = if (total != null && fired == shots.size && shots.isNotEmpty()) total else t
    val splits = splitsBefore(fired)
    val fresh = fired >= 2 && t - shots[fired - 1] < FLASH_S
    return OverlayFrame(
        timer = StageResult.fmt(shown),
        shots = fired,
        newSplit = if (fresh) splits.first() else null,
        recentSplits = (if (fresh) splits.drop(1) else splits).take(HISTORY),
        finished = false,
    )
  }

  /** Splits for the first [fired] shots, newest first. */
  private fun splitsBefore(fired: Int): List<String> =
      (fired - 1 downTo 1).map { StageResult.fmt(shots[it] - shots[it - 1]) }
}
