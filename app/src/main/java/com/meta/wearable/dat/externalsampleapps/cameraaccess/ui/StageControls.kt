// StageControls - StageCam's stage panel, pocket lock, times card and today's stages list
//
// Built for use at a match: one big button, large text, and while a stage runs the whole screen is
// locked to a press-and-hold stop button so a phone in a pocket can't end the recording.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.CameraUiState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.SplitsVideoState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.StagePhase
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.StageResultUi
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.GallerySaver
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.StageLog
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.StageResult
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val StageGreen = Color(0xFF2E7D32)
private val StageAmber = Color(0xFFF9A825)
private val StageRed = Color(0xFFC62828)
private val ConnectBlue = Color(0xFF0064E0)
private val TimerYellow = Color(0xFFFFCF1A)
private val CardBackground = Color(0xFF101216)
private val Dim = Color.White.copy(alpha = 0.7f)

// How long Stop has to be held, so a bump in a pocket can't end a stage.
private const val HOLD_MS = 800

// App beep delay slider range, in seconds, in half-second steps.
private const val MIN_DELAY_S = 0.5f
private const val MAX_DELAY_S = 8f

private fun stageLabel(number: Int): String = String.format(java.util.Locale.US, "Stage %02d", number)

/**
 * The idle stage controls:
 *
 *     [−] Stage 03 [+]            Voice [on]
 *     Start beep        [ App | RO timer ]
 *     Delay 1.0–4.0 s · Volume 100%   Adjust     (App only; Adjust opens the sliders)
 *     Voice commands                      [on]
 *     Say "Ready" or "Start". "Stop" stops.
 *     [            START STAGE            ]
 *     Today's stages (4)       Camera tools
 *
 * The big button connects the glasses when they aren't live yet, so it is the only button needed.
 */
@Composable
fun StagePanel(
    ui: CameraUiState,
    hasActiveDevice: Boolean,
    toolsShown: Boolean,
    onStageMinus: () -> Unit,
    onStagePlus: () -> Unit,
    onToggleVoicePrompt: () -> Unit,
    onSetExternalBeep: (Boolean) -> Unit,
    onSetVoiceCommands: (Boolean) -> Unit,
    onSetDelay: (minMs: Long, maxMs: Long, save: Boolean) -> Unit,
    onSetBeepVolume: (volume: Float, save: Boolean) -> Unit,
    onTestBeep: () -> Unit,
    onStartStage: () -> Unit,
    onConnect: () -> Unit,
    onShowStages: () -> Unit,
    onToggleTools: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val editable = !ui.stageActive && !ui.isRecording
  Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      SmallRoundButton("−", "Previous stage number", editable, onStageMinus)
      Text(
          text = stageLabel(ui.stageNumber),
          color = Color.White,
          // Sized so this row, with the Voice switch, still fits a 360dp-wide phone.
          fontSize = 24.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          softWrap = false,
          modifier = Modifier.padding(horizontal = 8.dp),
      )
      SmallRoundButton("+", "Next stage number", editable, onStagePlus)
      Spacer(Modifier.weight(1f))
      // The voice prompt is part of the app's start; with the RO's timer there is nothing to say.
      val voiceUsable = editable && !ui.stageExternalBeep
      Text(
          "Voice",
          color = Color.White.copy(alpha = if (ui.stageExternalBeep) 0.45f else 1f),
          fontSize = 17.sp,
          fontWeight = FontWeight.SemiBold,
      )
      Spacer(Modifier.width(6.dp))
      Switch(
          checked = ui.stageVoicePrompt && !ui.stageExternalBeep,
          onCheckedChange = { onToggleVoicePrompt() },
          enabled = voiceUsable,
          colors =
              SwitchDefaults.colors(
                  checkedThumbColor = Color.White,
                  checkedTrackColor = StageGreen,
                  uncheckedThumbColor = Color.White,
                  uncheckedTrackColor = Color.White.copy(alpha = 0.2f),
                  uncheckedBorderColor = Color.White.copy(alpha = 0.6f),
              ),
          modifier = Modifier.testTag("voice_prompt_button"),
      )
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
      Text("Start beep", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
      Spacer(Modifier.weight(1f))
      BeepSourceToggle(ui.stageExternalBeep, editable, onSetExternalBeep)
    }

    if (!ui.stageExternalBeep) {
      AppBeepSettings(ui, editable, onSetDelay, onSetBeepVolume, onTestBeep)
    } else {
      // Same height as the App line, so the Start button doesn't jump when switching.
      Box(modifier = Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
        if (ui.includeAudioInStream) {
          Text("No voice or beep from the app. It listens for the RO's timer.", color = Dim, fontSize = 15.sp)
        } else {
          Text(
              "The glasses mic is off. Turn it on in Camera tools so the timer's beep can be heard.",
              color = StageAmber,
              fontSize = 15.sp,
          )
        }
      }
    }

    VoiceCommandsRow(ui, editable, onSetVoiceCommands)

    PrimaryButton(ui, hasActiveDevice, onStartStage, onConnect)

    Row(verticalAlignment = Alignment.CenterVertically) {
      LinkButton(
          text = "Today's stages (${ui.stages.size})",
          onClick = onShowStages,
          modifier = Modifier.testTag("todays_stages_button"),
      )
      Spacer(Modifier.weight(1f))
      LinkButton(
          text = if (toolsShown) "Hide camera tools" else "Camera tools",
          onClick = onToggleTools,
          modifier = Modifier.testTag("camera_tools_button"),
      )
    }
  }
}

