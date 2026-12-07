// StageControls - StageCam's stage-mode row and "saved" toast

package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.CameraUiState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.StagePhase
import kotlinx.coroutines.delay

private val StageGreen = Color(0xFF2E7D32)
private val StageAmber = Color(0xFFF9A825)
private val StageRed = Color(0xFFC62828)

/**
 * [−] Stage 03 [+]  [ Start stage ]
 *
 * Start stage begins recording, then plays "Shooter ready… Standby… beep" through the glasses. Tap
 * again to stop; the clip is saved as Stage03_<time>.mp4 and the stage number advances.
 */
@Composable
fun StageRow(
    ui: CameraUiState,
    onStageMinus: () -> Unit,
    onStagePlus: () -> Unit,
    onToggleStage: () -> Unit,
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
