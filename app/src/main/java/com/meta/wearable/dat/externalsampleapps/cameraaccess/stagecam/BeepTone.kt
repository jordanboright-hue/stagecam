// BeepTone - the app's start beep as samples, and a mixer that writes it into recorded sound
//
// The glasses' echo cancelling can strip the app's own beep out of what their mic records, so the
// saved stage video would start silently. ToneMixer adds the beep straight into the clip's sound at
// the moment it was played, so the video always has it and the timing reads it from there.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import kotlin.math.PI
import kotlin.math.roundToLong
import kotlin.math.sin

object BeepTone {
  /** 2 kHz survives the narrowband Bluetooth call route the glasses mic uses. */
  const val HZ = 2_000.0
  const val MS = 400

  /** How loud the beep is mixed into a clip: half of full scale, under the level of a shot. */
  const val CLIP_LEVEL = 0.5f

  /** The beep as 16-bit mono samples, [level] 0..1 of full scale, with 10 ms fades. */
  fun make(sampleRate: Int, level: Float): ShortArray {
    val samples = sampleRate * MS / 1000
    val pcm = ShortArray(samples)
    val fade = sampleRate / 100
    val amp = level.coerceIn(0f, 1f) * Short.MAX_VALUE
    for (i in 0 until samples) {
      val env =
          when {
            i < fade -> i / fade.toDouble()
            i > samples - fade -> (samples - i) / fade.toDouble()
            else -> 1.0
          }
      pcm[i] = (sin(2 * PI * HZ * i / sampleRate) * env * amp).toInt().toShort()
    }
    return pcm
  }
}

/**
 * Mixes a tone into a stream of 16-bit little-endian mono PCM as it goes by. [process] runs on the
 * mic thread for every chunk; [schedule] can be called from any thread.
 */
class ToneMixer(private val sampleRate: Int) {
  private val lock = Any()
  private var position = 0L // samples seen since reset()
  private var tone: ShortArray? = null
  private var toneStart = 0L

  fun reset() =
      synchronized(lock) {
        position = 0L
        tone = null
      }

  /**
   * Mixes [samples] in starting [leadS] seconds after the sound seen so far. Returns where it
   * starts, in seconds from the beginning of the sound.
   */
  fun schedule(samples: ShortArray, leadS: Double): Double =
      synchronized(lock) {
        toneStart = position + (leadS * sampleRate).roundToLong().coerceAtLeast(0L)
        tone = samples
        toneStart.toDouble() / sampleRate
      }

  /** Adds any scheduled tone into [data] in place, clipping at full scale. */
  fun process(data: ByteArray, offset: Int, size: Int) =
      synchronized(lock) {
        val count = size / 2
        val t = tone
        if (t != null) {
          val from = maxOf(toneStart, position)
          val to = minOf(toneStart + t.size, position + count)
          for (s in from until to) {
            val i = offset + ((s - position) * 2).toInt()
            val mic = (data[i].toInt() and 0xFF) or (data[i + 1].toInt() shl 8)
            val mixed = (mic + t[(s - toneStart).toInt()]).coerceIn(-32768, 32767)
            data[i] = mixed.toByte()
            data[i + 1] = (mixed shr 8).toByte()
          }
          if (position + count >= toneStart + t.size) tone = null
        }
        position += count
      }
}