/**
 * Voice commands switch, and one line on what to say. The RO's "Are you ready?" starts a stage
 * timed by their timer; the shooter's "Ready" starts one with the app's beep.
 */
@Composable
private fun VoiceCommandsRow(ui: CameraUiState, editable: Boolean, onSet: (Boolean) -> Unit) {
  Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text("Voice commands", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
      Spacer(Modifier.weight(1f))
      Switch(
          checked = ui.stageVoiceCommands,
          onCheckedChange = onSet,
          enabled = editable,
          colors =
              SwitchDefaults.colors(
                  checkedThumbColor = Color.White,
                  checkedTrackColor = StageGreen,
                  uncheckedThumbColor = Color.White,
                  uncheckedTrackColor = Color.White.copy(alpha = 0.2f),
                  uncheckedBorderColor = Color.White.copy(alpha = 0.6f),
              ),
          modifier = Modifier.testTag("voice_commands_switch"),
      )
    }
    if (ui.stageVoiceCommands) {
      val start =
          if (ui.stageExternalBeep) "Starts when the RO asks \"Are you ready?\""
          else "Say \"Ready\" or \"Start\""
      val (text, color) =
          when {
            !ui.includeAudioInStream ->
                "The glasses mic is off. Turn it on in Camera tools to use voice commands." to
                    StageAmber
            !ui.isStreaming && !ui.isSessionActive -> "Listens once the glasses are connected." to Dim
            !ui.voiceListening -> "Opening the glasses mic…" to Dim
            else -> "$start. \"Stop\" stops." to Dim
          }
      Text(text, color = color, fontSize = 15.sp)
    }
  }
}

