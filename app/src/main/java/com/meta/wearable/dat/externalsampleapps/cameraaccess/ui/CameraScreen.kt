/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the license found in the
 * LICENSE file in the root directory of this source tree.
 */

// CameraScreen - DAT camera capture screen
//
// A full-bleed camera preview with controls overlaid on a scrim. Walks the SDK's camera lifecycle
// as explicit steps (Start Session -> Start Preview -> Capture / Record -> Stop Preview -> End
// Session) and shows the live DeviceSessionState / StreamState so the state machine is legible.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.AndroidExternalSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.R
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.CameraUiState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.camera.CameraViewModel
import com.meta.wearable.dat.externalsampleapps.cameraaccess.wearables.WearablesViewModel

// Scrims behind the top/bottom bars so the white controls stay legible over the live feed. Hoisted
// so they're allocated once instead of on every bar recomposition (the recording timer ticks).
private val TopScrimBrush =
    Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent))
private val BottomScrimBrush =
    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)))
private const val PREVIEW_ASPECT_RATIO = 9f / 16f

// External-sample import rules require Android resources here; Meta-only Compose localization APIs
// are not allowed.
private enum class RequiredUpdateType {
  FIRMWARE,
  DAT_APP,
}

@Composable
fun CameraScreen(
    wearablesViewModel: WearablesViewModel,
    onRequestWearablesPermission: suspend (Permission) -> PermissionStatus,
    onRequestRecordAudioPermission: suspend () -> Boolean,
    modifier: Modifier = Modifier,
    cameraViewModel: CameraViewModel = viewModel(
        factory =
            CameraViewModel.Factory(
                application = (LocalActivity.current as ComponentActivity).application,
                wearablesViewModel = wearablesViewModel,
            ),
    ),
) {
  val ui by cameraViewModel.uiState.collectAsStateWithLifecycle()
  val wearablesUi by wearablesViewModel.uiState.collectAsStateWithLifecycle()
  val activity = LocalActivity.current
  var showMenu by remember { mutableStateOf(false) }
  var showStartStream by remember { mutableStateOf(false) }
  var showTools by remember { mutableStateOf(false) }
  var showStages by remember { mutableStateOf(false) }

  val requiredUpdate =
      when {
        ui.isDATAppUpdateRequired -> RequiredUpdateType.DAT_APP
        wearablesUi.isFirmwareUpdateRequired -> RequiredUpdateType.FIRMWARE
        else -> null
      }

  LaunchedEffect(ui.isDATAppUpdateRequired) {
    if (ui.isDATAppUpdateRequired) showStartStream = false
  }

  // StageCam: keep the screen awake while a stage runs, so the hold-to-stop button is there when
  // the phone comes back out of the pocket.
  val view = LocalView.current
  DisposableEffect(ui.stageActive) {
    view.keepScreenOn = ui.stageActive
    onDispose { view.keepScreenOn = false }
  }
  // Back closes the stage list or times card, and does nothing while a stage runs.
  BackHandler(enabled = showStages || ui.stageResult != null) {
    if (ui.stageResult != null) cameraViewModel.dismissStageResult() else showStages = false
  }
  BackHandler(enabled = ui.stageActive) {}

  Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
    PreviewBackground(
        ui = ui,
        hasActiveDevice = wearablesUi.hasActiveDevice,
        requiredUpdate = requiredUpdate,
        onSurfaceChanged = cameraViewModel::setSurface,
    )

    Column(modifier = Modifier.fillMaxSize()) {
      TopBar(
          ui = ui,
          hasActiveDevice = wearablesUi.hasActiveDevice,
          isDisconnectEnabled = wearablesUi.registrationState == RegistrationState.REGISTERED,
          showMenu = showMenu,
          onToggleMenu = { showMenu = !showMenu },
          onDismissMenu = { showMenu = false },
          onConnect = {
            showMenu = false
            cameraViewModel.connect()
          },
          onEndSession = {
            showMenu = false
            cameraViewModel.endSession()
          },
          onDisconnect = {
            activity?.let { wearablesViewModel.startUnregistration(it) }
            showMenu = false
          },
      )

      Spacer(modifier = Modifier.weight(1f))

      BottomBar(
          ui = ui,
          requiredUpdate = requiredUpdate,
          hasActiveDevice = wearablesUi.hasActiveDevice,
          showTools = showTools || ui.isRecording,
          onConnect = cameraViewModel::connect,
          onShowStages = { showStages = true },
          onToggleTools = { showTools = !showTools },
          onStartPreview = { cameraViewModel.setLiveView(true) },
          onStopPreview = { cameraViewModel.setLiveView(false) },
          onCapturePhoto = cameraViewModel::capturePhoto,
          onToggleRecording = { cameraViewModel.toggleRecording(onRequestRecordAudioPermission) },
          onToggleMic = cameraViewModel::toggleMic,
          onToggleStage = { cameraViewModel.toggleStage(onRequestRecordAudioPermission) },
          onStageMinus = { cameraViewModel.changeStageNumber(-1) },
          onStagePlus = { cameraViewModel.changeStageNumber(1) },
          onToggleVoicePrompt = cameraViewModel::toggleStageVoicePrompt,
          onSetExternalBeep = cameraViewModel::setStageExternalBeep,
          onSetVoiceCommands = {
            cameraViewModel.setStageVoiceCommands(it, onRequestRecordAudioPermission)
          },
          onSetDelay = cameraViewModel::setStageDelay,
          onSetBeepVolume = cameraViewModel::setStageBeepVolume,
          onTestBeep = cameraViewModel::testStageBeep,
          onUpdateFirmware = { activity?.let { wearablesViewModel.openFirmwareUpdate(it) } },
          onUpdateDATApp = {
            if (activity?.let { wearablesViewModel.openDATGlassesAppUpdate(it) } == true) {
              showStartStream = true
            }
          },
          showStartStream = showStartStream,
          onStartStream = cameraViewModel::retrySession,
      )
    }

    SavedToast(
        message = ui.savedMessage,
        onDismiss = cameraViewModel::dismissSavedMessage,
        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 72.dp),
    )

    ui.activePreview?.let { preview ->
      CapturePreviewScreen(
          preview = preview,
          onDismiss = { cameraViewModel.dismissCapturePreview() },
      )
    }

    if (showStages && !ui.stageActive) {
      StageListSheet(
          stages = ui.stages,
          onOpen = cameraViewModel::openStage,
          onDismiss = { showStages = false },
      )
    }

    StageResultCard(
        stage = ui.stageResult,
        onDismiss = cameraViewModel::dismissStageResult,
        onMakeSplitsVideo = cameraViewModel::makeSplitsVideo,
    )

    // On top of everything: while a stage runs, only press-and-hold on its button does anything.
    StageLockOverlay(
        ui = ui,
        onStop = { cameraViewModel.toggleStage(onRequestRecordAudioPermission) },
    )

    if (ui.showCameraPermissionRedirectConfirm) {
      AlertDialog(
          onDismissRequest = { cameraViewModel.cancelCameraPermissionRedirect() },
          title = { Text(stringResource(R.string.camera_permission_redirect_title)) },
          text = { Text(stringResource(R.string.camera_permission_redirect_message)) },
          confirmButton = {
            TextButton(
                onClick = {
                  cameraViewModel.confirmCameraPermissionRedirect(onRequestWearablesPermission)
                },
            ) {
              Text(stringResource(R.string.camera_permission_continue))
            }
          },
          dismissButton = {
            TextButton(onClick = { cameraViewModel.cancelCameraPermissionRedirect() }) {
              Text(stringResource(R.string.camera_permission_cancel))
            }
          },
      )
    }
  }
}

