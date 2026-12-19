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
- **Voice commands** (switch on the main screen): StageCam listens to the glasses mic, offline, for a few
  phrases. With **Start beep: RO timer**, the RO's "Are you ready?" starts the stage. With **App**, say "Ready".
  "Start" (or "StageCam start") works with either, and "Stop" (or "StageCam stop") stops the stage (or cancels it before the app's beep).
  Recognition is Vosk's small English model (`stagecam/VoiceListener.kt`, phrase list in `VoiceCommands.kt`),
  which adds about 50 MB to the APK (the APK only carries 64-bit ARM native code to make up for it). The mic stays open while voice commands are on and the glasses are live.

## One-time setup

1. Pair the glasses in the **Meta AI** app. Its SDK needs that app installed for pairing and permissions.
2. Turn on **Developer Mode** (since Dec 9, 2026 Meta requires a verified developer account first):
   1. Sign in at [Wearables Developer Center](https://wearables.developer.meta.com/devcenter/), accept the Acceptable Use Policy and create an organization.
   2. Verify it. As an individual, use [identity verification](https://wearables.developer.meta.com/docs/develop/verification/identity/) (photo ID + live selfie).
   3. Designate your test account: **Team > Members**, tap **Connect** on your row, enter the email of the Meta account the Meta AI app is signed in to, tap **Get link**, open the link while signed in to that account and accept.
   4. In Meta AI (signed in to that account), open **Settings > App Info**, tap the version number 5 times, turn on the toggle and tap **Enable**.
3. Install Android Studio (Narwhal 2025.1.1 or newer) with JDK 17+ and Android SDK 36.
4. Open this folder in Android Studio and let Gradle sync. The SDK downloads from Maven Central.
5. In Developer Mode the app ID and client token default to `0`, as Meta's guide says for dev builds. For a release-channel build, put the real values from Developer Center in `local.properties` (`mwdat_application_id=...`, `mwdat_client_token=...`) or the `MWDAT_APPLICATION_ID` / `MWDAT_CLIENT_TOKEN` env vars.
6. Turn on USB debugging on your phone (Android 12+), plug it in, and press **Run**.
7. In the app, tap **Connect my glasses**. Meta AI opens; approve the connection and you're sent back to the app.
   Then tap **Start session**, **Preview**, and record or start a stage.

## Notes / to verify on real hardware

- Stage-mode audio follows Android's audio route. While the glasses mic is recording, prompts use the
  voice-call route so they play in the glasses. If you hear them on the phone instead, turn the mic
  toggle off and test again. `StageTimer.kt` holds the audio settings.
- Voice commands are untested on the glasses: how well the mic picks up the RO standing behind you, and
  whether a squadmate's "Are you ready?" starts a recording when you're near the RO (say "Stop").
- The beep is 2 kHz so it survives Bluetooth's narrowband call audio. Gunfire will clip the glasses mic,
  so the video sound is only good for timing, not quality.
- Code changes made on top of the sample:
  - `stagecam/GallerySaver.kt`, `stagecam/StageTimer.kt`, `ui/StageControls.kt` (new)
  - `camera/CameraViewModel.kt`, `camera/CameraUiState.kt`, `ui/CameraScreen.kt` (edited)
  - App ID `com.stagecam.app`, URL scheme `stagecam`

## Getting the APK

Every push builds the app on GitHub (Actions tab). Versions are `v0.NN`, where NN goes up by one
with every merge to main (the app's version name matches, so Settings > Apps shows it too).

- **Main:** published as release `v0.NN` with `StageCam-v0.NN.apk`. The newest is always at
  [Releases > Latest](https://github.com/jordanboright-hue/stagecam/releases/latest).
- **Branches:** published as pre-release `apk-<branch>` with `StageCam-v0.NN-dev.apk`, where NN is the
  number main will reach when that branch merges.

Open the APK on your phone to install. Builds share one debug key, so each new APK installs over the last.

## Ideas for next versions

- Draw the times on the video, like Shot Timer's overlay
- Start or stop a stage with the glasses' capture button (the SDK's experimental `mwdat-inputs`)
- A match log listing stages, times and clips

Licensed under Meta's sample license (see LICENSE in the SDK repo). DAT usage is subject to the
Meta Wearables Developer Terms.
