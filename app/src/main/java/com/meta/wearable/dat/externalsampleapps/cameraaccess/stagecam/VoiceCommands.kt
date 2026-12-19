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
  /** "Start" or "StageCam start", either beep. */
  START,
  /** "Stop" or "StageCam stop": stops a stage (or cancels it before the app's beep). */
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
          "start",
          "stop",
          "[unk]",
      )

  /**
   * Words the recognizer may also answer with, none of them a command. It can only answer with
   * words it was given, so with the phrases alone it hears the nearest one in ordinary talk: "top",
   * "shop" and "stopped" came out as "stop", "star" and "dot" as "start", "red" and "steady" as
   * "ready", and "I am not ready yet" as "are you ready". Given the sound-alikes and the common
   * words said around them, it answers with those instead, and [parse] ignores them.
   */
  val DECOYS: List<String> =
      ("top stopped stuff shop step stock star started starts dot spot steady red already not yet " +
              "get it on the that a to go good shot shoot one two no yes okay nice reload clear " +
              "down range target finished unload show hammer holster i am is was we he do don't " +
              "can will over there here right left up move moving more last first time run")
          .split(" ")

  /** [PHRASES] and [DECOYS] as the JSON list the recognizer takes ("[unk]" stays last). */
  val GRAMMAR_JSON: String =
      (PHRASES.filter { it != "[unk]" } + DECOYS + "[unk]").joinToString(",", "[", "]") { "\"$it\"" }

  /** The command in one finished utterance, or null. */
  fun parse(text: String): VoiceCommand? {
    val t = text.lowercase().trim().split(Regex("\\s+")).joinToString(" ")
    return when {
      "stage cam stop" in t -> VoiceCommand.STOP
      "stage cam start" in t -> VoiceCommand.START
      "are you ready" in t -> VoiceCommand.RO_READY
      // Only "Ready" said on its own. "Shooter ready" from the app's own prompt, or anything the
      // recognizer couldn't make out before it ("[unk] ready"), doesn't count.
      // Said again in one breath ("Stop! Stop!") still counts.
      only(t, "ready") -> VoiceCommand.READY
      // Plain "Start" / "Stop", also only on their own, so "stop" in the middle of talking (or
      // "[unk] stop") doesn't end a stage.
      only(t, "start") -> VoiceCommand.START
      only(t, "stop") -> VoiceCommand.STOP
      else -> null
    }
  }

  /** [text] is [word] and nothing else, once or said again. */
  private fun only(text: String, word: String) = text.split(" ").all { it == word }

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
