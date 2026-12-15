// StageControls - StageCam's stage-mode row and "saved" toast

package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.VoiceOverOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.CameraUiState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.StagePhase
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.SplitsVideoState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.StageResultUi
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam.StageResult
import kotlinx.coroutines.delay

private val StageGreen = Color(0xFF2E7D32)
private val StageAmber = Color(0xFFF9A825)
private val StageRed = Color(0xFFC62828)

/**
 * [−] Stage 03 [+]  [voice]  [ Start stage ]
 *
 * Start stage begins recording, then plays "Shooter ready… Standby… beep" through the glasses. Tap
 * again to stop; the clip is saved as Stage03_<time>.mp4 and the stage number advances. The voice
 * button turns the spoken prompt off, leaving just the random delay and beep.
 */
@Composable
fun StageRow(
    ui: CameraUiState,
    onStageMinus: () -> Unit,
    onStagePlus: () -> Unit,
    onToggleStage: () -> Unit,
    onToggleVoicePrompt: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val idle = ui.stagePhase == StagePhase.IDLE
  val canStart = ui.isStreaming && !ui.isRecording
  val enabled = if (idle) canStart else true
  val numberEditable = idle && !ui.isRecording

  Row(
      modifier = modifier.fillMaxWidth().alpha(if (ui.hasSession) 1f else 0f),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    SmallRoundButton("−", numberEditable, onStageMinus)
    Text(
        text = String.format(java.util.Locale.US, "Stage %02d", ui.stageNumber),
        color = Color.White,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
    )
    SmallRoundButton("+", numberEditable, onStagePlus)
    VoicePromptButton(on = ui.stageVoicePrompt, enabled = idle, onClick = onToggleVoicePrompt)

    val (label, color) =
        when (ui.stagePhase) {
          StagePhase.IDLE -> "Start stage" to StageGreen
          StagePhase.STANDBY -> "Standby… (tap to cancel)" to StageAmber
          StagePhase.RUNNING -> "Stop stage" to StageRed
        }
    Box(
        modifier =
            Modifier.weight(1f)
                .height(50.dp)
                .clip(RoundedCornerShape(percent = 50))
                .background(color.copy(alpha = if (enabled) 0.9f else 0.3f))
                .clickable(enabled = enabled, onClick = onToggleStage)
                .testTag("stage_button"),
        contentAlignment = Alignment.Center,
    ) {
      Text(
          text = label,
          color = Color.White.copy(alpha = if (enabled) 1f else 0.5f),
          fontSize = 15.sp,
          fontWeight = FontWeight.Bold,
      )
    }
  }
}

@Composable
private fun SmallRoundButton(text: String, enabled: Boolean, onClick: () -> Unit) {
  Box(
      modifier =
          Modifier.size(36.dp)
              .clip(CircleShape)
              .background(Color.White.copy(alpha = if (enabled) 0.18f else 0.08f))
              .clickable(enabled = enabled, onClick = onClick),
      contentAlignment = Alignment.Center,
  ) {
    Text(
        text = text,
        color = Color.White.copy(alpha = if (enabled) 1f else 0.45f),
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
    )
  }
}

/** Voice prompt on/off. Off skips "Shooter ready / Standby"; the random delay and beep still play. */
@Composable
private fun VoicePromptButton(on: Boolean, enabled: Boolean, onClick: () -> Unit) {
  Box(
      modifier =
          Modifier.size(36.dp)
              .clip(CircleShape)
              .background(
                  if (on) Color.White.copy(alpha = if (enabled) 0.18f else 0.08f)
                  else StageRed.copy(alpha = if (enabled) 0.75f else 0.3f),
              )
              .clickable(
                  enabled = enabled,
                  onClickLabel = if (on) "Turn voice prompt off" else "Turn voice prompt on",
                  onClick = onClick,
              )
              .semantics { stateDescription = if (on) "Voice prompt on" else "Voice prompt off" }
              .testTag("voice_prompt_button"),
      contentAlignment = Alignment.Center,
  ) {
    Icon(
        imageVector = if (on) Icons.Filled.RecordVoiceOver else Icons.Filled.VoiceOverOff,
        contentDescription = "Voice prompt",
        tint = Color.White.copy(alpha = if (enabled) 1f else 0.45f),
        modifier = Modifier.size(20.dp),
    )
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
    Text(text = message, color = Color.White, fontSize = 14.sp)
  }
}

private val TimerYellow = Color(0xFFFFCF1A)

/**
 * The stage's times from the clip's sound: total time, shots, first shot, best split and every
 * split. Tap Close to dismiss.
 */
