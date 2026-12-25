/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

import androidx.media3.exoplayer.DefaultLoadControl
import com.metrolist.android.glyph.GLYPH_BAR_LED_COUNT
import com.metrolist.android.glyph.GlyphBarFrameMapper
import com.metrolist.shared.equalizer.EqualizerConfiguration
import com.metrolist.shared.playback.PLAYBACK_PRE_CACHE_BYTES
import com.metrolist.shared.playback.PLAYBACK_PRE_CACHE_DELAY_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFastStartTest {
    @Test
    fun fastStartLoadControlUsesBalanced1sAnd2sDefaults() {
        assertEquals(1_000, FAST_START_BUFFER_FOR_PLAYBACK_MS)
        assertEquals(2_000, FAST_START_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
        assertEquals(10_000, BALANCED_MIN_BUFFER_MS)
        assertEquals(20_000, BALANCED_MAX_BUFFER_MS)
        val loadControl = createPlaybackLoadControl()
        val clazz = DefaultLoadControl::class.java
        assertEquals(1_000_000L, clazz.getDeclaredField("bufferForPlaybackUs").apply { isAccessible = true }.getLong(loadControl))
        assertEquals(2_000_000L, clazz.getDeclaredField("bufferForPlaybackAfterRebufferUs").apply { isAccessible = true }.getLong(loadControl))
        assertEquals(10_000_000L, clazz.getDeclaredField("minBufferUs").apply { isAccessible = true }.getLong(loadControl))
        assertEquals(20_000_000L, clazz.getDeclaredField("maxBufferUs").apply { isAccessible = true }.getLong(loadControl))
    }

    @Test
    fun nextTrackPreCacheTargets512KbPromptly() {
        assertEquals(512L * 1024L, PLAYBACK_PRE_CACHE_BYTES)
        assertEquals(1_000L, PLAYBACK_PRE_CACHE_DELAY_MS)
    }

    @Test
    fun audioOffloadTurnsOffOnlyWhenGlyphVisualizerIsActivelyRunning() {
        val identityEq = EqualizerConfiguration(profile = null, preampDb = 0.0)
        val offloadWhenGlyphOff =
            AudioOffloadEligibility(
                equalizer = identityEq,
                normalizationGain = 1f,
                skipSilence = false,
                speed = 1f,
                pitch = 1f,
                crossfade = false,
                meterActive = false,
                audioResourceAvailable = true,
                glyphVisualizerActive = false,
            )
        val offloadWhenGlyphOn = offloadWhenGlyphOff.copy(glyphVisualizerActive = true)
        assertTrue(offloadWhenGlyphOff.canOffload)
        assertFalse(offloadWhenGlyphOn.canOffload)
    }

    @Test
    fun glyphFrameMapperProduces63NormalizedLeds() {
        val leds = GlyphBarFrameMapper.mapToLeds(floatArrayOf(0f, 0.5f, 1f))
        assertEquals(GLYPH_BAR_LED_COUNT, leds.size)
        assertEquals(0, leds[GLYPH_BAR_LED_COUNT / 2])
        assertEquals(4095, leds.first())
        assertEquals(4095, leds.last())
    }

    @Test
    fun simpleCacheBudgetRespectsZeroAnd256MbCap() {
        assertEquals(0L, PlaybackSimpleCache.maxBytesForSetting(0))
        assertEquals(256L * 1024L * 1024L, PlaybackSimpleCache.maxBytesForSetting(-1))
        assertEquals(128L * 1024L * 1024L, PlaybackSimpleCache.maxBytesForSetting(128))
        assertEquals(256L * 1024L * 1024L, PlaybackSimpleCache.maxBytesForSetting(2048))
    }

    @Test
    fun glyphSixBandEnergyMapperPoolsSpectrumPeaksForPhone4a() {
        val spectrum = FloatArray(12) { idx -> if (idx in 0..1) 1f else if (idx in 10..11) 0.5f else 0f }
        val bands = GlyphBarFrameMapper.mapTo6BandEnergy(spectrum)
        assertEquals(6, bands.size)
        assertEquals(4095, bands[0])
        assertEquals(0, bands[2])
        assertEquals(2048, bands[5])
        assertTrue(GlyphBarFrameMapper.mapTo6BandEnergy(FloatArray(0)).all { it == 0 })
    }

    @Test
    fun glyphVisualizerControllerTracksOverrideAndClearsCleanly() {
        val controller = com.metrolist.android.glyph.GlyphBarVisualizerController
        controller.setActivelyRunningForTest(true)
        assertTrue(controller.isActivelyRunning.value)
        controller.clearTestOverride()
        assertFalse(controller.isActivelyRunning.value)
    }
}