/** Start stage when the glasses are live; otherwise it connects them or says what is needed. */
@Composable
private fun PrimaryButton(
    ui: CameraUiState,
    hasActiveDevice: Boolean,
    onStartStage: () -> Unit,
    onConnect: () -> Unit,
) {
  val label: String
  val color: Color
  var action: (() -> Unit)? = null
  var tag = "connect_button"
  when {
    ui.isRecording -> {
      label = "RECORDING VIDEO"
      color = Color.Gray
    }
    ui.canStartStage -> {
      // With live view off the camera is off until now; the stage turns it on.
      label = "START STAGE"
      color = StageGreen
      action = onStartStage
      tag = "stage_button"
    }
    ui.isPaused -> {
      label = "PAUSED · TAP YOUR GLASSES"
      color = Color.Gray
    }
    ui.isBusy || ui.hasStream -> {
      label = "CONNECTING…"
      color = Color.Gray
    }
    hasActiveDevice || ui.hasSession -> {
      label = "CONNECT GLASSES"
      color = ConnectBlue
      action = onConnect
    }
    else -> {
      label = "PUT ON YOUR GLASSES"
      color = Color.Gray
    }
  }
  val onClick = action
  Box(
      modifier =
          Modifier.fillMaxWidth()
              .height(88.dp)
              .clip(RoundedCornerShape(24.dp))
              .background(color.copy(alpha = if (onClick != null) 1f else 0.45f))
              .clickable(enabled = onClick != null, role = Role.Button) { onClick?.invoke() }
              .testTag(tag),
      contentAlignment = Alignment.Center,
  ) {
    Text(
        text = label,
        color = Color.White.copy(alpha = if (onClick != null) 1f else 0.75f),
        fontSize = 22.sp,
        fontWeight = FontWeight.ExtraBold,
        textAlign = TextAlign.Center,
    )
  }
}

/**
 * Who gives the start beep: the app (prompt, random delay, beep through the glasses) or the RO's
 * own shot timer (the app only records, and finds the timer's beep in the clip afterwards).
 */