@Composable
fun StageResultCard(
    stage: StageResultUi?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onMakeSplitsVideo: () -> Unit = {},
) {
  if (stage == null) return
  Column(
      modifier =
          modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(16.dp))
              .background(Color(0xF0101216))
              .padding(16.dp)
              .testTag("stage_result"),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(stage.name.substringBefore('_'), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
      Spacer(Modifier.weight(1f))
      Text(
          "Close",
          color = Color.White.copy(alpha = 0.8f),
          fontSize = 15.sp,
          modifier = Modifier.clickable(onClick = onDismiss).padding(6.dp),
      )
    }
    val r = stage.result
    when {
      stage.analyzing -> Text("Timing the stage…", color = Color.White, fontSize = 15.sp)
      r == null ->
          Text(
              "Couldn't time this stage: the clip has no sound. Keep the mic on to get times.",
              color = Color.White,
              fontSize = 15.sp,
          )
      r.beepAt == null -> Text("Couldn't find the beep, so there are no times.", color = Color.White, fontSize = 15.sp)
      else -> {
        ResultBody(r)
        if (r.count > 0 && stage.clip != null) SplitsVideoRow(stage.splitsVideo, onMakeSplitsVideo)
      }
    }
  }
}

/** Button that makes a copy of the clip with the timer and splits drawn on it, then its progress. */
@Composable
private fun SplitsVideoRow(state: SplitsVideoState, onMake: () -> Unit) {
  val text =
      when (state) {
        SplitsVideoState.Idle -> "Make splits video"
        is SplitsVideoState.Making -> "Making splits video… ${state.percent}%"
        SplitsVideoState.Saved -> "Splits video saved to Movies/StageCam"
        SplitsVideoState.Failed -> "Couldn't make the splits video. Tap to try again"
      }
  val tappable = state is SplitsVideoState.Idle || state is SplitsVideoState.Failed
  Text(
      text,
      color = if (tappable) Color.Black else Color.White,
      fontSize = 15.sp,
      fontWeight = FontWeight.SemiBold,
      modifier =
          Modifier.padding(top = 10.dp)
              .fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(if (tappable) TimerYellow else Color.White.copy(alpha = 0.12f))
              .then(if (tappable) Modifier.clickable(onClick = onMake) else Modifier)
              .padding(horizontal = 12.dp, vertical = 10.dp)
              .testTag("make_splits_video"),
  )
}

@Composable
private fun ResultBody(r: StageResult) {
  Text(
      StageResult.fmt(r.total ?: 0.0),
      color = TimerYellow,
      fontSize = 56.sp,
      fontWeight = FontWeight.Bold,
      fontFamily = FontFamily.Monospace,
  )
  Row {
    Stat("SHOTS", r.count.toString())
    Stat("FIRST", StageResult.fmt(r.firstShot))
    Stat("BEST SPLIT", StageResult.fmt(r.bestSplit))
  }
  if (!r.beepHeard) {
    Text(
        "The glasses didn't hear the beep, so times are from the app's beep and may be off by about 0.2 s.",
        color = StageAmber,
        fontSize = 13.sp,
        modifier = Modifier.padding(top = 6.dp),
    )
  }
  if (r.count == 0) {
    Text("No shots heard.", color = Color.White, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
    return
  }
  Column(modifier = Modifier.padding(top = 8.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
    Row {
      val head = Color.White.copy(alpha = 0.6f)
      Cell("#", 36, color = head)
      Cell("TIME", 80, color = head)
      Cell("SPLIT", 80, color = head)
    }
    val best = r.bestSplit
    r.shots.forEachIndexed { i, t ->
      val split = if (i == 0) null else t - r.shots[i - 1]
      val isBest = split != null && split == best && r.splits.size > 1
      Row {
        Cell((i + 1).toString(), 36, mono = true)
        Cell(StageResult.fmt(t), 80, mono = true)
        Cell(StageResult.fmt(split), 80, mono = true, color = if (isBest) TimerYellow else Color.White)
      }
    }
  }
}

@Composable
private fun Stat(label: String, value: String) {
  Column(modifier = Modifier.width(104.dp)) {
    Text(label, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
    Text(value, color = Color.White, fontSize = 20.sp, fontFamily = FontFamily.Monospace)
  }
}

@Composable
private fun Cell(text: String, widthDp: Int, mono: Boolean = false, color: Color = Color.White) {
  Text(
      text,
      color = color,
      fontSize = 15.sp,
      fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
      modifier = Modifier.width(widthDp.dp).padding(vertical = 2.dp),
  )
}
