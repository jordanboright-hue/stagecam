package com.meta.wearable.dat.externalsampleapps.cameraaccess.stagecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
  fun grammarListsEveryPhrase() {
    assertEquals(
        "[\"are you ready\",\"ready\",\"make ready\",\"standby\",\"stand by\"," +
            "\"stage cam start\",\"stage cam stop\",\"start\",\"stop\",\"[unk]\"]",
        VoiceCommands.GRAMMAR_JSON,
    )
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
