// ClipVideoStats - what the glasses actually sent for one recording.
//
// The saved clip is the glasses' live stream copied as is (no re-encode), so its quality is
// whatever the glasses chose to send. The SDK lowers the resolution, and then the frame rate, when
// the wireless link is short of bandwidth. These numbers go into the stage's text file so a blurry
// clip can be traced to the resolution and bitrate the glasses really delivered.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stream

import java.util.Locale

class ClipVideoStats {
  private var frames = 0
  private var bytes = 0L
  private var firstPtsUs = -1L
  private var lastPtsUs = -1L
  // Each resolution seen, in order, with how many frames came at it.
  private val sizes = LinkedHashMap<Pair<Int, Int>, Int>()

  fun add(sizeBytes: Int, ptsUs: Long, width: Int, height: Int) {
    frames++
    bytes += sizeBytes
    if (firstPtsUs < 0) firstPtsUs = ptsUs
    lastPtsUs = ptsUs
    if (width > 0 && height > 0) {
      val key = width to height
      sizes[key] = (sizes[key] ?: 0) + 1
    }
  }

  val frameCount: Int
    get() = frames

  /** Seconds from the first frame to the last, plus one frame. */
  val durationS: Double
    get() {
      if (frames < 2 || lastPtsUs <= firstPtsUs) return 0.0
      val span = (lastPtsUs - firstPtsUs) / 1e6
      return span + span / (frames - 1)
    }

  val fps: Double
    get() = if (durationS > 0) frames / durationS else 0.0

  val kbps: Double
    get() = if (durationS > 0) bytes * 8 / durationS / 1000 else 0.0

  /** The resolution most frames came at, as "720x1280", or null with no frames. */
  val mainSize: String?
    get() = sizes.maxByOrNull { it.value }?.key?.let { "${it.first}x${it.second}" }

  /** One line for the stage's text file. */
  fun summary(): String {
    if (frames == 0) return "Video: no frames"
    val size =
        if (sizes.size <= 1) mainSize ?: "?"
        else sizes.entries.joinToString(", ") { "${it.key.first}x${it.key.second} (${it.value} frames)" }
    return String.format(Locale.US, "Video from glasses: %s, %.0f fps, %.0f kbps", size, fps, kbps)
  }
}