// MARK: - Preview background

@Composable
private fun PreviewBackground(
    ui: CameraUiState,
    hasActiveDevice: Boolean,
    requiredUpdate: RequiredUpdateType?,
    onSurfaceChanged: (android.view.Surface?) -> Unit,
) {
  val liveDescription = stringResource(R.string.live_preview)
  Box(modifier = Modifier.fillMaxSize()) {
    if (ui.hasStream) {
      AndroidExternalSurface(
          modifier =
              Modifier.align(Alignment.Center)
                  .wrapContentWidth(align = Alignment.CenterHorizontally, unbounded = true)
                  .fillMaxHeight()
                  .aspectRatio(PREVIEW_ASPECT_RATIO, matchHeightConstraintsFirst = true)
                  .semantics { contentDescription = liveDescription },
      ) {
        onSurface { surface, _, _ ->
          onSurfaceChanged(surface)
          surface.onDestroyed { onSurfaceChanged(null) }
        }
      }
    } else if (!ui.isBusy) {
      StatusPlaceholder(
          ui = ui,
          hasActiveDevice = hasActiveDevice,
          requiredUpdate = requiredUpdate,
      )
    }

    // Paused (device-initiated): the surface stays mounted (hasStream is true) so the last frame
    // freezes; dim it and badge it so a held frame reads as intentionally paused, not stalled.
    if (ui.isPaused) {
      Box(
          modifier =
              Modifier.fillMaxSize()
                  .background(Color.Black.copy(alpha = 0.35f))
                  .testTag("paused_overlay"),
          contentAlignment = Alignment.Center,
      ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Icon(
              imageVector = Icons.Filled.Pause,
              contentDescription = null,
              tint = Color.White,
              modifier = Modifier.size(36.dp),
          )
          Spacer(modifier = Modifier.height(8.dp))
          Text(
              text = stringResource(R.string.paused_title),
              color = Color.White,
              fontSize = 20.sp,
              fontWeight = FontWeight.SemiBold,
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
              text = stringResource(R.string.paused_subtitle),
              color = Color.White.copy(alpha = 0.7f),
              fontSize = 15.sp,
              textAlign = TextAlign.Center,
          )
        }
      }
    }

    if ((ui.isBusy || (ui.hasStream && !ui.hasReceivedFirstFrame)) && !ui.isPaused) {
      Box(
          modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
          contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator(color = Color.White)
      }
    }
  }
}

