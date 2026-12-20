// StageAnalyzer - reads a saved stage clip's sound and times the stage
//
// Decodes the clip's audio track to mono samples, runs ShotDetector on it, and writes a text
// summary next to the clip in Documents/StageCam.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object StageAnalyzer {
  private const val TAG = "StageCam:Analyzer"
  private const val FOLDER = "StageCam"
  private const val MAX_STAGE_S = 300.0

  /** Mono samples and their rate, or null if the clip has no sound. */
  class Sound(val samples: FloatArray, val sampleRate: Int)

  /**
   * Times the stage in [clip]. [beepHint] is where the app played its beep, in seconds of sound;
   * with the RO's timer there is none, and [heardLive] is where the beep was heard as it recorded
   * (null if it wasn't). [heardLive] only decides how much of the clip is read. [beepMixedIn] and
   * [realBeepLag] are as in [ShotDetector.analyze].
   */
  suspend fun analyze(
      context: Context,
      clip: Uri,
      beepHint: Double?,
      heardLive: Double? = null,
      beepMixedIn: Boolean = false,
      realBeepLag: Double? = null,
  ): StageResult? =
      withContext(Dispatchers.Default) {
        val sound =
            try {
              // A stage is over well within MAX_STAGE_S of the beep. Reading only that much keeps a
              // clip that was left recording from running the app out of memory.
              decode(context, clip, maxSeconds = (beepHint ?: heardLive ?: 0.0) + MAX_STAGE_S)
            } catch (e: Exception) {
              Log.w(TAG, "Couldn't read the clip's sound", e)
              null
            } catch (e: OutOfMemoryError) {
              Log.w(TAG, "Not enough memory to read the clip's sound", e)
              null
            } ?: return@withContext null
        ShotDetector.analyze(
            sound.samples,
            sound.sampleRate,
            beepHint,
            beepMixedIn = beepMixedIn,
            realBeepLag = realBeepLag,
        )
      }

  /** Decodes the clip's sound, stopping after [maxSeconds] of it. */
  fun decode(context: Context, uri: Uri, maxSeconds: Double = Double.MAX_VALUE): Sound? {
    val extractor = MediaExtractor()
    try {
      extractor.setDataSource(context, uri, null)
      val track =
          (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
          } ?: return null
      extractor.selectTrack(track)
      val format = extractor.getTrackFormat(track)
      val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      codec.configure(format, null, null, 0)
      codec.start()
      var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      // Sized to the sound that will be read, so a long clip doesn't grow the array by doubling
      // and briefly need three times the memory.
      val trackSeconds =
          if (format.containsKey(MediaFormat.KEY_DURATION)) {
            format.getLong(MediaFormat.KEY_DURATION) / 1e6
          } else {
            60.0
          }
      val readSeconds = minOf(trackSeconds, maxSeconds, 3600.0) + 1
      var out = FloatArray((readSeconds * rate).toInt())
      var n = 0
      val info = MediaCodec.BufferInfo()
      var inputDone = false
      try {
        while (true) {
          if (!inputDone) {
            val inIdx = codec.dequeueInputBuffer(10_000)
            if (inIdx >= 0) {
              val buf = codec.getInputBuffer(inIdx)!!
              val size = extractor.readSampleData(buf, 0)
              if (size < 0) {
                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputDone = true
              } else {
                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                extractor.advance()
              }
            }
          }
          val outIdx = codec.dequeueOutputBuffer(info, 10_000)
          when {
            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
              rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
              channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }
            outIdx >= 0 -> {
              val buf = codec.getOutputBuffer(outIdx)!!
              buf.position(info.offset)
              buf.limit(info.offset + info.size)
              val shorts = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
              val frames = shorts.remaining() / channels
              if (n + frames > out.size) out = out.copyOf(maxOf(out.size * 2, n + frames))
              for (i in 0 until frames) {
                var s = 0f
                for (c in 0 until channels) s += shorts.get(i * channels + c)
                out[n++] = s / channels / 32768f
              }
              codec.releaseOutputBuffer(outIdx, false)
              if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
              if (n >= maxSeconds * rate) break
            }
          }
        }
      } finally {
        codec.stop()
        codec.release()
      }
      return if (n == 0) null else Sound(out.copyOf(n), rate)
    } finally {
      extractor.release()
    }
  }

  /** Saves the summary as Documents/StageCam/<name>.txt. */
  suspend fun saveSummary(
      context: Context,
      name: String,
      result: StageResult,
      extra: String? = null,
  ): Uri? =
      withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
              put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.txt")
              put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
              put(
                  MediaStore.MediaColumns.RELATIVE_PATH,
                  "${Environment.DIRECTORY_DOCUMENTS}/$FOLDER",
              )
            }
        try {
          val target =
              resolver.insert(MediaStore.Files.getContentUri("external"), values)
                  ?: return@withContext null
          val text = result.summary(name) + (extra?.let { "\n$it\n" } ?: "")
          resolver.openOutputStream(target)?.use { it.write(text.toByteArray()) }
          target
        } catch (e: Exception) {
          Log.w(TAG, "Couldn't save the stage summary", e)
          null
        }
      }
}