@Composable
private fun BeepSourceToggle(external: Boolean, enabled: Boolean, onSet: (Boolean) -> Unit) {
  Row(
      modifier =
          Modifier.clip(RoundedCornerShape(14.dp))
              .background(Color.White.copy(alpha = 0.12f))
              .padding(3.dp)
              .testTag("beep_source_toggle"),
  ) {
    listOf(false to "App", true to "RO timer").forEach { (value, label) ->
      val selected = external == value
      Box(
          modifier =
              Modifier.heightIn(min = 48.dp)
                  .clip(RoundedCornerShape(11.dp))
                  .background(if (selected) StageGreen else Color.Transparent)
                  .clickable(enabled = enabled && !selected, role = Role.RadioButton) { onSet(value) }
                  .semantics { this.selected = selected }
                  .padding(horizontal = 16.dp),
          contentAlignment = Alignment.Center,
      ) {
        Text(
            label,
            color = Color.White.copy(alpha = if (enabled || selected) 1f else 0.45f),
            fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
      }
    }
  }
}

private fun seconds(ms: Long): String = String.format(java.util.Locale.US, "%.1f", ms / 1000.0)

/**
 * The app beep's random delay range and volume. Folded to one summary line until Adjust is tapped,
 * so the panel stays small over the live view.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppBeepSettings(
    ui: CameraUiState,
    editable: Boolean,
    onSetDelay: (Long, Long, Boolean) -> Unit,
    onSetBeepVolume: (Float, Boolean) -> Unit,
    onTestBeep: () -> Unit,
) {
  var open by rememberSaveable { mutableStateOf(false) }
  val delayText = "Delay ${seconds(ui.stageDelayMinMs)}–${seconds(ui.stageDelayMaxMs)} s"
  val volumeText = "Volume ${(ui.stageBeepVolume * 100).roundToInt()}%"
  Column(modifier = Modifier.testTag("app_beep_settings")) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text("$delayText · $volumeText", color = Dim, fontSize = 15.sp, modifier = Modifier.weight(1f))
      LinkButton(if (open) "Done" else "Adjust", onClick = { open = !open })
    }
    if (open) {
      val sliderColors =
          SliderDefaults.colors(
              thumbColor = Color.White,
              activeTrackColor = StageGreen,
              inactiveTrackColor = Color.White.copy(alpha = 0.25f),
          )
      // With the voice off nothing says "Standby", so the delay runs from the tap.
      Text(
          delayText + if (ui.stageVoicePrompt) " after \"Standby\"" else " after you tap Start",
          color = Color.White,
          fontSize = 15.sp,
      )
      RangeSlider(
          value = (ui.stageDelayMinMs / 1000f)..(ui.stageDelayMaxMs / 1000f),
          onValueChange = { r ->
            onSetDelay((r.start * 1000).roundToLong(), (r.endInclusive * 1000).roundToLong(), false)
          },
          onValueChangeFinished = { onSetDelay(ui.stageDelayMinMs, ui.stageDelayMaxMs, true) },
          valueRange = MIN_DELAY_S..MAX_DELAY_S,
          steps = ((MAX_DELAY_S - MIN_DELAY_S) / 0.5f).roundToInt() - 1,
          enabled = editable,
          colors = sliderColors,
          modifier = Modifier.testTag("delay_slider"),
      )
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(volumeText, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
        LinkButton("Test beep", onClick = onTestBeep)
      }
      Slider(
          value = ui.stageBeepVolume,
          onValueChange = { onSetBeepVolume(it, false) },
          onValueChangeFinished = { onSetBeepVolume(ui.stageBeepVolume, true) },
          valueRange = 0.1f..1f,
          enabled = editable,
          colors = sliderColors,
          modifier = Modifier.testTag("volume_slider"),
      )
    }
  }
}

@Composable
private fun SmallRoundButton(text: String, description: String, enabled: Boolean, onClick: () -> Unit) {
  Box(
      modifier =
          Modifier.size(44.dp)
              .clip(CircleShape)
              .background(Color.White.copy(alpha = if (enabled) 0.22f else 0.08f))
              .clickable(enabled = enabled, onClickLabel = description, role = Role.Button, onClick = onClick),
      contentAlignment = Alignment.Center,
  ) {
    Text(
        text = text,
        color = Color.White.copy(alpha = if (enabled) 1f else 0.45f),
        fontSize = 26.sp,
        fontWeight = FontWeight.Bold,
    )
  }
}

@Composable
private fun LinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  Box(
      modifier =
          modifier
              .heightIn(min = 48.dp)
              .clip(RoundedCornerShape(12.dp))
              .clickable(role = Role.Button, onClick = onClick)
              .padding(horizontal = 8.dp),
      contentAlignment = Alignment.Center,
  ) {
    Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
  }
}

/**
 * Covers the whole screen while a stage is in standby or running. Every touch is swallowed except
 * a press-and-hold on the stop button, so the phone can sit in a pocket.
 */
@Composable
fun StageLockOverlay(ui: CameraUiState, onStop: () -> Unit, modifier: Modifier = Modifier) {
  if (!ui.stageActive) return
  val running = ui.stagePhase == StagePhase.RUNNING
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(Color.Black.copy(alpha = 0.85f))
              // Swallow taps so nothing underneath can be pressed.
              .pointerInput(Unit) { detectTapGestures {} }
              .statusBarsPadding()
              .navigationBarsPadding()
              .padding(24.dp)
              .testTag("stage_lock"),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(Modifier.weight(1f))
    Text(
        stageLabel(ui.stageNumber).uppercase(),
        color = Dim,
        fontSize = 22.sp,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(8.dp))
    val beepAt = ui.stageBeepAtMs
    val external = ui.stageExternalBeep
    if (running && beepAt != null) {
      RunningTimer(beepAt)
    } else {
      Text(
          if (external) "LISTENING" else "STANDBY",
          color = StageAmber,
          fontSize = 56.sp,
          fontWeight = FontWeight.ExtraBold,
      )
    }
    Spacer(Modifier.height(8.dp))
    Text(
        when {
          ui.stageCameraStarting -> "Turning on the glasses camera…"
          running -> "Recording"
          // The clock here is only a guide: the times come from the clip either way.
          external && !ui.includeAudioInStream ->
              "Recording without sound. The glasses mic is off, so this stage can't be timed."
          external ->
              "Recording. Listening for the RO's timer beep. " +
                  "If it isn't heard here, your times still come from the video."
          else -> "Recording. Wait for the beep."
        },
        color = Dim,
        fontSize = 17.sp,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.weight(1f))
    HoldButton(
        // With the RO's timer the run counts even if the beep wasn't heard live, so stopping is
        // never a cancel.
        label = if (running || external) "HOLD TO STOP" else "HOLD TO CANCEL",
        color = if (running || external) StageRed else StageAmber,
        onConfirm = onStop,
    )
    Spacer(Modifier.height(12.dp))
    Text(
        if (ui.voiceListening) "The screen is locked. Say \"Stop\" or hold to stop."
        else "The screen is locked while the stage runs.",
        color = Dim,
        fontSize = 15.sp,
        textAlign = TextAlign.Center,
    )
  }
}