@Composable
private fun StatusPlaceholder(
    ui: CameraUiState,
    hasActiveDevice: Boolean,
    requiredUpdate: RequiredUpdateType?,
) {
  val title: String
  val subtitle: String?
  val showWaitingRow: Boolean
  when {
    !hasActiveDevice -> {
      title = stringResource(R.string.placeholder_put_on_glasses)
      subtitle = null
      showWaitingRow = true
    }
    requiredUpdate != null -> {
      title = stringResource(R.string.update_required_title)
      subtitle =
          stringResource(
              if (requiredUpdate == RequiredUpdateType.DAT_APP) {
                R.string.update_required_dat_app_subtitle
              } else {
                R.string.update_required_subtitle
              },
          )
      showWaitingRow = false
    }
    !ui.hasSession -> {
      title = stringResource(R.string.placeholder_ready_title)
      subtitle = stringResource(R.string.placeholder_ready_subtitle)
      showWaitingRow = false
    }
    ui.isStandby -> {
      title = stringResource(R.string.placeholder_standby_title)
      subtitle = stringResource(R.string.placeholder_standby_subtitle)
      showWaitingRow = false
    }
    else -> {
      title = stringResource(R.string.placeholder_session_started_title)
      subtitle = stringResource(R.string.placeholder_session_started_subtitle)
      showWaitingRow = false
    }
  }

  Column(
      modifier = Modifier.fillMaxSize().padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
  ) {
    Icon(
        painter = painterResource(id = R.drawable.camera_access_icon),
        contentDescription = stringResource(R.string.camera_access_icon_description),
        tint = Color.White,
        modifier = Modifier.size(88.dp),
    )
    Spacer(modifier = Modifier.height(12.dp))
    Text(text = title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    if (subtitle != null) {
      Spacer(modifier = Modifier.height(8.dp))
      Text(text = subtitle, color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp)
    }
    if (showWaitingRow) {
      Spacer(modifier = Modifier.height(12.dp))
      Text(
          text = stringResource(R.string.waiting_for_active_device),
          color = Color.White.copy(alpha = 0.7f),
          fontSize = 14.sp,
      )
    }
  }
}

// MARK: - Top bar

/** One plain status line, and a menu holding the rarely-used session controls. */
@Composable
private fun TopBar(
    ui: CameraUiState,
    hasActiveDevice: Boolean,
    isDisconnectEnabled: Boolean,
    showMenu: Boolean,
    onToggleMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onConnect: () -> Unit,
    onEndSession: () -> Unit,
    onDisconnect: () -> Unit,
) {
  val status: String
  val dotColor: Color
  when {
    ui.isStreaming -> {
      status = stringResource(R.string.status_connected)
      dotColor = AppColor.Green
    }
    ui.isPaused -> {
      status = stringResource(R.string.paused_title)
      dotColor = AppColor.Yellow
    }
    ui.isStandby -> {
      status = stringResource(R.string.status_standby)
      dotColor = AppColor.Green
    }
    ui.hasSession -> {
      status = stringResource(R.string.status_connecting)
      dotColor = AppColor.Yellow
    }
    hasActiveDevice -> {
      status = stringResource(R.string.status_ready)
      dotColor = Color.Gray
    }
    else -> {
      status = stringResource(R.string.status_not_found)
      dotColor = Color.Gray
    }
  }
  Row(
      modifier =
          Modifier.fillMaxWidth()
              .background(TopScrimBrush)
              .statusBarsPadding()
              .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 16.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(modifier = Modifier.size(11.dp).clip(CircleShape).background(dotColor))
    Spacer(modifier = Modifier.width(9.dp))
    Text(
        text = status,
        color = Color.White,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.testTag("status_text"),
    )

    Spacer(modifier = Modifier.weight(1f))

    Box {
      Icon(
          imageVector = Icons.Filled.MoreVert,
          contentDescription = stringResource(R.string.menu_button),
          tint = Color.White,
          modifier =
              Modifier.size(48.dp)
                  .clip(CircleShape)
                  .clickable(onClick = onToggleMenu)
                  .padding(10.dp)
                  .testTag("menu_button"),
      )
      DropdownMenu(expanded = showMenu, onDismissRequest = onDismissMenu) {
        if (ui.hasSession) {
          DropdownMenuItem(
              text = { Text(stringResource(R.string.end_session_button)) },
              onClick = onEndSession,
              enabled = !ui.isBusy,
              modifier = Modifier.testTag("end_session_button"),
          )
        } else {
          DropdownMenuItem(
              text = { Text(stringResource(R.string.start_session_button)) },
              onClick = onConnect,
              enabled = hasActiveDevice && !ui.isBusy,
              modifier = Modifier.testTag("start_session_button"),
          )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.unregister_button_title)) },
            onClick = onDisconnect,
            enabled = isDisconnectEnabled,
        )
        // The SDK's own states, for troubleshooting.
        Text(
            text = "session: ${ui.sessionStateText} · stream: ${ui.streamStateText}",
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
      }
    }
  }
}

