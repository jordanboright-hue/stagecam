package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandsTest {
  @Test
  fun parsesEachCommand() {
    assertEquals(VoiceCommand.RO_READY, VoiceCommands.parse("are you ready"))
    assertEquals(VoiceCommand.RO_READY, VoiceCommands.parse("[unk] are you ready"))
    assertEquals(VoiceCommand.READY, VoiceCommands.parse("ready"))
    assertEquals(VoiceCommand.READY, VoiceCommands.parse("  Ready "))
    assertEquals(VoiceCommand.START, VoiceCommands.parse("stage cam start"))
    assertEquals(VoiceCommand.STOP, VoiceCommands.parse("[unk] stage cam stop"))
    assertEquals(VoiceCommand.START, VoiceCommands.parse("start"))
    assertEquals(VoiceCommand.STOP, VoiceCommands.parse(" Stop"))
  }

  @Test
  fun plainStartAndStopOnlyCountOnTheirOwn() {
    assertNull(VoiceCommands.parse("[unk] stop"))
    assertNull(VoiceCommands.parse("stop [unk]"))
    assertNull(VoiceCommands.parse("[unk] start"))
  }

  @Test
  fun otherRangeCommandsAreNotReady() {
    assertNull(VoiceCommands.parse("make ready"))
    assertNull(VoiceCommands.parse("standby"))
    assertNull(VoiceCommands.parse("stand by"))
    // The app's own "Shooter ready" prompt, as the phrase list hears it.
    assertNull(VoiceCommands.parse("[unk] ready"))
    assertNull(VoiceCommands.parse("[unk]"))
    assertNull(VoiceCommands.parse(""))
  }

  @Test
  fun grammarListsEveryPhraseThenTheDecoys() {
    assertEquals(
        "[\"are you ready\",\"ready\",\"make ready\",\"standby\",\"stand by\"," +
            "\"stage cam start\",\"stage cam stop\",\"start\",\"stop\"," +
            VoiceCommands.DECOYS.joinToString(",") { "\"$it\"" } +
            ",\"[unk]\"]",
        VoiceCommands.GRAMMAR_JSON,
    )
  }

  @Test
  fun wordsThatSoundLikeACommandHaveADecoy() {
    // Without these on the list, the recognizer answered "stop" for "top", "shop" and "stopped",
    // "start" for "star" and "dot", and "ready" for "red" and "steady".
    for (word in listOf("top", "shop", "stopped", "star", "started", "dot", "red", "steady")) {
      assertTrue(word, word in VoiceCommands.DECOYS)
    }
  }

  @Test
  fun aDecoyIsNeverACommandWord() {
    val commandWords = VoiceCommands.PHRASES.flatMap { it.split(" ") }.toSet()
    VoiceCommands.DECOYS.forEach { word -> assertFalse(word, word in commandWords) }
  }

  @Test
  fun talkAroundACommandWordIsNotACommand() {
    // As the recognizer hears ordinary talk once it has the decoys to answer with.
    assertNull(VoiceCommands.parse("do not stop on the that target"))
    assertNull(VoiceCommands.parse("i am not ready yet"))
    assertNull(VoiceCommands.parse("stop it"))
    assertNull(VoiceCommands.parse("top"))
    assertNull(VoiceCommands.parse("that was a good start"))
  }

  @Test
  fun aCommandSaidAgainStillCounts() {
    assertEquals(VoiceCommand.STOP, VoiceCommands.parse("stop stop stop"))
    assertEquals(VoiceCommand.START, VoiceCommands.parse("start start"))
    assertEquals(VoiceCommand.READY, VoiceCommands.parse("ready ready"))
    assertNull(VoiceCommands.parse("stop start"))
    assertNull(VoiceCommands.parse("start ready stop"))
  }

  private fun act(cmd: VoiceCommand, ro: Boolean, active: Boolean = false, rec: Boolean = false) =
      VoiceCommands.action(cmd, roTimer = ro, stageActive = active, recording = rec)

  @Test
  fun roReadyStartsOnlyWithTheRoTimer() {
    assertEquals(VoiceAction.START_STAGE, act(VoiceCommand.RO_READY, ro = true))
    assertEquals(VoiceAction.NONE, act(VoiceCommand.RO_READY, ro = false))
  }

  @Test
  fun readyStartsOnlyWithTheAppBeep() {
    assertEquals(VoiceAction.START_STAGE, act(VoiceCommand.READY, ro = false))
    assertEquals(VoiceAction.NONE, act(VoiceCommand.READY, ro = true))
  }

  @Test
  fun startWorksWithEitherBeep() {
    assertEquals(VoiceAction.START_STAGE, act(VoiceCommand.START, ro = false))
    assertEquals(VoiceAction.START_STAGE, act(VoiceCommand.START, ro = true))
  }

  @Test
  fun nothingStartsDuringAStageOrARecording() {
    for (cmd in listOf(VoiceCommand.START, VoiceCommand.READY, VoiceCommand.RO_READY)) {
      for (ro in listOf(true, false)) {
        assertEquals(VoiceAction.NONE, act(cmd, ro, active = true, rec = true))
        // A plain video recording isn't stopped or turned into a stage.
        assertEquals(VoiceAction.NONE, act(cmd, ro, active = false, rec = true))
      }
    }
  }

  @Test
  fun stopOnlyStopsAStage() {
    assertEquals(VoiceAction.STOP_STAGE, act(VoiceCommand.STOP, ro = true, active = true, rec = true))
    assertEquals(VoiceAction.STOP_STAGE, act(VoiceCommand.STOP, ro = false, active = true))
    assertEquals(VoiceAction.NONE, act(VoiceCommand.STOP, ro = false))
    assertEquals(VoiceAction.NONE, act(VoiceCommand.STOP, ro = false, rec = true))
  }
}
