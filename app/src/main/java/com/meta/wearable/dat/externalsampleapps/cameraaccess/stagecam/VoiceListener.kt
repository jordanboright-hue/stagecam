// VoiceListener - hears StageCam's voice commands in the glasses mic
//
// Fed the same glasses-mic sound the clips record (AudioInputHandler's monitor), so there is only
// ever one mic open. Recognition runs offline with Vosk's small English model, held to the short
// phrase list in VoiceCommands, on its own thread so the mic thread never waits on it.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService

class VoiceListener(
    context: Context,
    private val sampleRate: Int,
    /** Called on the main thread with each command heard. */
    private val onCommand: (VoiceCommand) -> Unit,
    /** Called on the main thread if the speech model can't be loaded. */
    private val onError: (String) -> Unit,
) {
  private val context = context.applicationContext
  private val main = Handler(Looper.getMainLooper())

  // About 4 s of mic buffers. If recognition falls behind, the newest sound is dropped rather
  // than holding up the mic thread.
  private val queue = ArrayBlockingQueue<ByteArray>(100)
  // One flag per listening run, so a quick stop-and-start can't leave the old thread running.
  @Volatile private var alive: AtomicBoolean? = null
  private var thread: Thread? = null

  @Synchronized
  fun start() {
    if (alive?.get() == true) return
    val flag = AtomicBoolean(true)
    alive = flag
    queue.clear()
    thread = Thread({ run(flag) }, "StageCam-voice").also { it.start() }
  }

  @Synchronized
  fun stop() {
    alive?.set(false)
    alive = null
    thread?.interrupt()
    thread = null
    queue.clear()
  }

  /** 16-bit mono PCM from the glasses mic, on the mic thread. */
  fun feed(data: ByteArray, offset: Int, size: Int) {
    if (alive?.get() != true || size <= 0) return
    queue.offer(data.copyOfRange(offset, offset + size))
  }

  private fun run(running: AtomicBoolean) {
    val model =
        try {
          loadModel(context)
        } catch (e: Throwable) {
          Log.e(TAG, "Couldn't load the speech model", e)
          running.set(false)
          main.post { onError("Voice commands couldn't start: the speech model didn't load") }
          return
        }
    var recognizer: Recognizer? = null
    try {
      recognizer = Recognizer(model, sampleRate.toFloat(), VoiceCommands.GRAMMAR_JSON)
      // Commands are short; answer soon after the speaker stops.
      recognizer.setEndpointerMode(Recognizer.EndpointerMode.SHORT)
      while (running.get()) {
        val buf = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
        if (recognizer.acceptWaveForm(buf, buf.size)) {
          val text = runCatching { JSONObject(recognizer.result).optString("text") }.getOrNull()
          if (!text.isNullOrBlank()) {
            Log.d(TAG, "Heard \"$text\"")
            VoiceCommands.parse(text)?.let { cmd -> main.post { if (running.get()) onCommand(cmd) } }
          }
        }
      }
    } catch (e: InterruptedException) {
      // Stopped.
    } catch (e: Throwable) {
      Log.e(TAG, "Voice recognition stopped", e)
      running.set(false)
      main.post { onError("Voice commands stopped working. Turn them off and on to retry.") }
    } finally {
      runCatching { recognizer?.close() }
    }
  }

  companion object {
    private const val TAG = "StageCam:Voice"
    private var model: Model? = null

    /** Unpacks the model from the APK once (about 40 MB, a few seconds), then keeps it loaded. */
    @Synchronized
    private fun loadModel(context: Context): Model =
        model
            ?: Model(StorageService.sync(context, "model-en-us", "model")).also { model = it }
  }
}
