/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.recommendations

import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TasteBrainEngineTest {
    private fun song(
        id: String,
        title: String,
        artistId: String = "artist_$id",
    ): SongItem =
        SongItem(
            id = id,
            title = title,
            thumbnail = null,
            artists = listOf(ArtistTiny(id = artistId, name = "Artist $artistId")),
            album = null,
        )

    @Test
    fun earlySkipPenalizesMoreThanLateSkip() {
        val engine = TasteBrainEngine()
        val now = 1_700_000_000_000L
        engine.recordListen("early", listOf("a1"), "Early", playedMs = 4_000L, durationMs = 180_000L, hourOfDay = 20, nowMs = now)
        engine.recordListen("late", listOf("a2"), "Late", playedMs = 60_000L, durationMs = 180_000L, hourOfDay = 20, nowMs = now)

        val earlyScore = engine.snapshot().signals.getValue("early").affinityScore
        val lateScore = engine.snapshot().signals.getValue("late").affinityScore
        assertTrue(earlyScore < lateScore, "Expected early skip ($earlyScore) < late skip ($lateScore)")
    }

    @Test
    fun repeatListenWithin24hAndPositiveSignalsBoostScore() {
        val engine = TasteBrainEngine()
        val now = 1_700_000_000_000L
        val track = song("fav", "Night Drive", "artist_fav")
        engine.recordListen("fav", listOf("artist_fav"), "Night Drive", playedMs = 175_000L, durationMs = 180_000L, hourOfDay = 23, nowMs = now - 3_600_000L)
        engine.recordListen("fav", listOf("artist_fav"), "Night Drive", playedMs = 180_000L, durationMs = 180_000L, hourOfDay = 23, nowMs = now)
        engine.recordVolumeUp("fav", listOf("artist_fav"), nowMs = now)
        engine.recordQueueAdd("fav", listOf("artist_fav"), "Night Drive", nowMs = now)

        val other = song("other", "Plain Song")
        val ranked = engine.rankSongs(listOf(other, track), discoveryLevel = 0f, hourOfDay = 23, nowMs = now)
        assertEquals("fav", ranked.first().id)
        assertTrue(engine.scoreSong(track, 0f, 23, now) > engine.scoreSong(track, 0f, 10, now))
    }

    @Test
    fun discoverySliderShiftsBetweenComfortAndDeepCuts() {
        val engine = TasteBrainEngine()
        val now = 1_700_000_000_000L
        val familiar = song("fam", "Comfort Hit", "a_shared")
        val deepCut = song("deep", "Hidden Gem", "a_shared")
        repeat(6) { idx ->
            engine.recordListen("fam", listOf("a_shared"), "Comfort Hit", playedMs = 180_000L, durationMs = 180_000L, hourOfDay = 14, nowMs = now - idx * 1000L)
        }
        val comfortOrder = engine.rankSongs(listOf(deepCut, familiar), discoveryLevel = 0f, hourOfDay = 14, nowMs = now)
        val deepCutOrder = engine.rankSongs(listOf(familiar, deepCut), discoveryLevel = 1f, hourOfDay = 14, nowMs = now)
        assertEquals("fam", comfortOrder.first().id)
        assertEquals("deep", deepCutOrder.first().id)
    }

    @Test
    fun moodRadioQueueAndJsonPersistenceWork() {
        val engine = TasteBrainEngine()
        val now = 1_700_000_000_000L
        val chill = song("chill", "Late Night Lo-Fi Ambient")
        val energy = song("energy", "Club Remix Dance")
        val json = engine.apply {
            recordListen("chill", listOf("ac"), chill.title, playedMs = 180_000L, durationMs = 180_000L, hourOfDay = 23, nowMs = now)
        }.exportJson()

        val restored = TasteBrainEngine()
        restored.importJson(json)
        val chillQueue = restored.buildMoodRadioQueue(HomeMoodChip.LATE_NIGHT_CHILL, listOf(energy, chill), 0.2f, 23, now)
        val energyQueue = restored.buildMoodRadioQueue(HomeMoodChip.HIGH_ENERGY, listOf(chill, energy), 0.8f, 15, now)
        assertEquals("chill", chillQueue.first().id)
        assertEquals("energy", energyQueue.first().id)
    }
}
