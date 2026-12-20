/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

// CameraViewModel - DAT camera lifecycle, capture, and recording
//
// Drives the camera screen by exercising the SDK's camera lifecycle as explicit steps: create and
// start a DeviceSession, add and start a Stream, capture a photo or record video, stop the stream,
// end the session. Owns the screen-scoped pieces — the DeviceSession, its Stream, the on-device
// HEVC preview decoder, and the passthrough video recorder. The UI binds to the SDK's own
// DeviceSessionState / StreamState so the sample shows the real state machine.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.camera

import android.app.Application
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import android.view.Surface
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoFrame
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.DeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.DeviceSessionError
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.externalsampleapps.cameraaccess.R
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.BeepTone
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.GallerySaver
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.LiveBeepDetector
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.SplitsVideoMaker
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.StageAnalyzer
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.StageLog
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.StageTimer
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.VoiceAction
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.VoiceCommand
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.VoiceCommands
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.VoiceListener
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.AudioInputHandler
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.HevcDecoder
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.HevcParameterSetCollector
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.RecordingResult
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.StreamingService
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.VideoRecorder
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesViewModel
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class CameraViewModel(
    application: Application,
    private val wearablesViewModel: WearablesViewModel,
) : AndroidViewModel(application) {

  companion object {
    private const val TAG = "CameraAccess:CameraViewModel"
    private const val FRAME_RATE = 24
    private const val KEYFRAME_WAIT_STEP_MS = 25L
    private const val KEYFRAME_WAIT_MAX_MS = 500L
    private const val SESSION_STOP_TIMEOUT_MS = 5_000L
    // Rough time for the app's beep to come out of the glasses after it starts playing.
    private const val BEEP_ROUTE_DELAY_S = 0.15
    private const val PREF_VOICE_PROMPT = "stage_voice_prompt"
    private const val PREF_EXTERNAL_BEEP = "stage_external_beep"
    private const val PREF_DELAY_MIN_MS = "stage_delay_min_ms"
    private const val PREF_DELAY_MAX_MS = "stage_delay_max_ms"
    private const val PREF_BEEP_VOLUME = "stage_beep_volume"
    private const val PREF_VOICE_COMMANDS = "stage_voice_commands"
    private const val PREF_LIVE_VIEW = "live_view"
    // How long a stage waits for the glasses camera to come on before it gives up.
    private const val STAGE_CAMERA_TIMEOUT_MS = 15_000L
    // How often to check that the voice-command mic is still open, and reopen it if not.
    private const val VOICE_CHECK_MS = 3_000L
    // Vibration patterns (wait, buzz, wait, buzz... in ms), strong enough to feel in a pocket.
    private val BUZZ_START = longArrayOf(0, 120)
    private val BUZZ_BEEP = longArrayOf(0, 400)
    private val BUZZ_STOP = longArrayOf(0, 180, 120, 180)
  }

  private class RecorderFrame(
      val data: ByteArray,
      val presentationTimeUs: Long,
      val width: Int,
      val height: Int,
      val isCodecConfig: Boolean,
  )

  private val deviceSelector: DeviceSelector = wearablesViewModel.deviceSelector

  private val _uiState = MutableStateFlow(CameraUiState())
  val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

  private var session: DeviceSession? = null
  private var retrySessionJob: Job? = null
  private var retryAfterSessionStop = false
  private var camera: Camera? = null
  private var stream: Stream? = null

  // Recording pieces. The single compressed-HEVC stream feeds both the on-screen decoder and the
  // passthrough MP4 writer.
  private val audioInputHandler = AudioInputHandler(application)
  private val videoRecorder = VideoRecorder(application, viewModelScope)

  // Preview decode runs off the main thread; single-threaded so frames stay in order.
  private val frameDispatcher = Dispatchers.Default.limitedParallelism(1)

  // Recording muxes on a serialized dispatcher fed by an unbounded channel, so it never stalls the
  // live preview and keeps frames in order.
  private val recorderDispatcher = Dispatchers.Default.limitedParallelism(1)
  private val recorderChannel = Channel<RecorderFrame>(Channel.UNLIMITED)

  // Guards decoder create/teardown so a frame can't bind a new decoder to a Surface that
  // setSurface(null) just released — the @Volatile refs alone can't fix that check-then-act.
  private val decoderLock = Any()

  // @Volatile: single refs shared by the frame-collector and main threads, nulled at teardown.
  @Volatile private var hevcDecoder: HevcDecoder? = null
  @Volatile private var decoderSurface: Surface? = null

  // Accumulates the stream's HEVC parameter sets (VPS/SPS/PPS) so a recording (or decoder) started
  // mid-stream can be primed with a complete format. The SDK emits the VPS once at stream start, so
  // a partial set yields an unfinalizable file ("Missing codec specific data"). Internally
  // synchronized.
  private val csdCollector = HevcParameterSetCollector()

  // StageCam: stage mode and gallery naming.
  private val stageTimer = StageTimer(application)
  // Remembers the stage settings (voice prompt on/off) between app launches.
  private val stagePrefs = application.getSharedPreferences("stagecam", Context.MODE_PRIVATE)
  private var stageJob: Job? = null
  private val vibrator =
      application.getSystemService(VibratorManager::class.java)?.defaultVibrator
  // True while the app should bring the glasses all the way to a live view on its own: set by
  // Connect (or automatically when the glasses become available), cleared when the user ends the
  // session or stops the live view, or when connecting fails.
  private var wantLive = false
  // True while the camera is on only for a stage (live view off), so it is turned off again when
  // the stage's clip is closed.
  private var streamForStage = false
  private var pendingRecordingName: String? = null
  private var pendingIsStage = false
  // Seconds from the clip's start to when the app played the beep (null until the beep plays).
  @Volatile private var pendingBeepOffset: Double? = null
  // The stage is started by the RO's timer, so there is no app beep to time from.
  private var pendingExternalBeep = false
  // Seconds into the clip's sound where the RO's timer beep was heard live (null until it is).
  @Volatile private var pendingLiveBeepS: Double? = null
  // The app's beep was mixed into the clip's sound at pendingBeepOffset.
  private var pendingBeepMixed = false
  // Seconds into the clip's sound where the mic heard the app's own beep (null if it never did).
  @Volatile private var pendingRealBeepS: Double? = null
  // True while a stop is finalizing the clip, so a second stop can't run alongside it.
  private var stoppingRecording = false

  // StageCam voice commands. The listener is fed from the glasses mic while it's monitored, and
  // the RO's timer beep can be heard on the same feed before the clip starts writing.
  private val voiceListener =
      VoiceListener(
          application,
          AudioInputHandler.SAMPLE_RATE,
          onCommand = ::onVoiceCommand,
          onError = { message ->
            _uiState.update { it.copy(voiceListening = false) }
            wearablesViewModel.setRecentError(message)
          },
      )
  @Volatile private var monitorBeepTap: ((ByteArray, Int, Int) -> Unit)? = null
  // Where the RO's timer beep began on the mic's sample count, when heard on the monitor feed.
  @Volatile private var pendingLiveBeepSample: Long? = null

  private var sessionStateJob: Job? = null
  private var sessionErrorJob: Job? = null
  private var videoJob: Job? = null
  private var streamStateJob: Job? = null
  private var streamErrorJob: Job? = null

  init {
    _uiState.update {
      it.copy(
          stageVoicePrompt = stagePrefs.getBoolean(PREF_VOICE_PROMPT, true),
          stageExternalBeep = stagePrefs.getBoolean(PREF_EXTERNAL_BEEP, false),
          stageDelayMinMs = stagePrefs.getLong(PREF_DELAY_MIN_MS, 1_000L),
          stageDelayMaxMs = stagePrefs.getLong(PREF_DELAY_MAX_MS, 4_000L),
          stageBeepVolume = stagePrefs.getFloat(PREF_BEEP_VOLUME, 1f),
          stageVoiceCommands = stagePrefs.getBoolean(PREF_VOICE_COMMANDS, false),
          liveView = stagePrefs.getBoolean(PREF_LIVE_VIEW, false),
          stages = StageLog.loadToday(stagePrefs),
      )
    }
    // Next stage number follows the last stage timed today.
    _uiState.value.stages.firstOrNull()?.let { last ->
      StageLog.stageNumber(last.name)?.let { n ->
        _uiState.update { it.copy(stageNumber = (n + 1).coerceAtMost(99)) }
      }
    }

    // StageCam: connect and start the live view as soon as the glasses are available, so the only
    // tap needed is Start stage.
    viewModelScope.launch {
      wearablesViewModel.uiState
          .map { it.isRegistered && it.hasActiveDevice }
          .distinctUntilChanged()
          .collect { available -> if (available && !_uiState.value.hasSession) connect() }
    }
    videoRecorder.setAudioInputHandler(audioInputHandler)

    // StageCam voice commands: keep the glasses mic open and listened to while they're on and the
    // glasses are live, and reopen it if something (a phone call, say) takes it away.
    viewModelScope.launch {
      _uiState
          .map {
            // The glasses mic is Bluetooth, apart from the camera, so voice commands work with
            // the camera off too.
            it.stageVoiceCommands &&
                (it.isStreaming || it.isSessionActive) &&
                it.includeAudioInStream
          }
          .distinctUntilChanged()
          .collectLatest { want ->
            if (!want || !hasMicPermission()) {
              stopVoiceListening()
              return@collectLatest
            }
            while (true) {
              if (!audioInputHandler.isMonitoring) {
                voiceListener.stop()
                audioInputHandler.monitorCallback = { data, offset, size ->
                  voiceListener.feed(data, offset, size)
                  monitorBeepTap?.invoke(data, offset, size)
                }
                val open =
                    try {
                      videoRecorder.startMonitoring()
                    } catch (e: CancellationException) {
                      throw e
                    } catch (e: Exception) {
                      Log.e(TAG, "Couldn't open the glasses mic for voice commands", e)
                      false
                    }
                if (open) voiceListener.start()
                _uiState.update { it.copy(voiceListening = open) }
              }
              delay(VOICE_CHECK_MS)
            }
          }
    }

    // Drain recording frames off the preview thread.
    viewModelScope.launch(recorderDispatcher) {
      for (frame in recorderChannel) {
        videoRecorder.writeCompressedFrame(
            frame.data,
            frame.presentationTimeUs,
            frame.width,
            frame.height,
            frame.isCodecConfig,
        )
      }
    }

    // Mirror the recorder's intent/elapsed into UI state.
    viewModelScope.launch {
      videoRecorder.isRecording.collect { recording ->
        _uiState.update { it.copy(isRecording = recording) }
      }
    }
    viewModelScope.launch {
      videoRecorder.recordingElapsedSeconds.collect { seconds ->
        _uiState.update { it.copy(recordingElapsedSeconds = seconds) }
      }
    }
    viewModelScope.launch {
      videoRecorder.audioActive.collect { active ->
        if (!active && videoRecorder.isRecording.value && _uiState.value.includeAudioInStream) {
          _uiState.update { it.copy(includeAudioInStream = false) }
        }
      }
    }

    // Keyed on the same predicate the scaffold navigates on, so a cancelled unregistration — which
    // reverts to REGISTERED — leaves an in-flight session untouched.
    viewModelScope.launch {
      wearablesViewModel.uiState
          .map { it.isRegistered }
          .distinctUntilChanged()
          .collect { isRegistered -> if (!isRegistered) handleUnregistered() }
    }

    viewModelScope.launch {
      deviceSelector.activeDeviceFlow().distinctUntilChanged().collect {
        _uiState.update { state -> state.copy(isDATAppUpdateRequired = false) }
      }
    }
  }

  // MARK: - Surface

  fun setSurface(surface: Surface?) {
    synchronized(decoderLock) {
      decoderSurface = surface
      if (surface == null) {
        hevcDecoder?.stop()
        hevcDecoder = null
      }
    }
  }

  // MARK: - StageCam: one-tap connect

  /**
   * Connects the glasses in one step: starts a session if there is none. With live view on, the
   * camera feed follows as soon as the session is up (see [observeSession]); with it off (the
   * default) the camera stays off until a stage starts, to save battery.
   */
  fun connect() {
    val state = _uiState.value
    if (state.isBusy) return
    wantLive = state.liveView
    when {
      !state.hasSession -> startSession()
      state.isSessionActive && state.liveView && stream == null -> startStreaming()
    }
  }

  /**
   * Live view on: the glasses camera stays on and its feed shows on the phone. Off: the camera is
   * off between stages and turns on only while one records. Remembered between launches.
   */
  fun setLiveView(on: Boolean) {
    val state = _uiState.value
    if (state.stageActive || state.isRecording || state.isBusy) return
    stagePrefs.edit().putBoolean(PREF_LIVE_VIEW, on).apply()
    _uiState.update { it.copy(liveView = on) }
    if (on) connect() else stopStreaming()
  }

  private fun buzz(pattern: LongArray) {
    runCatching { vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1)) }
  }

  // MARK: - Lifecycle step 1: session

  /** Creates and starts a [DeviceSession] (no stream yet). */
  fun startSession() {
    if (_uiState.value.hasSession) return
    _uiState.update { it.copy(isDATAppUpdateRequired = false) }
    Wearables.createSession(deviceSelector)
        .onSuccess { created ->
          session = created
          // Subscribe before start() so no initial transitions are missed.
          observeSession(created)
          _uiState.update { it.copy(sessionState = DeviceSessionState.STARTING) }
          created.start()
        }
        .onFailure { error, _ ->
          Log.e(TAG, "Failed to start session: ${error.description}")
          wantLive = false
          _uiState.update {
            it.copy(
                isDATAppUpdateRequired =
                    it.isDATAppUpdateRequired ||
                        error == DeviceSessionError.DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED,
            )
          }
          wearablesViewModel.setRecentError(error.getLocalizedDescription(getApplication()))
          cleanupSession()
        }
  }

  /** Stops the session that delivered the one-shot update error, then starts a fresh one. */
  fun retrySession() {
    if (session == null) {
      startSession()
      return
    }
    if (retrySessionJob?.isActive == true) return

    val current = session ?: return
    retryAfterSessionStop = true
    if (current.state.value == DeviceSessionState.STOPPED) {
      // The SDK has already reached its terminal state; there may be no new observer emission.
      _uiState.update { it.copy(sessionState = DeviceSessionState.STOPPED) }
      handleSessionStopped(current)
      return
    }

    retrySessionJob = viewModelScope.launch {
      if (
          current.state.value != DeviceSessionState.STOPPED &&
              current.state.value != DeviceSessionState.STOPPING
      ) {
        current.stop()
      }
      val stopped =
          withTimeoutOrNull(SESSION_STOP_TIMEOUT_MS) {
            current.state.first { it == DeviceSessionState.STOPPED }
          }
      if (stopped == null && current.state.value != DeviceSessionState.STOPPED) {
        retryAfterSessionStop = false
        retrySessionJob = null
        Log.e(TAG, "Timed out waiting for the session to stop before retrying")
        // Leave the recovery CTA available to retry; the next tap can wait for an already-stopping
        // session without issuing a second stop request.
        wearablesViewModel.setRecentError(
            getApplication<Application>().getString(R.string.error_session_retry_stop_timeout),
        )
        return@launch
      }
    }
  }

  /**
   * Ends the device session. The stream and any in-progress recording are not torn down here
   * directly — stopping the session drives the SDK's stream to a terminal state, which the
   * stream-state collector observes (see [onStreamTerminated]) to stop recording and release stream
   * resources.
   */
  fun endSession() {
    wantLive = false
    retryAfterSessionStop = false
    retrySessionJob?.cancel()
    retrySessionJob = null
    _uiState.update { it.copy(isDATAppUpdateRequired = false) }
    val current = session ?: return
    _uiState.update { it.copy(sessionState = DeviceSessionState.STOPPING) }
    current.stop()
  }

  private fun observeSession(session: DeviceSession) {
    sessionStateJob = viewModelScope.launch {
      session.state.collect { state ->
        _uiState.update { it.copy(sessionState = state) }
        if (state == DeviceSessionState.STARTED && wantLive && stream == null) {
          startStreaming()
        }
        if (state == DeviceSessionState.STOPPED) {
          handleSessionStopped(session)
        }
      }
    }
    sessionErrorJob?.cancel()
    sessionErrorJob = viewModelScope.launch {
      session.errors.collect { error ->
        // All session errors surface through the snackbar, including
        // DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED, which the SDK delivers as a one-shot event.
        Log.e(TAG, "Session error: ${error.description}")
        _uiState.update {
          it.copy(
              isDATAppUpdateRequired =
                  it.isDATAppUpdateRequired ||
                      error == DeviceSessionError.DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED,
          )
        }
        wearablesViewModel.setRecentError(error.getLocalizedDescription(getApplication()))
      }
    }
  }

  private fun handleSessionStopped(stoppedSession: DeviceSession) {
    if (session !== stoppedSession) return
    val shouldRetry = retryAfterSessionStop
    retryAfterSessionStop = false
    cleanupSession()
    if (shouldRetry) startSession()
  }

  private fun cleanupSession() {
    sessionStateJob?.cancel()
    sessionStateJob = null
    session = null
  }

  // MARK: - Lifecycle step 2: stream (preview)

  /**
   * Starts the camera stream (preview). Requires an active session. Camera permission is checked
   * first (a query, no redirect); if it isn't granted, the actual request — which redirects to the
   * Meta AI app — is deferred to [confirmCameraPermissionRedirect] so the app-switch is confirmed.
   */
  fun startStreaming() {
    if (!_uiState.value.isSessionActive) {
      wearablesViewModel.setRecentError(
          getApplication<Application>().getString(R.string.error_start_session_first),
      )
      return
    }
    if (stream != null || _uiState.value.isStartingStream) return
    _uiState.update { it.copy(isStartingStream = true) }
    viewModelScope.launch {
      try {
        Wearables.checkPermissionStatus(Permission.CAMERA)
            .onSuccess { status ->
              if (status == PermissionStatus.Granted) {
                // The stage that wanted the camera may have been cancelled during the check.
                if (wantLive || streamForStage) beginStream()
              } else {
                _uiState.update { it.copy(showCameraPermissionRedirectConfirm = true) }
              }
            }
            .onFailure { error, _ ->
              Log.e(TAG, "Failed to check camera permission: ${error.description}")
              wearablesViewModel.setRecentError(error.getLocalizedDescription(getApplication()))
            }
      } finally {
        _uiState.update { it.copy(isStartingStream = false) }
      }
    }
  }

  /** Confirmed from the permission prompt: requests camera access, then starts the stream. */
  fun confirmCameraPermissionRedirect(
      requestPermission: suspend (Permission) -> PermissionStatus,
  ) {
    _uiState.update { it.copy(showCameraPermissionRedirectConfirm = false) }
    if (!_uiState.value.isSessionActive || stream != null) return
    viewModelScope.launch {
      val status = requestPermission(Permission.CAMERA)
      if (status == PermissionStatus.Granted) {
        if (wantLive) {
          beginStream()
        } else {
          // Asked for by a stage with live view off; that stage was cancelled for the prompt.
          _uiState.update { it.copy(savedMessage = "Camera access allowed. Start the stage again.") }
        }
      } else {
        wearablesViewModel.setRecentError(
            getApplication<Application>().getString(R.string.error_camera_permission_denied),
        )
      }
    }
  }

  fun cancelCameraPermissionRedirect() {
    wantLive = false
    _uiState.update { it.copy(showCameraPermissionRedirectConfirm = false) }
  }

  private fun beginStream() {
    val current = session ?: return
    if (stream != null) return
    // Foreground service keeps the stream/recording alive while backgrounded.
    StreamingService.start(getApplication())
    current
        .addCamera(
            StreamConfiguration(
                videoQuality = VideoQuality.MEDIUM,
                frameRate = FRAME_RATE,
                // Compressed HEVC so frames feed both the on-screen decoder and the passthrough
                // MP4 writer.
                compressVideo = true,
            ),
        )
        .onSuccess { addedCamera ->
          camera = addedCamera
          val added = addedCamera.stream
          stream = added
          // Subscribe before start() so no initial transitions are missed.
          setupStreamListeners(added)
          _uiState.update { it.copy(streamState = StreamState.STARTING) }
          added.start().onFailure { error, _ ->
            Log.e(TAG, "Failed to start stream: ${error.description}")
            wearablesViewModel.setRecentError(error.getLocalizedDescription(getApplication()))
            // A failed start leaves the stream attached and the FGS running — tear both down so the
            // UI doesn't stick at STARTING, matching the addCamera() failure path below.
            clearStreamResources()
          }
        }
        .onFailure { error, _ ->
          Log.e(TAG, "Failed to add camera: ${error.description}")
          StreamingService.stop(getApplication())
          wearablesViewModel.setRecentError(error.getLocalizedDescription(getApplication()))
        }
  }

  /** Stops the camera stream but keeps the [DeviceSession] connected. */
  fun stopStreaming() {
    wantLive = false
    val current = camera ?: return
    _uiState.update { it.copy(streamState = StreamState.STOPPING) }
    current.stop()
    // The stream-state collector converges teardown when STOPPED/CLOSED arrives.
  }

  private fun setupStreamListeners(stream: Stream) {
    videoJob =
        viewModelScope.launch(frameDispatcher) {
          stream.videoStream.collect { handleVideoFrame(it) }
        }
    streamStateJob = viewModelScope.launch {
      // state replays its current value (STOPPED) on subscribe, and we subscribe before start().
      var hasBeenActive = false
      stream.state.collect { state ->
        _uiState.update { it.copy(streamState = state) }
        val isTerminal = state == StreamState.STOPPED || state == StreamState.CLOSED
        if (!isTerminal) {
          if (!hasBeenActive && _uiState.value.includeAudioInStream) {
            viewModelScope.launch {
              try {
                videoRecorder.prewarmGlassesAudio()
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                Log.e(TAG, "stream-active glasses audio prewarm failed", e)
              }
            }
          }
          hasBeenActive = true
        } else if (hasBeenActive) {
          hasBeenActive = false
          onStreamTerminated()
        }
      }
    }
    streamErrorJob = viewModelScope.launch {
      stream.errorStream.collect { error ->
        Log.e(TAG, "Stream error: ${error.description}")
        wearablesViewModel.setRecentError(error.getLocalizedDescription(getApplication()))
      }
    }
  }

  private fun handleVideoFrame(videoFrame: VideoFrame) {
    if (!videoFrame.isCompressed) return

    val buffer = videoFrame.buffer
    val width = videoFrame.width
    val height = videoFrame.height
    val presentationTimeUs = videoFrame.presentationTimeUs

    val byteArray = ByteArray(buffer.remaining())
    val originalPosition = buffer.position()
    buffer.get(byteArray)
    buffer.position(originalPosition)

    // Accumulate the parameter sets so a recording (or decoder) started after stream start can be
    // primed with a complete VPS+SPS+PPS set.
    csdCollector.offer(byteArray)

    // Feed the preview decoder first so recorder muxing never delays it.
    // Lazily create the decoder once a Surface is available; it renders directly to it. Prime it
    // with the cached config in case the surface arrived after the config frame. Guarded so a
    // concurrent setSurface(null) can't leave a decoder bound to a released Surface.
    // With live view off the feed isn't shown, so the phone doesn't decode it.
    if (_uiState.value.liveView) synchronized(decoderLock) {
      val surface = decoderSurface
      if (hevcDecoder == null && surface != null) {
        hevcDecoder =
            HevcDecoder().also { decoder ->
              decoder.start(width, height, surface)
              csdCollector.complete()?.let { decoder.decodeFrame(it, 0) }
            }
      }
      // Feed under the lock so teardown can't null the decoder between check and feed.
      hevcDecoder?.decodeFrame(byteArray, presentationTimeUs)
    }

    // Hand off to the recorder thread; never blocks the preview.
    if (videoRecorder.isRecording.value) {
      recorderChannel.trySend(
          RecorderFrame(byteArray, presentationTimeUs, width, height, videoFrame.isCodecConfig),
      )
    }

    if (!videoFrame.isCodecConfig && !_uiState.value.hasReceivedFirstFrame) {
      _uiState.update { it.copy(hasReceivedFirstFrame = true) }
    }
  }

  private fun onStreamTerminated() {
    // Finalize an in-progress recording before releasing the foreground service / wake lock, so the
    // MP4 mux on Dispatchers.IO isn't cut off when the stream stops while backgrounded.
    viewModelScope.launch {
      if (_uiState.value.isRecording) {
        stopVideoRecording()
      }
      try {
        videoRecorder.releaseGlassesAudioPrewarm()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "onStreamTerminated glasses audio release failed", e)
      }
      clearStreamResources()
    }
  }

  private fun clearStreamResources() {
    videoJob?.cancel()
    videoJob = null
    streamStateJob?.cancel()
    streamStateJob = null
    streamErrorJob?.cancel()
    streamErrorJob = null
    synchronized(decoderLock) {
      hevcDecoder?.stop()
      hevcDecoder = null
    }
    csdCollector.reset()
    StreamingService.stop(getApplication())
    // STOPPED is restartable, so only stop() detaches the capability; without it the next
    // addCamera() fails with "a capability of this type is already active". Stopping the camera
    // cascades to its stream child.
    stopCamera(camera)
    camera = null
    stream = null
    _uiState.update { it.copy(streamState = StreamState.STOPPED, hasReceivedFirstFrame = false) }
  }

  /**
   * Stops the camera by closing it. Accepting a [java.io.Closeable] parameter satisfies the
   * AutoCloseableUse detector, which skips methods that take an AutoCloseable argument — the camera
   * outlives any single `use {}` block, so it is stopped explicitly here rather than auto-closed.
   */
  private fun stopCamera(capability: java.io.Closeable?) {
    capability?.close()
  }

  // MARK: - Capture

  fun capturePhoto() {
    if (_uiState.value.isCapturingPhoto || !_uiState.value.isStreaming) return
    _uiState.update { it.copy(isCapturingPhoto = true) }
    viewModelScope.launch {
      stream
          ?.capturePhoto()
          ?.onSuccess { photoData ->
            // Decode/rotate is CPU-bound and blocking; keep it off the main thread so capture
            // doesn't jank the UI. Resumes on main for the state update.
            val bitmap = withContext(Dispatchers.Default) { decodePhoto(photoData) }
            if (bitmap != null) {
              _uiState.update {
                it.copy(isCapturingPhoto = false, activePreview = CapturePreview.Photo(bitmap))
              }
              val name = "Photo_${GallerySaver.timestamp()}"
              val saved = GallerySaver.savePhoto(getApplication(), bitmap, name)
              _uiState.update {
                it.copy(
                    savedMessage =
                        if (saved != null) "Saved $name to Pictures/StageCam"
                        else "Couldn't save photo to gallery",
                )
              }
            } else {
              _uiState.update { it.copy(isCapturingPhoto = false) }
              wearablesViewModel.setRecentError(
                  getApplication<Application>().getString(R.string.error_photo_capture_failed),
              )
            }
          }
          ?.onFailure { error, _ ->
            Log.e(TAG, "Failed to capture photo: ${error.description}")
            _uiState.update { it.copy(isCapturingPhoto = false) }
            wearablesViewModel.setRecentError(error.getLocalizedDescription(getApplication()))
          } ?: _uiState.update { it.copy(isCapturingPhoto = false) }
    }
  }

  // MARK: - Recording

  fun toggleRecording(requestRecordAudioPermission: suspend () -> Boolean) {
    if (_uiState.value.isRecording) {
      viewModelScope.launch { stopVideoRecording() }
    } else {
      pendingRecordingName = "Video_${GallerySaver.timestamp()}"
      pendingIsStage = false
      startVideoRecording(requestRecordAudioPermission)
    }
  }

  // MARK: - StageCam stage mode

  /**
   * Stage button: starts recording, plays "Shooter ready / Standby / beep" through the glasses, and
   * saves the clip as StageNN when stopped. Tapping again stops the stage. With the RO's timer
   * beep chosen, it only records; the timer's beep is found in the clip's sound afterwards.
   */
  fun toggleStage(requestRecordAudioPermission: suspend () -> Boolean) {
    if (_uiState.value.stagePhase != StagePhase.IDLE || _uiState.value.isRecording) {
      stageJob?.cancel()
      stageJob = null
      stageTimer.stop()
      videoRecorder.pcmListener = null
      monitorBeepTap = null
      _uiState.update {
        it.copy(stagePhase = StagePhase.IDLE, stageBeepAtMs = null, stageCameraStarting = false)
      }
      buzz(BUZZ_STOP)
      viewModelScope.launch {
        // Cancelled before the camera came on: there is no clip, so just turn the camera off.
        if (!_uiState.value.isRecording) releaseStageCamera()
        stopVideoRecording()
      }
      return
    }
    when {
      _uiState.value.isStreaming -> {
        buzz(BUZZ_START)
        beginStage(requestRecordAudioPermission)
      }
      _uiState.value.isStandby -> startStageWithCamera(requestRecordAudioPermission)
    }
  }

  /**
   * Live view off: the stage turns the glasses camera on, waits for it, then starts as usual. The
   * screen locks straight away so the stage can be cancelled while the camera comes on.
   */
  private fun startStageWithCamera(requestRecordAudioPermission: suspend () -> Boolean) {
    buzz(BUZZ_START)
    streamForStage = true
    _uiState.update {
      it.copy(
          stagePhase = StagePhase.STANDBY,
          stageBeepAtMs = null,
          openStageName = null,
          stageCameraStarting = true,
      )
    }
    startStreaming()
    stageJob = viewModelScope.launch {
      val live =
          withTimeoutOrNull(STAGE_CAMERA_TIMEOUT_MS) {
            _uiState.first {
              it.isStreaming ||
                  it.stagePhase == StagePhase.IDLE ||
                  it.showCameraPermissionRedirectConfirm ||
                  // The start failed: nothing is attached or starting any more.
                  (!it.hasStream && !it.isStartingStream)
            }
          }
      _uiState.update { it.copy(stageCameraStarting = false) }
      if (_uiState.value.stagePhase != StagePhase.STANDBY) return@launch
      stageJob = null
      if (live?.isStreaming == true) {
        beginStage(requestRecordAudioPermission)
      } else {
        _uiState.update { it.copy(stagePhase = StagePhase.IDLE) }
        buzz(BUZZ_STOP)
        if (!_uiState.value.showCameraPermissionRedirectConfirm) {
          wearablesViewModel.setRecentError(
              "The glasses camera didn't turn on, so the stage was cancelled",
          )
        }
        releaseStageCamera()
      }
    }
  }

  /** Turns the camera off again if it was turned on only for a stage. */
  private fun releaseStageCamera() {
    if (!streamForStage) return
    streamForStage = false
    // If the stream already ended on its own, its teardown is under way.
    if (!_uiState.value.liveView && _uiState.value.hasStream) stopStreaming()
  }

  /** Starts recording and the start sequence; the camera is live. */
  private fun beginStage(requestRecordAudioPermission: suspend () -> Boolean) {
    val stage = _uiState.value.stageNumber
    pendingRecordingName =
        String.format(java.util.Locale.US, "Stage%02d_%s", stage, GallerySaver.timestamp())
    pendingIsStage = true
    pendingBeepOffset = null
    val external = _uiState.value.stageExternalBeep
    pendingExternalBeep = external
    pendingLiveBeepS = null
    pendingBeepMixed = false
    pendingRealBeepS = null
    // RO's timer: listen to the glasses mic from its first sample, and start the clock when the
    // timer's beep is heard. Set before recording starts so an early beep isn't missed.
    pendingLiveBeepSample = null
    // App beep: listen for our own beep coming back through the glasses mic. Where the mic hears
    // it is where the stage really started; it stays deaf until the beep is played.
    val ownBeepListener =
        if (external) null
        else
            LiveBeepDetector(AudioInputHandler.SAMPLE_RATE, expectHz = BeepTone.HZ) { start, _ ->
                  pendingRealBeepS = start / AudioInputHandler.SAMPLE_RATE.toDouble()
                }
                .also { it.listenFrom = Long.MAX_VALUE }
    _uiState.update {
      it.copy(stagePhase = StagePhase.STANDBY, stageBeepAtMs = null, openStageName = null)
    }
    if (external && audioInputHandler.isMonitoring) {
      // Voice commands have the mic open already: listen from now, so a beep that comes before the
      // clip's first frame is still heard and placed in the clip.
      var tapStart: Long? = null
      val detector =
          LiveBeepDetector(AudioInputHandler.SAMPLE_RATE) { start, heardAt ->
            pendingLiveBeepSample = (tapStart ?: 0L) + start
            onTimerBeepHeard((heardAt - start) * 1000 / AudioInputHandler.SAMPLE_RATE)
          }
      videoRecorder.pcmListener = null
      monitorBeepTap = { data, offset, size ->
        if (tapStart == null) tapStart = audioInputHandler.bufferStartSample
        detector.feedPcm16(data, offset, size)
      }
    } else if (external) {
      monitorBeepTap = null
      val detector =
          LiveBeepDetector(AudioInputHandler.SAMPLE_RATE) { start, heardAt ->
            pendingLiveBeepS = start / AudioInputHandler.SAMPLE_RATE.toDouble()
            onTimerBeepHeard((heardAt - start) * 1000 / AudioInputHandler.SAMPLE_RATE)
          }
      videoRecorder.pcmListener = { data, offset, size -> detector.feedPcm16(data, offset, size) }
    } else {
      videoRecorder.pcmListener =
          ownBeepListener?.let { d -> { data, offset, size -> d.feedPcm16(data, offset, size) } }
      monitorBeepTap = null
    }
    // If the stage is cancelled while the mic permission prompt is up, don't start recording once
    // the prompt is answered.
    val starting =
        launchVideoRecording(requestRecordAudioPermission) {
          _uiState.value.stagePhase == StagePhase.STANDBY
        }
    stageJob = viewModelScope.launch {
      // The mic permission prompt can stay up as long as the user likes, so wait for it before
      // starting the clock on the recording.
      starting?.join()
      // Wait until the clip is actually writing so the start signal is on the video.
      val writing =
          videoRecorder.isRecording.value &&
              (withTimeoutOrNull(8_000L) { videoRecorder.hasStartedWriting.first { it } } ?: false)
      if (!writing) {
        _uiState.update { it.copy(stagePhase = StagePhase.IDLE) }
        buzz(BUZZ_STOP)
        wearablesViewModel.setRecentError("Recording didn't start, so the stage was cancelled")
        // stopVideoRecording() cancels stageJob, which is this coroutine. Let go of it first, or
        // the stop would be cancelled part-way and leave the clip open and the glasses mic on.
        stageJob = null
        if (videoRecorder.isRecording.value) stopVideoRecording() else releaseStageCamera()
        return@launch
      }
      if (external) {
        // Nothing to play: stay in standby until the RO's timer beep is heard.
        if (!videoRecorder.audioActive.value) {
          wearablesViewModel.setRecentError(
              "The glasses mic is off, so StageCam can't hear the timer's beep or time this stage",
          )
        }
        return@launch
      }
      val writeStart = SystemClock.elapsedRealtime()
      // Where the beep was mixed into the clip's sound, in seconds; null if the clip has no sound.
      var beepInClip: Double? = null
      val beepAt =
          stageTimer.runStartSequence(
              callRoute = videoRecorder.audioActive.value,
              voicePrompt = _uiState.value.stageVoicePrompt,
              minDelayMs = _uiState.value.stageDelayMinMs,
              maxDelayMs = _uiState.value.stageDelayMaxMs,
              volume = _uiState.value.stageBeepVolume,
              onBeep = {
                // The glasses can cancel their own speaker out of the mic, so put the beep into
                // the clip directly, where it reaches the glasses.
                beepInClip =
                    videoRecorder.mixIntoAudio(
                        BeepTone.make(AudioInputHandler.SAMPLE_RATE, BeepTone.CLIP_LEVEL),
                        BEEP_ROUTE_DELAY_S,
                    )
                // The real beep can only reach the mic around now: from a little before the
                // mixed copy to a second after it.
                val at = beepInClip
                if (at != null && ownBeepListener != null) {
                  ownBeepListener.listenFrom = ((at - 0.2) * AudioInputHandler.SAMPLE_RATE).toLong()
                  ownBeepListener.listenUntil = ((at + 1.0) * AudioInputHandler.SAMPLE_RATE).toLong()
                }
                buzz(BUZZ_BEEP)
                _uiState.update {
                  if (it.stagePhase == StagePhase.STANDBY) {
                    it.copy(
                        stagePhase = StagePhase.RUNNING,
                        stageBeepAtMs = SystemClock.elapsedRealtime(),
                    )
                  } else it
                }
              },
          )
      // The mic starts with the clip; add a little for the beep to reach the glasses over Bluetooth.
      // With the beep mixed in, its place in the clip is exact.
      pendingBeepMixed = beepInClip != null
      pendingBeepOffset = beepInClip ?: ((beepAt - writeStart) / 1000.0 + BEEP_ROUTE_DELAY_S)
      if (_uiState.value.isRecording) {
        _uiState.update { it.copy(stagePhase = StagePhase.RUNNING) }
      }
    }
  }

  /**
   * The RO's timer beep was heard live ([lagMs] after it began): start the clock and buzz. Runs on
   * the mic thread.
   */
  private fun onTimerBeepHeard(lagMs: Long) {
    val beepAtMs = SystemClock.elapsedRealtime() - lagMs
    var started = false
    _uiState.update {
      started = it.stagePhase == StagePhase.STANDBY && it.stageExternalBeep
      if (started) it.copy(stagePhase = StagePhase.RUNNING, stageBeepAtMs = beepAtMs) else it
    }
    if (started) buzz(BUZZ_BEEP)
  }

  /** Replaces the stage called [name] in today's list, then saves the list. */
  private fun updateStage(name: String, change: (StageResultUi) -> StageResultUi) {
    _uiState.update { state ->
      state.copy(stages = state.stages.map { if (it.name == name) change(it) else it })
    }
    StageLog.save(stagePrefs, _uiState.value.stages)
  }

  /** Times a stage from its clip. [beepOffset] is null when the RO's timer gave the beep. */
  private fun analyzeStage(
      name: String,
      clip: android.net.Uri,
      beepOffset: Double?,
      heardLive: Double? = null,
      beepMixed: Boolean = false,
      realBeepLag: Double? = null,
  ) {
    // Newest first, and open its times straight away.
    _uiState.update {
      it.copy(
          stages = listOf(StageResultUi(name, null, analyzing = true, clip = clip)) + it.stages,
          openStageName = name,
      )
    }
    viewModelScope.launch {
      val app = getApplication<Application>()
      val result = StageAnalyzer.analyze(app, clip, beepOffset, heardLive, beepMixed, realBeepLag)
      if (result != null) StageAnalyzer.saveSummary(app, name, result)
      updateStage(name) { it.copy(result = result, analyzing = false) }
    }
  }

  /** Makes a copy of the open stage's clip with the timer and splits drawn on it. */
  fun makeSplitsVideo() {
    val stage = _uiState.value.stageResult ?: return
    val result = stage.result ?: return
    val clip = stage.clip ?: return
    if (stage.splitsVideo is SplitsVideoState.Making) return
    fun setState(state: SplitsVideoState) = updateStage(stage.name) { it.copy(splitsVideo = state) }
    setState(SplitsVideoState.Making(0))
    // Not tied to the card: the copy keeps going if the card is closed.
    viewModelScope.launch {
      val saved =
          SplitsVideoMaker.make(getApplication(), clip, stage.name, result) { pct ->
            setState(SplitsVideoState.Making(pct))
          }
      setState(if (saved != null) SplitsVideoState.Saved(saved) else SplitsVideoState.Failed)
    }
  }

  /** Opens the times of one of today's stages. */
  fun openStage(name: String) {
    if (_uiState.value.stageActive) return
    _uiState.update { it.copy(openStageName = name) }
  }

  fun dismissStageResult() {
    _uiState.update { it.copy(openStageName = null) }
  }

  /**
   * Chooses who gives the start beep: the app (prompt, random delay, beep) or the RO's own shot
   * timer (the app just records and listens for it).
   */
  fun setStageExternalBeep(external: Boolean) {
    if (_uiState.value.stagePhase != StagePhase.IDLE) return
    stagePrefs.edit().putBoolean(PREF_EXTERNAL_BEEP, external).apply()
    _uiState.update { it.copy(stageExternalBeep = external) }
  }

  /** Sets the app beep's random delay range. [save] writes it once the slider is let go. */
  fun setStageDelay(minMs: Long, maxMs: Long, save: Boolean) {
    if (_uiState.value.stagePhase != StagePhase.IDLE) return
    _uiState.update { it.copy(stageDelayMinMs = minMs, stageDelayMaxMs = maxOf(minMs, maxMs)) }
    if (save) {
      stagePrefs
          .edit()
          .putLong(PREF_DELAY_MIN_MS, _uiState.value.stageDelayMinMs)
          .putLong(PREF_DELAY_MAX_MS, _uiState.value.stageDelayMaxMs)
          .apply()
    }
  }

  /** Sets the app beep's volume, 0..1. [save] writes it once the slider is let go. */
  fun setStageBeepVolume(volume: Float, save: Boolean) {
    if (_uiState.value.stagePhase != StagePhase.IDLE) return
    _uiState.update { it.copy(stageBeepVolume = volume.coerceIn(0.1f, 1f)) }
    if (save) stagePrefs.edit().putFloat(PREF_BEEP_VOLUME, _uiState.value.stageBeepVolume).apply()
  }

  /** Plays the app beep at the chosen volume, to check it before a stage. */
  fun testStageBeep() {
    if (_uiState.value.stageActive || _uiState.value.isRecording) return
    viewModelScope.launch { stageTimer.beep(callRoute = false, volume = _uiState.value.stageBeepVolume) }
  }

  /**
   * Turns voice commands on or off: "Start" / "Stop" (or "StageCam start/stop"), the shooter's
   * "Ready" (app beep) and the RO's "Are you ready?" (RO's timer). Asks for the mic first.
   */
  fun setStageVoiceCommands(on: Boolean, requestRecordAudioPermission: suspend () -> Boolean) {
    viewModelScope.launch {
      if (on && !requestRecordAudioPermission()) {
        wearablesViewModel.setRecentError("Voice commands need the microphone permission")
        return@launch
      }
      stagePrefs.edit().putBoolean(PREF_VOICE_COMMANDS, on).apply()
      _uiState.update { it.copy(stageVoiceCommands = on) }
    }
  }

  private fun hasMicPermission(): Boolean =
      getApplication<Application>().checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED

  private suspend fun stopVoiceListening() {
    voiceListener.stop()
    _uiState.update { it.copy(voiceListening = false) }
    try {
      videoRecorder.stopMonitoring()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Couldn't close the voice-command mic", e)
    }
  }

  /** A voice command was heard (main thread). Start and stop work like the buttons. */
  private fun onVoiceCommand(command: VoiceCommand) {
    val state = _uiState.value
    if (!state.stageVoiceCommands) return
    val action =
        VoiceCommands.action(
            command,
            roTimer = state.stageExternalBeep,
            stageActive = state.stageActive,
            recording = state.isRecording,
        )
    Log.d(TAG, "Voice command $command -> $action")
    when (action) {
      VoiceAction.START_STAGE -> if (state.canStartStage) toggleStage { hasMicPermission() }
      VoiceAction.STOP_STAGE -> toggleStage { hasMicPermission() }
      VoiceAction.NONE -> Unit
    }
  }

  /** Turns the spoken "Shooter ready / Standby" on or off. The random delay and beep always play. */
  fun toggleStageVoicePrompt() {
    if (_uiState.value.stagePhase != StagePhase.IDLE) return
    val on = !_uiState.value.stageVoicePrompt
    stagePrefs.edit().putBoolean(PREF_VOICE_PROMPT, on).apply()
    _uiState.update { it.copy(stageVoicePrompt = on) }
  }

  fun changeStageNumber(delta: Int) {
    if (_uiState.value.stagePhase != StagePhase.IDLE) return
    _uiState.update { it.copy(stageNumber = (it.stageNumber + delta).coerceIn(1, 99)) }
  }

  fun dismissSavedMessage() {
    _uiState.update { it.copy(savedMessage = null) }
  }

  fun startVideoRecording(requestRecordAudioPermission: suspend () -> Boolean) {
    launchVideoRecording(requestRecordAudioPermission)
  }

  /**
   * Starts recording and returns the job doing it (null if it can't start now). [stillWanted] is
   * asked again after the mic permission prompt, which can stay up for a long time.
   */
  private fun launchVideoRecording(
      requestRecordAudioPermission: suspend () -> Boolean,
      stillWanted: () -> Boolean = { true },
  ): Job? {
    if (!_uiState.value.isStreaming || _uiState.value.isRecording) return null
    return viewModelScope.launch {
      // Request the mic permission only when sound-in-video is on; record video-only if it's off or
      // the user declines. The prompt appears in context on the first record with the mic on.
      val includeAudio = _uiState.value.includeAudioInStream && requestRecordAudioPermission()
      if (!_uiState.value.isStreaming || _uiState.value.isRecording || !stillWanted()) return@launch
      // If the user wanted sound but denied the mic, reflect it so the mic icon doesn't stay "on".
      if (_uiState.value.includeAudioInStream && !includeAudio) {
        _uiState.update { it.copy(includeAudioInStream = false) }
      }
      videoRecorder.setIncludeAudio(includeAudio)
      val audioEnabled = videoRecorder.startRecording(csdCollector.complete())
      // Glasses HFP audio may be unavailable even with the mic on; flip the icon off so it doesn't
      // imply audio is being captured.
      if (includeAudio && !audioEnabled) {
        _uiState.update { it.copy(includeAudioInStream = false) }
      }
    }
  }

  suspend fun stopVideoRecording() {
    // A second stop while the first is still finalizing (a double tap, or the stream ending just
    // after a tap) would find nothing left to stop and report a failed recording.
    if (!_uiState.value.isRecording || stoppingRecording) return
    stoppingRecording = true
    try {
      finishVideoRecording()
    } finally {
      stoppingRecording = false
    }
  }

  private suspend fun finishVideoRecording() {
    // The writer starts on the first keyframe. If stop lands just before that frame, wait briefly
    // so even a quick recording finalizes to a file instead of being discarded.
    var waited = 0L
    while (!videoRecorder.hasStartedWriting.value && waited < KEYFRAME_WAIT_MAX_MS) {
      delay(KEYFRAME_WAIT_STEP_MS)
      waited += KEYFRAME_WAIT_STEP_MS
    }
    val name = pendingRecordingName ?: "Video_${GallerySaver.timestamp()}"
    val wasStage = pendingIsStage
    val beepOffset = pendingBeepOffset
    pendingBeepOffset = null
    val external = pendingExternalBeep
    pendingExternalBeep = false
    var heardLive = pendingLiveBeepS
    pendingLiveBeepS = null
    // A beep heard on the voice-command feed: place it in the clip. It can come before the clip's
    // sound starts, and then it is the only start the stage has.
    var roBeepBeforeClip: Double? = null
    val beepSample = pendingLiveBeepSample
    pendingLiveBeepSample = null
    monitorBeepTap = null
    val clipStart = videoRecorder.clipAudioStartSample
    if (beepSample != null && clipStart != null) {
      val at = (beepSample - clipStart) / AudioInputHandler.SAMPLE_RATE.toDouble()
      if (at >= 0) heardLive = at else roBeepBeforeClip = at
    }
    val beepMixed = pendingBeepMixed
    pendingBeepMixed = false
    // How long after the mixed copy the mic heard the real beep; null if it never did.
    val realBeepLag =
        if (beepMixed && beepOffset != null) pendingRealBeepS?.let { it - beepOffset } else null
    pendingRealBeepS = null
    pendingRecordingName = null
    pendingIsStage = false
    stageJob?.cancel()
    stageJob = null
    stageTimer.stop()
    videoRecorder.pcmListener = null
    _uiState.update { it.copy(stagePhase = StagePhase.IDLE, stageBeepAtMs = null) }
    val result =
        try {
          videoRecorder.stopRecording()
        } finally {
          // The clip is closed. Saving it below can take a while and a new recording may start
          // meanwhile, which must be stoppable.
          stoppingRecording = false
        }
    // Live view off: the camera was on only for this stage.
    releaseStageCamera()
    when (result) {
      is RecordingResult.Completed -> {
        // Copy to the gallery before showing the preview, whose dismiss deletes the temp file.
        val saved = GallerySaver.saveVideo(getApplication(), result.uri, name)
        // A stage that was cancelled before the beep keeps its number for the next try. With the
        // RO's timer we can't tell until the clip is timed, so any stopped stage counts.
        val timeIt = beepOffset != null || external
        val stageDone = wasStage && saved != null && timeIt
        _uiState.update {
          it.copy(
              // Stages go straight to their times; only plain recordings get the preview sheet.
              activePreview =
                  if (wasStage && saved != null) it.activePreview
                  else CapturePreview.Video(result.uri),
              savedMessage =
                  if (saved != null) "Saved $name to Movies/StageCam"
                  else "Couldn't save video to gallery",
              stageNumber =
                  if (stageDone) (it.stageNumber + 1).coerceAtMost(99) else it.stageNumber,
          )
        }
        if (wasStage && saved != null) deleteTempRecording(result.uri)
        // Time the stage from the clip's sound, only if the beep actually played (or the RO's
        // timer was to give it).
        if (wasStage && saved != null && timeIt) {
          analyzeStage(name, saved, beepOffset ?: roBeepBeforeClip, heardLive, beepMixed, realBeepLag)
        }
      }
      RecordingResult.NoRecording ->
          wearablesViewModel.setRecentError(
              getApplication<Application>().getString(R.string.error_recording_too_short),
          )
      RecordingResult.Failed ->
          wearablesViewModel.setRecentError(
              getApplication<Application>().getString(R.string.error_recording_save_failed),
          )
    }
  }

  fun toggleMic() {
    val state = _uiState.value
    if (!(state.isStreaming || state.isSessionActive) || state.isRecording) return
    val enabled = !state.includeAudioInStream
    _uiState.update { it.copy(includeAudioInStream = enabled) }
    // With the camera off there is nothing to warm the mic up for yet; the stage does it.
    if (enabled && !state.isStreaming) return
    viewModelScope.launch {
      try {
        if (enabled) videoRecorder.prewarmGlassesAudio()
        else videoRecorder.releaseGlassesAudioPrewarm()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "toggleMic glasses audio prewarm/release failed", e)
      }
    }
  }

  // MARK: - Dismissers

  fun dismissCapturePreview() {
    val preview = _uiState.value.activePreview
    _uiState.update { it.copy(activePreview = null) }
    if (preview is CapturePreview.Video) {
      // The clip lives in the cache dir, exposed as a FileProvider content URI; delete through the
      // resolver so it resolves back to the real cache file (the URI's path is the provider
      // mapping,
      // not a filesystem path). Photos are held in memory — nothing on disk to clean up.
      deleteTempRecording(preview.uri)
    }
  }

  private fun deleteTempRecording(uri: android.net.Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      runCatching { getApplication<Application>().contentResolver.delete(uri, null, null) }
          .onFailure { Log.w(TAG, "Failed to delete temp recording", it) }
    }
  }

  // MARK: - Photo decoding

  private fun decodePhoto(photo: PhotoData): Bitmap? =
      when (photo) {
        is PhotoData.Bitmap -> photo.bitmap
        is PhotoData.HEIC -> decodeWithOrientation(photo.data)
      }

  // The glasses store orientation in an EXIF tag that BitmapFactory/ImageDecoder don't apply for
  // HEIC, so read TAG_ORIENTATION and rotate — otherwise the preview and shared image are sideways.
  private fun decodeWithOrientation(data: ByteBuffer): Bitmap? {
    val buffer = data.duplicate().apply { rewind() }
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)

    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    if (bitmap == null || bitmap.width == 0 || bitmap.height == 0) {
      bitmap?.recycle()
      Log.e(TAG, "Failed to decode captured photo")
      return null
    }

    val matrix = exifOrientationMatrix(bytes)
    if (matrix.isIdentity) return bitmap

    // Rotating allocates a second full-size bitmap; recycle the source, and fall back to the
    // unrotated image if the device is too low on memory to make the copy.
    return try {
      Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
        bitmap.recycle()
      }
    } catch (e: OutOfMemoryError) {
      Log.e(TAG, "Failed to rotate captured photo", e)
      bitmap
    }
  }

  private fun exifOrientationMatrix(bytes: ByteArray): Matrix {
    val orientation =
        try {
          ByteArrayInputStream(bytes).use { input ->
            ExifInterface(input)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
          }
        } catch (e: IOException) {
          Log.w(TAG, "Failed to read EXIF orientation", e)
          ExifInterface.ORIENTATION_NORMAL
        }
    val matrix = Matrix()
    when (orientation) {
      ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
      ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
      ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
      ExifInterface.ORIENTATION_TRANSPOSE -> {
        matrix.postRotate(90f)
        matrix.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
      ExifInterface.ORIENTATION_TRANSVERSE -> {
        matrix.postRotate(270f)
        matrix.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
    }
    return matrix
  }

  // MARK: - Unregistration

  /**
   * Ends the session once the app is no longer registered. Unregistering does not stop a live
   * [DeviceSession] — the SDK leaves that to the app — and this view model is scoped to the
   * activity rather than the camera screen, so nothing else would tear the session down before the
   * next registration brought the screen back mid-stream.
   *
   * Stopping is enough on its own: it closes the attached capabilities, and the resulting terminal
   * session and stream states drive the existing collectors through [onStreamTerminated] and
   * [cleanupSession].
   */
  private fun handleUnregistered() {
    session?.stop()
  }

  override fun onCleared() {
    super.onCleared()
    clearStreamResources()
    session?.stop()
    cleanupSession()
    voiceListener.stop()
    audioInputHandler.cleanup()
    videoRecorder.close()
    recorderChannel.close()
    stageTimer.shutdown()
  }

  class Factory(
      private val application: Application,
      private val wearablesViewModel: WearablesViewModel,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      if (modelClass.isAssignableFrom(CameraViewModel::class.java)) {
        @Suppress("UNCHECKED_CAST")
        return CameraViewModel(application, wearablesViewModel) as T
      }
      throw IllegalArgumentException("Unknown ViewModel class")
    }
  }
}
