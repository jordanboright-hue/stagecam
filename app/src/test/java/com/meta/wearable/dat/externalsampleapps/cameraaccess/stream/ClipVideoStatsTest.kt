package com.meta.wearable.dat.externalsampleapps.cameraaccess.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipVideoStatsTest {
  @Test
  fun steadyStreamReportsSizeFpsAndBitrate() {
    val s = ClipVideoStats()
    // 48 frames at 24 fps, 2500 bytes each = 60,000 bytes over 2 s = 240 kbps.
    repeat(48) { i -> s.add(2500, 1_000_000L + i * 1_000_000L / 24, 720, 1280) }
    assertEquals(2.0, s.durationS, 1e-3)
    assertEquals(24.0, s.fps, 0.01)
    assertEquals(240.0, s.kbps, 0.1)
    assertEquals("720x1280", s.mainSize)
    assertEquals("Video from glasses: 720x1280, 24 fps, 240 kbps", s.summary())
  }

  @Test
  fun resolutionDropIsListed() {
    val s = ClipVideoStats()
    repeat(10) { i -> s.add(1000, i * 41_667L, 720, 1280) }
    repeat(30) { i -> s.add(1000, (10 + i) * 41_667L, 504, 896) }
    assertEquals("504x896", s.mainSize)
    assertTrue(s.summary(), s.summary().contains("720x1280 (10 frames), 504x896 (30 frames)"))
  }

  @Test
  fun emptyClip() {
    assertEquals("Video: no frames", ClipVideoStats().summary())
  }
}
