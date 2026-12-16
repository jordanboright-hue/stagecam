// VoiceCommands - what StageCam listens for, and what each phrase does
//
// The recognizer (VoiceListener) is held to a short list of phrases, so it can only answer with
// one of them or "[unk]" for anything else. "Make ready" and "Standby" are on the list only so the
// RO saying them isn't heard as a bare "Ready".
//
// Pure Kotlin with no Android calls, so it runs in JVM unit tests.

package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

enum class VoiceCommand {
  /** The RO's "Are you ready?": starts the stage when the RO's timer gives the beep. */
  RO_READY,
  /** The shooter's own "Ready": starts the stage when the app gives the beep. */
  READY,
  /** "StageCam start", either beep. */
  START,
  /** "StageCam stop": stops a stage (or cancels it before the app's beep). */
  STOP,
}

enum class VoiceAction {
  START_STAGE,
  STOP_STAGE,
  NONE,
}

object VoiceCommands {
  /** The phrases the recognizer may answer with. "Stage cam" is how it spells StageCam. */
  val PHRASES =
      listOf(
          "are you ready",
          "ready",
          "make ready",
          "standby",
          "stand by",
          "stage cam start",
          "stage cam stop",
          "[unk]",
      )

  /** [PHRASES] as the JSON list the recognizer takes. */
  val GRAMMAR_JSON: String = PHRASES.joinToString(",", "[", "]") { "\"$it\"" }

  /** The command in one finished utterance, or null. */
  fun parse(text: String): VoiceCommand? {
    val t = text.lowercase().trim().split(Regex("\\s+")).joinToString(" ")
    return when {
      "stage cam stop" in t -> VoiceCommand.STOP
      "stage cam start" in t -> VoiceCommand.START
      "are you ready" in t -> VoiceCommand.RO_READY
      // Only "Ready" said on its own. "Shooter ready" from the app's own prompt, or anything the
      // recognizer couldn't make out before it ("[unk] ready"), doesn't count.
      t == "ready" -> VoiceCommand.READY
      else -> null
    }
  }

  /**
   * What [command] does now. [roTimer]: the RO's timer gives the beep. [stageActive]: a stage is in
   * standby or running. [recording]: any clip is recording (a stage or a plain video).
   */
  fun action(
      command: VoiceCommand,
      roTimer: Boolean,
      stageActive: Boolean,
      recording: Boolean,
  ): VoiceAction {
    val canStart = !stageActive && !recording
    return when (command) {
      VoiceCommand.START -> if (canStart) VoiceAction.START_STAGE else VoiceAction.NONE
      VoiceCommand.RO_READY ->
          if (canStart && roTimer) VoiceAction.START_STAGE else VoiceAction.NONE
      VoiceCommand.READY -> if (canStart && !roTimer) VoiceAction.START_STAGE else VoiceAction.NONE
      VoiceCommand.STOP -> if (stageActive) VoiceAction.STOP_STAGE else VoiceAction.NONE
    }
  }
}
