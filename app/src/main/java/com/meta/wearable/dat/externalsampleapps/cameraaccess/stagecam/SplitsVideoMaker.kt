// SplitsVideoMaker - makes a copy of a stage clip with the timer and splits drawn on it
//
// Uses Media3 Transformer to re-encode the clip with a bitmap overlay in the bottom-left corner
// (SplitTimeline decides what it shows at each frame). The sound is copied as is. The copy is
// saved next to the original as Movies/StageCam/<name>_splits.mp4; the original isn't touched.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Effect
import androidx.media3.common.MimeTypes
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope

@OptIn(UnstableApi::class)
object SplitsVideoMaker {
  private const val TAG = "StageCam:SplitsVideo"
  // 8 Mbps: well above what the glasses stream at (well under 1 Mbps), so the overlay copy keeps
  // the original's detail.
  private const val SPLITS_VIDEO_BITRATE = 8_000_000

  /**
   * Makes the splits copy of [clip] and saves it to the gallery as "<name>_splits.mp4".
   *
   * @param onProgress 0..100 while it works (called on the main thread)
   * @return the saved video, or null if it failed
   */
  suspend fun make(
      context: Context,
      clip: Uri,
      name: String,
      result: StageResult,
      onProgress: (Int) -> Unit = {},
  ): Uri? {
    val app = context.applicationContext
    val temp = File(app.cacheDir, "${name}_splits.mp4")
    temp.delete()
    val ok =
        try {
          export(app, clip, temp, SplitsOverlay(SplitTimeline(result)), onProgress)
        } catch (e: Exception) {
          Log.e(TAG, "Couldn't make the splits video", e)
          false
        }
    if (!ok) {
      temp.delete()
      return null
    }
    val saved = GallerySaver.saveVideo(app, Uri.fromFile(temp), "${name}_splits")
    withContext(Dispatchers.IO) { temp.delete() }
    return saved
  }

  private suspend fun export(
      context: Context,
      clip: Uri,
      out: File,
      overlay: BitmapOverlay,
      onProgress: (Int) -> Unit,
  ): Boolean =
      // Transformer must be built and driven from a thread with a Looper.
      withContext(Dispatchers.Main) {
        coroutineScope {
          var transformer: Transformer? = null
          val progress =
              launch {
                val holder = ProgressHolder()
                while (isActive) {
                  val t = transformer
                  if (t != null && t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress)
                  }
                  delay(250)
                }
              }
          val ok =
              suspendCancellableCoroutine { cont ->
                val listener =
                    object : Transformer.Listener {
                      override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(true)
                      }

                      override fun onError(
                          composition: Composition,
                          exportResult: ExportResult,
                          exportException: ExportException,
                      ) {
                        Log.e(TAG, "Export failed", exportException)
                        if (cont.isActive) cont.resume(false)
                      }
                    }
                val t =
                    Transformer.Builder(context)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        // The clip is already compressed once by the glasses. Re-encode at a
                        // generous bitrate so the copy doesn't lose more detail (the default picks
                        // a low rate from the frame size).
                        .setEncoderFactory(
                            DefaultEncoderFactory.Builder(context)
                                .setRequestedVideoEncoderSettings(
                                    VideoEncoderSettings.Builder()
                                        .setBitrate(SPLITS_VIDEO_BITRATE)
                                        .build()
                                )
                                .build()
                        )
                        .addListener(listener)
                        .build()
                transformer = t
                val item =
                    EditedMediaItem.Builder(MediaItem.fromUri(clip))
                        .setEffects(
                            Effects(listOf(), listOf<Effect>(OverlayEffect(listOf<TextureOverlay>(overlay))))
                        )
                        .build()
                cont.invokeOnCancellation { t.cancel() }
                t.start(item, out.absolutePath)
              }
          progress.cancel()
          if (ok) onProgress(100)
          ok
        }
      }
}

/**
 * Draws the box: big timer, shot count, the newest split flashing in, then older splits. Sized to
 * the video so it looks the same on any resolution.
 */
@OptIn(UnstableApi::class)
private class SplitsOverlay(private val timeline: SplitTimeline) : BitmapOverlay() {
  private val yellow = Color.rgb(0xFF, 0xCF, 0x1A)
  private val green = Color.rgb(0x5D, 0xE0, 0x8A)
  private var unit = 7f // pixels per 1% of the video's short side; set in configure()
  private var lastFrame: OverlayFrame? = null
  private var lastBitmap: Bitmap? = null

  private val settings =
      StaticOverlaySettings.Builder()
          // Bottom-left corner of the box sits a little in from the video's bottom-left corner.
          .setOverlayFrameAnchor(-1f, -1f)
          .setBackgroundFrameAnchor(-0.94f, -0.94f)
          .build()

  private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(0xB4, 0x10, 0x12, 0x16) }
  private val big =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = yellow
      }
  private val label =
      Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        color = Color.WHITE
      }
  private val mono =
      Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }

  override fun configure(videoSize: Size) {
    super.configure(videoSize)
    unit = max(2f, minOf(videoSize.width, videoSize.height) / 100f)
  }

  override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

  override fun getBitmap(presentationTimeUs: Long): Bitmap {
    val frame = timeline.at(presentationTimeUs / 1_000_000.0)
    lastBitmap?.let { if (frame == lastFrame) return it }
    // A new Bitmap each time the box changes: the overlay only re-uploads when the object changes.
    val bitmap = draw(frame)
    lastFrame = frame
    lastBitmap = bitmap
    return bitmap
  }

  private fun draw(f: OverlayFrame): Bitmap {
    val u = unit
    val pad = 3f * u
    big.textSize = 12f * u
    label.textSize = 4.2f * u
    val lineH = 5.6f * u

    // Lines under the timer: shot count, then the newest split (or the summary), then older splits.
    val lines = mutableListOf<Pair<String, Paint>>()
    val shotsText = if (f.shots == 1) "1 SHOT" else "${f.shots} SHOTS"
    lines += shotsText to label.withColor(Color.WHITE)
    when {
      f.finished && f.summary != null -> lines += f.summary.substringAfter("  ") to mono.sized(4.2f * u, yellow)
      f.newSplit != null -> lines += "+${f.newSplit}" to mono.sized(5.2f * u, green, bold = true)
      else -> lines += "" to label
    }
    f.recentSplits.take(SplitTimeline.HISTORY).forEach { lines += " ${it}" to mono.sized(4.2f * u, Color.LTGRAY) }
    // Keep the box the same height through the stage so it doesn't jump.
    while (lines.size < 2 + SplitTimeline.HISTORY) lines += "" to label

    val timerW = big.measureText("00.00")
    val textW = lines.maxOf { (s, p) -> p.measureText(s) }
    val w = (pad * 2 + max(timerW, textW)).roundToInt()
    val h = (pad * 2 + 12f * u + lines.size * lineH).roundToInt()
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bitmap)
    c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 2.5f * u, 2.5f * u, box)
    var y = pad + 10.5f * u
    c.drawText(f.timer, pad, y, big)
    y += 1.5f * u
    for ((s, p) in lines) {
      y += lineH
      if (s.isNotEmpty()) c.drawText(s, pad, y, p)
    }
    return bitmap
  }

  private fun Paint.withColor(c: Int) = Paint(this).apply { color = c }

  private fun Paint.sized(size: Float, c: Int, bold: Boolean = false) =
      Paint(this).apply {
        textSize = size
        color = c
        if (bold) typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
      }
}
