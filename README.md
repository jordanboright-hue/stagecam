# StageCam

A personal Android app for Oakley Meta / Ray-Ban Meta glasses, built on Meta's Wearables Device
Access Toolkit (DAT) 1.1.0. Forked from Meta's `CameraAccess` sample.

## What it does

- Connects to your glasses and shows the live camera feed on your phone
- Takes photos and records video, with optional sound from the glasses' microphone
- Saves every capture to the gallery automatically: photos go to `Pictures/StageCam` and videos to `Movies/StageCam`
- **Stage mode:** tap **Start stage** to start recording. The glasses say "Shooter ready… Standby…", wait a random 1–4 seconds, then beep. Tap **Stop stage** to save the clip as `Stage03_<date-time>.mp4`. The stage number then moves to the next stage, and you can change it with − / +.
- Meta SDK analytics and crash reporting are turned off (`ANALYTICS_OPT_OUT`)
- **Stage times:** after a stage is saved, StageCam listens to the clip's sound and shows the total time,
  shot count, first shot, best split and every split. A copy is saved as `Documents/StageCam/Stage03_<date-time>.txt`.
  The detector is ported from the Shot Timer app (`stagecam/ShotDetector.kt`). It looks for StageCam's own 2 kHz
  beep near when the app played it, so the voice prompts and other bays' timers aren't mistaken for it. If the
  glasses' echo cancelling removes the beep from the recording, times are taken from the app's beep instead and
  the result says so. Shots from other bays are ignored because they're much quieter than yours.

## One-time setup

1. Pair the glasses in the **Meta AI** app. Its SDK needs that app installed for pairing and permissions.
2. In Meta AI, open **Settings > App Info** and tap the version number 5 times. Then turn on **Developer Mode**.
3. Install Android Studio (Narwhal 2025.1.1 or newer) with JDK 17+ and Android SDK 36.
4. Open this folder in Android Studio and let Gradle sync. The SDK downloads from Maven Central.
5. In Developer Mode, the app ID and client token can stay blank. To skip a warning, add these lines to `local.properties`:
   ```
   mwdat_application_id=0
   mwdat_client_token=0
   ```
6. Turn on USB debugging on your phone (Android 12+), plug it in, and press **Run**.
7. In the app, tap **Connect my glasses**. Meta AI opens; approve the connection and you're sent back to the app.
   Then tap **Start session**, **Preview**, and record or start a stage.

## Notes / to verify on real hardware

- Stage-mode audio follows Android's audio route. While the glasses mic is recording, prompts use the
  voice-call route so they play in the glasses. If you hear them on the phone instead, turn the mic
  toggle off and test again. `StageTimer.kt` holds the audio settings.
- The beep is 2 kHz so it survives Bluetooth's narrowband call audio. Gunfire will clip the glasses mic,
  so the video sound is only good for timing, not quality.
- Code changes made on top of the sample:
  - `stagecam/GallerySaver.kt`, `stagecam/StageTimer.kt`, `ui/StageControls.kt` (new)
  - `camera/CameraViewModel.kt`, `camera/CameraUiState.kt`, `ui/CameraScreen.kt` (edited)
  - App ID `com.stagecam.app`, URL scheme `stagecam`

## Getting the APK

Every push builds the app on GitHub (Actions tab) and publishes `StageCam.apk` as a pre-release named
`apk-<branch>`. Open it on your phone to install. Builds share one debug key, so each new APK installs over the last.

## Ideas for next versions

- Draw the times on the video, like Shot Timer's overlay
- Start or stop a stage with the glasses' capture button (the SDK's experimental `mwdat-inputs`)
- A match log listing stages, times and clips

Licensed under Meta's sample license (see LICENSE in the SDK repo). DAT usage is subject to the
Meta Wearables Developer Terms.