// MARK: - Bottom bar

@Composable
private fun BottomBar(
    ui: CameraUiState,
    requiredUpdate: RequiredUpdateType?,
    hasActiveDevice: Boolean,
    showTools: Boolean,
    onConnect: () -> Unit,
    onShowStages: () -> Unit,
    onToggleTools: () -> Unit,
    onStartPreview: () -> Unit,
    onStopPreview: () -> Unit,
    onCapturePhoto: () -> Unit,
    onToggleRecording: () -> Unit,
    onToggleMic: () -> Unit,
    onToggleStage: () -> Unit,
    onStageMinus: () -> Unit,
    onStagePlus: () -> Unit,
    onToggleVoicePrompt: () -> Unit,
    onSetExternalBeep: (Boolean) -> Unit,
    onSetVoiceCommands: (Boolean) -> Unit,
    onSetDelay: (Long, Long, Boolean) -> Unit,
    onSetBeepVolume: (Float, Boolean) -> Unit,
    onTestBeep: () -> Unit,
    onUpdateFirmware: () -> Unit,
    onUpdateDATApp: () -> Unit,
    showStartStream: Boolean,
    onStartStream: () -> Unit,
) {
  Column(
      modifier =
          Modifier.fillMaxWidth()
              .background(BottomScrimBrush)
              .navigationBarsPadding()
              .padding(horizontal = 20.dp, vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (requiredUpdate != null) {
      UpdateRequiredMessage(requiredUpdate = requiredUpdate)
      if (requiredUpdate == RequiredUpdateType.DAT_APP) {
        SwitchButton(
            label =
                stringResource(
                    if (showStartStream) R.string.start_stream_button_title
                    else R.string.update_dat_app_button_title,
                ),
            onClick = if (showStartStream) onStartStream else onUpdateDATApp,
            modifier = Modifier.testTag("dat_app_recovery_button"),
        )
      } else {
        SwitchButton(
            label = stringResource(R.string.update_firmware_button_title),
            onClick = onUpdateFirmware,
        )
      }
    } else {
      // Photo, plain recording, mic and live view are secondary to Stage mode, so they stay out of
      // the way until asked for.
      if (showTools) {
        CaptureRow(
            ui = ui,
            onStartPreview = onStartPreview,
            onStopPreview = onStopPreview,
            onCapturePhoto = onCapturePhoto,
            onToggleRecording = onToggleRecording,
            onToggleMic = onToggleMic,
        )
      }
      StagePanel(
          ui = ui,
          hasActiveDevice = hasActiveDevice,
          toolsShown = showTools,
          onStageMinus = onStageMinus,
          onStagePlus = onStagePlus,
          onToggleVoicePrompt = onToggleVoicePrompt,
          onSetExternalBeep = onSetExternalBeep,
          onSetVoiceCommands = onSetVoiceCommands,
          onSetDelay = onSetDelay,
          onSetBeepVolume = onSetBeepVolume,
          onTestBeep = onTestBeep,
          onStartStage = onToggleStage,
          onConnect = onConnect,
          onShowStages = onShowStages,
          onToggleTools = onToggleTools,
      )
    }
  }
}

@Composable
private fun CaptureRow(
    ui: CameraUiState,
    onStartPreview: () -> Unit,
    onStopPreview: () -> Unit,
    onCapturePhoto: () -> Unit,
    onToggleRecording: () -> Unit,
    onToggleMic: () -> Unit,
) {
  // previewActive mirrors iOS `previewIsActive`: live, recording, or tearing down. PAUSED is
  // excluded, so while paused the pill reverts to the (inert) start affordance instead of a live
  // stop button — the paused stream can't be torn down from here.
  // StageCam: the pill is the remembered Live view setting. Off, the glasses camera is off between
  // stages to save battery.
  val previewActive = ui.liveView
  // Starting the live view also starts a session if there isn't one yet.
  val previewDisabled = ui.isRecording || ui.isBusy || ui.stageActive
  val captureEnabled = ui.isStreaming
  val micEnabled = (ui.isStreaming || ui.isSessionActive) && !ui.isRecording
  val recordEnabled = ui.isStreaming || ui.isRecording

  Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
  ) {
    // Preview pill (gateway).
    CapturePill(
        modifier =
            Modifier.weight(1f)
                .testTag(if (previewActive) "stop_preview_button" else "start_preview_button"),
        icon = if (previewActive) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
        label = stringResource(R.string.preview_label),
        contentDescription =
            if (previewActive) stringResource(R.string.stop_preview)
            else stringResource(R.string.start_preview),
        enabled = !previewDisabled,
        onClick = { if (previewActive) onStopPreview() else onStartPreview() },
    )

    // Photo capture.
    CircleIconButton(
        modifier = Modifier.testTag("capture_button"),
        icon = Icons.Filled.PhotoCamera,
        contentDescription = stringResource(R.string.capture_photo),
        enabled = captureEnabled,
        onClick = onCapturePhoto,
    )

    // Record / stop, morphing into a live timer.
    RecordPill(
        modifier = Modifier.weight(1f).testTag("record_button"),
        isRecording = ui.isRecording,
        elapsedSeconds = ui.recordingElapsedSeconds,
        enabled = recordEnabled,
        onClick = onToggleRecording,
    )

    // Sound-in-video toggle.
    CircleIconButton(
        modifier = Modifier.testTag("mic_toggle"),
        icon = if (ui.includeAudioInStream) Icons.Filled.Mic else Icons.Filled.MicOff,
        contentDescription =
            if (ui.includeAudioInStream) stringResource(R.string.mic_on)
            else stringResource(R.string.mic_off),
        enabled = micEnabled,
        tint = if (ui.includeAudioInStream) Color.White else Color.White.copy(alpha = 0.45f),
        onClick = onToggleMic,
    )
  }
}