/** Time since the beep. The official time comes from the clip's sound once the stage is stopped. */
@Composable
private fun RunningTimer(beepAtMs: Long) {
  var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
  LaunchedEffect(beepAtMs) {
    while (true) {
      now = SystemClock.elapsedRealtime()
      delay(50L)
    }
  }
  val seconds = (now - beepAtMs).coerceAtLeast(0L) / 1000.0
  Text(
      String.format(java.util.Locale.US, "%.1f", seconds),
      color = TimerYellow,
      fontSize = 84.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
  )
}

/** A button that only fires after being held for [HOLD_MS]; it fills up while held. */
@Composable
private fun HoldButton(label: String, color: Color, onConfirm: () -> Unit, modifier: Modifier = Modifier) {
  val progress = remember { Animatable(0f) }
  val confirm by rememberUpdatedState(onConfirm)
  Box(
      modifier =
          modifier
              .fillMaxWidth()
              .height(128.dp)
              .clip(RoundedCornerShape(28.dp))
              .background(color.copy(alpha = 0.4f))
              .drawBehind {
                drawRect(color, size = Size(size.width * progress.value, size.height))
              }
              .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                      coroutineScope {
                        val fill = launch {
                          progress.animateTo(1f, tween(HOLD_MS, easing = LinearEasing))
                          confirm()
                        }
                        tryAwaitRelease()
                        fill.cancel()
                        progress.snapTo(0f)
                      }
                    },
                )
              }
              // Screen readers can't press and hold, so they get a plain activate action.
              .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label = label) {
                  confirm()
                  true
                }
              }
              .testTag("stage_button"),
      contentAlignment = Alignment.Center,
  ) {
    Text(label, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
  }
}

/** Brief confirmation that a capture landed in the gallery. Auto-hides after 3 seconds. */
@Composable
fun SavedToast(message: String?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
  if (message == null) return
  LaunchedEffect(message) {
    delay(3_000L)
    onDismiss()
  }
  Box(
      modifier =
          modifier
              .clip(RoundedCornerShape(12.dp))
              .background(Color.Black.copy(alpha = 0.75f))
              .clickable(onClick = onDismiss)
              .padding(horizontal = 16.dp, vertical = 10.dp),
  ) {
    Text(text = message, color = Color.White, fontSize = 15.sp)
  }
}

/** Dark backdrop for the times card and the stage list. Tapping it closes them. */
@Composable
private fun Backdrop(onDismiss: () -> Unit, alignment: Alignment, content: @Composable () -> Unit) {
  Box(
      modifier =
          Modifier.fillMaxSize()
              .background(Color.Black.copy(alpha = 0.6f))
              .pointerInput(Unit) { detectTapGestures { onDismiss() } }
              .statusBarsPadding()
              .navigationBarsPadding()
              .padding(12.dp),
      contentAlignment = alignment,
  ) {
    content()
  }
}

/**
 * One stage's times from the clip's sound: total time, shots, first shot, best split and every
 * split, with buttons to open or share the clip and to make the splits video.
 */
