// StageTimer - USPSA-style start signal played through the glasses' speakers
//
// Sequence: "Shooter ready" -> pause -> "Standby" -> random delay -> beep.
// With the voice prompt turned off it is just: random delay -> beep. The delay range and the beep's
// volume are the user's settings.
// Audio follows Android's current output route. With the glasses connected over Bluetooth and the
// glasses mic recording (call-style HFP route), we use voice-communication attributes so the
// prompts go to the glasses instead of the phone speaker.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class StageTimer(context: Context) {

  companion object {
    private const val TAG = "StageCam:StageTimer"
    private const val SAMPLE_RATE = 16_000
    // 2 kHz survives the narrowband Bluetooth call route the glasses mic uses.
    private const val BEEP_HZ = 2_000.0
    private const val BEEP_MS = 400
  }

  private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
  private val ttsReady = CompletableDeferred<Boolean>()

  private val tts: TextToSpeech =
      TextToSpeech(context.applicationContext) { status ->
        ttsReady.complete(status == TextToSpeech.SUCCESS)
      }

  init {
    tts.setOnUtteranceProgressListener(
        object : UtteranceProgressListener() {
          override fun onStart(utteranceId: String?) = Unit

          override fun onDone(utteranceId: String?) {
            utteranceId?.let { pending.remove(it)?.complete(Unit) }
          }

          @Deprecated("Deprecated in Java")
          override fun onError(utteranceId: String?) {
            utteranceId?.let { pending.remove(it)?.complete(Unit) }
          }
        },
    )
  }

  private fun attributes(callRoute: Boolean): AudioAttributes =
      AudioAttributes.Builder()
          .setUsage(
              if (callRoute) AudioAttributes.USAGE_VOICE_COMMUNICATION
              else AudioAttributes.USAGE_MEDIA,
          )
          .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
          .build()

  /**
   * Runs the full start sequence. Returns the [SystemClock.elapsedRealtime] of the beep, or null if
   * cancelled. [callRoute] should be true while the glasses mic is recording. With [voicePrompt]
   * off, the spoken "Shooter ready" / "Standby" is skipped and only the random delay and beep play.
   */
  suspend fun runStartSequence(
      callRoute: Boolean,
      voicePrompt: Boolean = true,
      minDelayMs: Long = 1_000L,
      maxDelayMs: Long = 4_000L,
      volume: Float = 1f,
      onBeep: () -> Unit = {},
  ): Long {
    if (voicePrompt) {
      speak("Shooter ready", callRoute)
      delay(1_500L)
      speak("Standby", callRoute)
    }
    delay(Random.nextLong(minDelayMs, maxOf(minDelayMs, maxDelayMs) + 1))
    val beepAt = SystemClock.elapsedRealtime()
    onBeep()
    beep(callRoute, volume)
    return beepAt
  }

  suspend fun speak(text: String, callRoute: Boolean) {
    val ok = withTimeoutOrNull(3_000L) { ttsReady.await() } ?: false
    if (!ok) {
      Log.w(TAG, "Text-to-speech unavailable; skipping \"$text\"")
      return
    }
    val id = UUID.randomUUID().toString()
    val done = CompletableDeferred<Unit>()
    pending[id] = done
    tts.setAudioAttributes(attributes(callRoute))
    tts.setLanguage(Locale.US)
    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    withTimeoutOrNull(5_000L) { done.await() }
    pending.remove(id)
  }

  /** Plays the start beep. [volume] is 0..1 of full scale. */
  suspend fun beep(callRoute: Boolean, volume: Float = 1f) =
      withContext(Dispatchers.Default) {
        val samples = SAMPLE_RATE * BEEP_MS / 1000
        val pcm = ShortArray(samples)
        val fade = SAMPLE_RATE / 100 // 10 ms fade in/out to avoid clicks
        val level = 0.9 * volume.coerceIn(0f, 1f)
        for (i in 0 until samples) {
          val env =
              when {
                i < fade -> i / fade.toDouble()
                i > samples - fade -> (samples - i) / fade.toDouble()
                else -> 1.0
              }
          pcm[i] = (sin(2 * PI * BEEP_HZ * i / SAMPLE_RATE) * env * Short.MAX_VALUE * level).toInt().toShort()
        }
        val track =
            AudioTrack.Builder()
                .setAudioAttributes(attributes(callRoute))
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples * 2)
                .build()
        try {
          track.write(pcm, 0, samples)
          track.play()
          delay(BEEP_MS + 100L)
        } finally {
          track.release()
        }
      }

  fun stop() {
    tts.stop()
  }

  fun shutdown() {
    tts.stop()
    tts.shutdown()
  }
}