@Composable
private fun CapturePill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
  Row(
      modifier =
          modifier
              .height(50.dp)
              .clip(RoundedCornerShape(percent = 50))
              .background(Color.White.copy(alpha = if (enabled) 0.18f else 0.08f))
              .clickable(enabled = enabled, onClick = onClick)
              .semantics { this.contentDescription = contentDescription }
              .padding(horizontal = 12.dp),
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = if (enabled) Color.White else Color.White.copy(alpha = 0.45f),
        modifier = Modifier.size(20.dp),
    )
    Spacer(modifier = Modifier.width(8.dp))
    Text(
        text = label,
        color = if (enabled) Color.White else Color.White.copy(alpha = 0.45f),
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
    )
  }
}

@Composable
private fun RecordPill(
    isRecording: Boolean,
    elapsedSeconds: Long,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val background =
      if (isRecording) AppColor.RecordAccent.copy(alpha = 0.5f)
      else Color.White.copy(alpha = if (enabled) 0.18f else 0.08f)
  Row(
      modifier =
          modifier
              .height(50.dp)
              .clip(RoundedCornerShape(percent = 50))
              .background(background)
              .clickable(enabled = enabled, onClick = onClick),
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
  ) {
    if (isRecording) {
      Icon(
          imageVector = Icons.Filled.Stop,
          contentDescription = stringResource(R.string.stop_recording),
          tint = Color.White,
          modifier = Modifier.size(20.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      val minutes = elapsedSeconds / 60
      val seconds = elapsedSeconds % 60
      Text(
          text = String.format(java.util.Locale.ROOT, "%02d:%02d", minutes, seconds),
          color = Color.White,
          fontSize = 15.sp,
          fontWeight = FontWeight.SemiBold,
          fontFamily = FontFamily.Monospace,
          modifier = Modifier.testTag("recording_indicator"),
      )
    } else {
      Icon(
          imageVector = Icons.Filled.Videocam,
          contentDescription = stringResource(R.string.record_video),
          tint = if (enabled) AppColor.RecordAccent else Color.White.copy(alpha = 0.45f),
          modifier = Modifier.size(20.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
          text = stringResource(R.string.record_label),
          color = if (enabled) Color.White else Color.White.copy(alpha = 0.45f),
          fontSize = 15.sp,
          fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

@Composable
private fun CircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
) {
  Box(
      modifier =
          modifier
              .size(50.dp)
              .clip(CircleShape)
              .background(Color.White.copy(alpha = if (enabled) 0.18f else 0.08f))
              .clickable(enabled = enabled, onClick = onClick),
      contentAlignment = Alignment.Center,
  ) {
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = if (enabled) tint else Color.White.copy(alpha = 0.45f),
        modifier = Modifier.size(22.dp),
    )
  }
}

@Composable
private fun UpdateRequiredMessage(
    requiredUpdate: RequiredUpdateType,
    modifier: Modifier = Modifier,
) {
  Row(
      modifier =
          modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(20.dp))
              .background(AppColor.UpdateRequiredBackground)
              .padding(16.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top,
  ) {
    Icon(
        imageVector = Icons.Filled.Warning,
        contentDescription = null,
        tint = AppColor.UpdateRequiredForeground,
        modifier = Modifier.size(24.dp),
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
          text = stringResource(R.string.update_required_title),
          color = AppColor.UpdateRequiredForeground,
          fontWeight = FontWeight.SemiBold,
          fontSize = 16.sp,
      )
      Text(
          text =
              stringResource(
                  if (requiredUpdate == RequiredUpdateType.DAT_APP) {
                    R.string.update_required_dat_app_message
                  } else {
                    R.string.update_required_firmware_message
                  },
              ),
          color = AppColor.UpdateRequiredForeground,
          fontSize = 15.sp,
      )
    }
  }
}