@Composable
fun StageResultCard(
    stage: StageResultUi?,
    onDismiss: () -> Unit,
    onMakeSplitsVideo: () -> Unit,
) {
  if (stage == null) return
  val context = LocalContext.current
  Backdrop(onDismiss, Alignment.Center) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(CardBackground)
                // Taps on the card itself don't close it.
                .pointerInput(Unit) { detectTapGestures {} }
                .verticalScroll(rememberScrollState())
                .padding(18.dp)
                .testTag("stage_result"),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stageTitle(stage.name),
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.width(10.dp))
        Text(StageLog.timeOfDay(stage.name), color = Dim, fontSize = 16.sp)
        Spacer(Modifier.weight(1f))
        LinkButton("Close", onDismiss)
      }
      val r = stage.result
      when {
        stage.analyzing -> Message("Timing the stage…")
        r == null -> Message("Couldn't time this stage: the clip has no sound. Keep the mic on to get times.")
        r.beepAt == null -> Message("Couldn't find the beep, so there are no times.")
        else -> ResultBody(r)
      }
      val clip = stage.clip
      if (clip != null && !stage.analyzing) {
        Row(
            modifier = Modifier.padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          CardButton("Open clip", Modifier.weight(1f)) { openVideo(context, clip) }
          CardButton("Share clip", Modifier.weight(1f)) { shareVideo(context, clip) }
        }
        if (r != null && r.beepAt != null && r.count > 0) {
          SplitsVideoRow(stage.name, stage.splitsVideo, onMakeSplitsVideo, context)
        }
      }
    }
  }
}

private fun stageTitle(name: String): String =
    StageLog.stageNumber(name)?.let { stageLabel(it) } ?: name.substringBefore('_')

@Composable
private fun Message(text: String) {
  Text(text, color = Color.White, fontSize = 17.sp, modifier = Modifier.padding(top = 8.dp))
}

/**
 * The splits video: a button to make it, its progress, then buttons to open, share or save it.
 * Save opens Android's "Save to" picker (Downloads, Drive, a USB stick…) and copies it there.
 */
@Composable
private fun SplitsVideoRow(name: String, state: SplitsVideoState, onMake: () -> Unit, context: Context) {
  val scope = rememberCoroutineScope()
  val saved = (state as? SplitsVideoState.Saved)?.uri
  val saveTo =
      rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { dest ->
        if (dest == null || saved == null) return@rememberLauncherForActivityResult
        scope.launch {
          val ok = GallerySaver.copy(context, saved, dest)
          Toast.makeText(
                  context,
                  if (ok) "Splits video saved" else "Couldn't save the splits video",
                  Toast.LENGTH_SHORT,
              )
              .show()
        }
      }
  Column(modifier = Modifier.padding(top = 10.dp).testTag("make_splits_video")) {
    when (state) {
      SplitsVideoState.Idle ->
          CardButton("Make splits video", Modifier.fillMaxWidth(), highlight = true, onClick = onMake)
      is SplitsVideoState.Making -> Message("Making splits video… ${state.percent}%")
      SplitsVideoState.Failed ->
          CardButton(
              "Couldn't make the splits video. Tap to try again",
              Modifier.fillMaxWidth(),
              highlight = true,
              onClick = onMake,
          )
      is SplitsVideoState.Saved -> {
        Text("Splits video saved to Movies/StageCam", color = Dim, fontSize = 15.sp)
        Row(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          CardButton("Open splits video", Modifier.weight(1f), highlight = true) {
            openVideo(context, state.uri)
          }
          CardButton("Share splits video", Modifier.weight(1f), highlight = true) {
            shareVideo(context, state.uri)
          }
        }
        // Plain, not yellow: Open and Share are the usual next steps, this is the extra one.
        CardButton(
            "Save splits video to…",
            Modifier.fillMaxWidth().padding(top = 10.dp).testTag("save_splits_video"),
        ) {
          runCatching { saveTo.launch("${name}_splits.mp4") }
        }
      }
    }
  }
}

@Composable
private fun CardButton(
    text: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    onClick: () -> Unit,
) {
  Box(
      modifier =
          modifier
              .heightIn(min = 52.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(if (highlight) TimerYellow else Color.White.copy(alpha = 0.16f))
              .clickable(role = Role.Button, onClick = onClick)
              .padding(horizontal = 12.dp, vertical = 8.dp),
      contentAlignment = Alignment.Center,
  ) {
    Text(
        text,
        color = if (highlight) Color.Black else Color.White,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun ResultBody(r: StageResult) {
  Text(
      StageResult.fmt(r.total ?: 0.0),
      color = TimerYellow,
      fontSize = 64.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
  )
  Row {
    Stat("SHOTS", r.count.toString(), Modifier.weight(1f))
    Stat("FIRST", StageResult.fmt(r.firstShot), Modifier.weight(1f))
    Stat("BEST SPLIT", StageResult.fmt(r.bestSplit), Modifier.weight(1f))
  }
  if (!r.beepHeard) {
    Text(
        "The glasses didn't hear the beep, so times are from the app's beep and may be off by about 0.2 s.",
        color = StageAmber,
        fontSize = 15.sp,
        modifier = Modifier.padding(top = 6.dp),
    )
  }
  if (r.count == 0) {
    Message("No shots heard.")
    return
  }
  Column(modifier = Modifier.padding(top = 10.dp)) {
    Row {
      Cell("#", 44, color = Dim)
      Cell("TIME", 96, color = Dim)
      Cell("SPLIT", 96, color = Dim)
    }
    val best = r.bestSplit
    r.shots.forEachIndexed { i, t ->
      val split = if (i == 0) null else t - r.shots[i - 1]
      val isBest = split != null && split == best && r.splits.size > 1
      Row {
        Cell((i + 1).toString(), 44, mono = true)
        Cell(StageResult.fmt(t), 96, mono = true)
        Cell(StageResult.fmt(split), 96, mono = true, color = if (isBest) TimerYellow else Color.White)
      }
    }
  }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
  Column(modifier = modifier) {
    Text(label, color = Dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Text(value, color = Color.White, fontSize = 24.sp, fontFamily = FontFamily.Monospace)
  }
}

@Composable
private fun Cell(text: String, widthDp: Int, mono: Boolean = false, color: Color = Color.White) {
  Text(
      text,
      color = color,
      fontSize = 17.sp,
      fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
      modifier = Modifier.width(widthDp.dp).padding(vertical = 3.dp),
  )
}

/** Today's timed stages, newest first. Tap one to see its times again. */
@Composable
fun StageListSheet(
    stages: List<StageResultUi>,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
) {
  Backdrop(onDismiss, Alignment.BottomCenter) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(CardBackground)
                .pointerInput(Unit) { detectTapGestures {} }
                .padding(18.dp)
                .testTag("todays_stages"),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Today's stages", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        LinkButton("Close", onDismiss)
      }
      if (stages.isEmpty()) {
        Message("No stages timed yet today. Each stage shows up here with its times once you stop it.")
      }
      Column(modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
        stages.forEach { stage ->
          Row(
              modifier =
                  Modifier.fillMaxWidth()
                      .heightIn(min = 60.dp)
                      .clip(RoundedCornerShape(12.dp))
                      .clickable(role = Role.Button) { onOpen(stage.name) }
                      .padding(horizontal = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                  stageTitle(stage.name),
                  color = Color.White,
                  fontSize = 18.sp,
                  fontWeight = FontWeight.SemiBold,
              )
              Text(StageLog.timeOfDay(stage.name), color = Dim, fontSize = 14.sp)
            }
            val r = stage.result
            when {
              stage.analyzing -> Text("Timing…", color = Dim, fontSize = 16.sp)
              r == null || r.beepAt == null -> Text("No times", color = Dim, fontSize = 16.sp)
              else -> {
                Text(
                    if (r.count == 1) "1 shot" else "${r.count} shots",
                    color = Dim,
                    fontSize = 15.sp,
                    modifier = Modifier.padding(end = 14.dp),
                )
                Text(
                    StageResult.fmt(r.total ?: 0.0),
                    color = TimerYellow,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                )
              }
            }
          }
        }
      }
    }
  }
}

private fun openVideo(context: Context, uri: Uri) {
  val view =
      Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, "video/mp4")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
  runCatching { context.startActivity(view) }
}

private fun shareVideo(context: Context, uri: Uri) {
  val send =
      Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
  runCatching { context.startActivity(Intent.createChooser(send, "Share")) }
}
