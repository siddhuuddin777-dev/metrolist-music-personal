/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.recommendations

import androidx.compose.runtime.Immutable
import com.metrolist.shared.model.SongItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.exp
import kotlin.math.ln

const val EARLY_SKIP_THRESHOLD_MS = 8_000L
const val REPEAT_WINDOW_MS = 24L * 60L * 60L * 1_000L
const val MAX_TRACKED_SIGNALS = 600
const val MAX_PLAY_EVENTS_PER_SONG = 12

@Immutable
@Serializable
enum class DayMoodBucket {
    MORNING,
    AFTERNOON,
    EVENING,
    LATE_NIGHT,
    ;

    companion object {
        fun fromHourOfDay(hour: Int): DayMoodBucket =
            when (((hour % 24) + 24) % 24) {
                in 5..11 -> MORNING
                in 12..16 -> AFTERNOON
                in 17..21 -> EVENING
                else -> LATE_NIGHT
            }
    }
}

@Immutable
@Serializable
enum class HomeMoodChip(
    val id: String,
    val title: String,
    val radioQuery: String,
) {
    LATE_NIGHT_CHILL("late_night_chill", "Late-Night Chill", "late night chill ambient lo-fi"),
    HIGH_ENERGY("high_energy", "High Energy", "high energy workout upbeat"),
    FOCUS("focus", "Focus", "focus instrumental study"),
    MOST_REPLAYED("most_replayed", "Most Replayed", "most replayed favorites"),
}

@Immutable
@Serializable
data class SongMicroSignal(
    val songId: String,
    val artistIds: List<String> = emptyList(),
    val title: String = "",
    val affinityScore: Double = 0.0,
    val playCount: Int = 0,
    val earlySkipCount: Int = 0,
    val lateSkipCount: Int = 0,
    val volumeUpCount: Int = 0,
    val queueAddCount: Int = 0,
    val recentPlayTimestampsMs: List<Long> = emptyList(),
    val bucketCounts: Map<DayMoodBucket, Int> = emptyMap(),
    val lastUpdatedMs: Long = 0L,
)

@Immutable
@Serializable
data class TasteBrainSnapshot(
    val signals: Map<String, SongMicroSignal> = emptyMap(),
    val artistAffinity: Map<String, Double> = emptyMap(),
)

/**
 * On-device micro-signal recommendation engine that learns from playback behavior
 * (early vs late skips, 24h repeats, volume-up, queue-add, and time-of-day habits)
 * without requiring network calls or database schema migrations.
 */
class TasteBrainEngine(
    initialSnapshot: TasteBrainSnapshot = TasteBrainSnapshot(),
) {
    private val signals = initialSnapshot.signals.toMutableMap()
    private val artistAffinity = initialSnapshot.artistAffinity.toMutableMap()

    fun snapshot(): TasteBrainSnapshot =
        TasteBrainSnapshot(
            signals = signals.toMap(),
            artistAffinity = artistAffinity.toMap(),
        )

    fun exportJson(): String = json.encodeToString(snapshot())

    fun importJson(raw: String) {
        if (raw.isBlank()) return
        val decoded = runCatching { json.decodeFromString<TasteBrainSnapshot>(raw) }.getOrNull() ?: return
        signals.clear()
        signals.putAll(decoded.signals)
        artistAffinity.clear()
        artistAffinity.putAll(decoded.artistAffinity)
    }

    fun recordListen(
        songId: String,
        artistIds: List<String> = emptyList(),
        title: String = "",
        playedMs: Long,
        durationMs: Long,
        hourOfDay: Int,
        nowMs: Long,
    ) {
        if (songId.isBlank()) return
        val bucket = DayMoodBucket.fromHourOfDay(hourOfDay)
        val completion = if (durationMs > 0L) playedMs.toDouble() / durationMs.toDouble() else 0.0
        val current = signals[songId] ?: SongMicroSignal(songId = songId, artistIds = artistIds, title = title)
        val updatedArtists = if (artistIds.isNotEmpty()) artistIds else current.artistIds
        val updatedTitle = title.ifBlank { current.title }
        val prunedPlays = current.recentPlayTimestampsMs.filter { nowMs - it in 0L..REPEAT_WINDOW_MS }

        val updated =
            when {
                playedMs in 1L until EARLY_SKIP_THRESHOLD_MS -> {
                    adjustArtists(updatedArtists, -1.8)
                    current.copy(
                        artistIds = updatedArtists,
                        title = updatedTitle,
                        affinityScore = (current.affinityScore - 3.0).coerceIn(-15.0, 40.0),
                        earlySkipCount = current.earlySkipCount + 1,
                        recentPlayTimestampsMs = prunedPlays,
                        lastUpdatedMs = nowMs,
                    )
                }

                completion >= 0.80 || (durationMs <= 0L && playedMs >= 60_000L) -> {
                    val repeatBonus = if (prunedPlays.isNotEmpty()) minOf(2.5, prunedPlays.size * 0.9) else 0.0
                    val delta = 2.2 + repeatBonus
                    adjustArtists(updatedArtists, delta * 0.5)
                    val newPlays = (prunedPlays + nowMs).takeLast(MAX_PLAY_EVENTS_PER_SONG)
                    val newBuckets = current.bucketCounts.toMutableMap()
                    newBuckets[bucket] = (newBuckets[bucket] ?: 0) + 1
                    current.copy(
                        artistIds = updatedArtists,
                        title = updatedTitle,
                        affinityScore = (current.affinityScore + delta).coerceIn(-15.0, 40.0),
                        playCount = current.playCount + 1,
                        recentPlayTimestampsMs = newPlays,
                        bucketCounts = newBuckets,
                        lastUpdatedMs = nowMs,
                    )
                }

                playedMs >= EARLY_SKIP_THRESHOLD_MS && completion < 0.60 -> {
                    adjustArtists(updatedArtists, -0.4)
                    current.copy(
                        artistIds = updatedArtists,
                        title = updatedTitle,
                        affinityScore = (current.affinityScore - 0.8).coerceIn(-15.0, 40.0),
                        lateSkipCount = current.lateSkipCount + 1,
                        recentPlayTimestampsMs = prunedPlays,
                        lastUpdatedMs = nowMs,
                    )
                }

                else -> {
                    adjustArtists(updatedArtists, 0.3)
                    val newBuckets = current.bucketCounts.toMutableMap()
                    newBuckets[bucket] = (newBuckets[bucket] ?: 0) + 1
                    current.copy(
                        artistIds = updatedArtists,
                        title = updatedTitle,
                        affinityScore = (current.affinityScore + 0.6).coerceIn(-15.0, 40.0),
                        playCount = current.playCount + 1,
                        recentPlayTimestampsMs = (prunedPlays + nowMs).takeLast(MAX_PLAY_EVENTS_PER_SONG),
                        bucketCounts = newBuckets,
                        lastUpdatedMs = nowMs,
                    )
                }
            }
        putSignal(updated)
    }

    fun recordVolumeUp(
        songId: String,
        artistIds: List<String> = emptyList(),
        nowMs: Long,
    ) {
        if (songId.isBlank()) return
        val current = signals[songId] ?: SongMicroSignal(songId = songId, artistIds = artistIds)
        val updatedArtists = if (artistIds.isNotEmpty()) artistIds else current.artistIds
        adjustArtists(updatedArtists, 0.5)
        putSignal(
            current.copy(
                artistIds = updatedArtists,
                affinityScore = (current.affinityScore + 1.0).coerceIn(-15.0, 40.0),
                volumeUpCount = current.volumeUpCount + 1,
                lastUpdatedMs = nowMs,
            ),
        )
    }

    fun recordQueueAdd(
        songId: String,
        artistIds: List<String> = emptyList(),
        title: String = "",
        nowMs: Long,
    ) {
        if (songId.isBlank()) return
        val current = signals[songId] ?: SongMicroSignal(songId = songId, artistIds = artistIds, title = title)
        val updatedArtists = if (artistIds.isNotEmpty()) artistIds else current.artistIds
        adjustArtists(updatedArtists, 1.0)
        putSignal(
            current.copy(
                artistIds = updatedArtists,
                title = title.ifBlank { current.title },
                affinityScore = (current.affinityScore + 2.0).coerceIn(-15.0, 40.0),
                queueAddCount = current.queueAddCount + 1,
                lastUpdatedMs = nowMs,
            ),
        )
    }

    /**
     * Scores a candidate song given [discoveryLevel] in 0f..1f:
     * 0f = Comfort (strongly favors familiar high-affinity / replayed tracks)
     * 1f = Deep Cuts (boosts low-play-count / unseen songs from liked artists while still penalizing skips)
     */
    fun scoreSong(
        song: SongItem,
        discoveryLevel: Float,
        hourOfDay: Int,
        nowMs: Long,
        moodChip: HomeMoodChip? = null,
    ): Double {
        val discovery = discoveryLevel.coerceIn(0f, 1f).toDouble()
        val familiarity = 1.0 - discovery
        val bucket = DayMoodBucket.fromHourOfDay(hourOfDay)
        val sig = signals[song.id]
        val artistScore = song.artists.mapNotNull { artist -> artist.id?.let(artistAffinity::get) }.average().takeIf { !it.isNaN() } ?: 0.0

        val baseAffinity = sig?.affinityScore ?: 0.0
        val repeatsLast24h = sig?.recentPlayTimestampsMs?.count { nowMs - it in 0L..REPEAT_WINDOW_MS } ?: 0
        val repeatBoost = repeatsLast24h * 1.4
        val bucketBoost = (sig?.bucketCounts?.get(bucket) ?: 0) * 1.1
        val skipPenalty = (sig?.earlySkipCount ?: 0) * 2.4 + (sig?.lateSkipCount ?: 0) * 0.6

        val playCount = sig?.playCount ?: 0
        val noveltyScore = exp(-playCount / 2.2) * 8.0
        val comfortScore = ln(1.0 + playCount) * 4.0 + baseAffinity + repeatBoost + bucketBoost

        val moodBonus =
            when (moodChip) {
                HomeMoodChip.MOST_REPLAYED -> {
                    playCount * 2.5 + repeatsLast24h * 4.0
                }

                HomeMoodChip.LATE_NIGHT_CHILL -> {
                    val text = "${song.title} ${song.album?.name.orEmpty()}".lowercase()
                    val chillHint = if (CHILL_KEYWORDS.any { it in text }) 4.5 else 0.0
                    chillHint + (sig?.bucketCounts?.get(DayMoodBucket.LATE_NIGHT) ?: 0) * 1.8
                }

                HomeMoodChip.HIGH_ENERGY -> {
                    val text = "${song.title} ${song.album?.name.orEmpty()}".lowercase()
                    val energyHint = if (ENERGY_KEYWORDS.any { it in text }) 4.5 else 0.0
                    energyHint + (sig?.bucketCounts?.get(DayMoodBucket.AFTERNOON) ?: 0) * 1.2 + (sig?.volumeUpCount ?: 0) * 1.5
                }

                HomeMoodChip.FOCUS -> {
                    val text = "${song.title} ${song.album?.name.orEmpty()}".lowercase()
                    val focusHint = if (FOCUS_KEYWORDS.any { it in text }) 5.0 else 0.0
                    focusHint + (sig?.bucketCounts?.get(DayMoodBucket.MORNING) ?: 0) * 1.0
                }

                null -> {
                    0.0
                }
            }

        val discoveryArtistBoost = if (playCount == 0 && artistScore > 0.0) artistScore * (0.4 + discovery * 0.6) else artistScore * 0.25
        return (familiarity * comfortScore) + (discovery * noveltyScore) + discoveryArtistBoost + moodBonus - skipPenalty
    }

    fun rankSongs(
        songs: List<SongItem>,
        discoveryLevel: Float,
        hourOfDay: Int,
        nowMs: Long,
        moodChip: HomeMoodChip? = null,
    ): List<SongItem> =
        songs
            .distinctBy { it.id }
            .sortedByDescending { scoreSong(it, discoveryLevel, hourOfDay, nowMs, moodChip) }

    fun buildMoodRadioQueue(
        moodChip: HomeMoodChip,
        candidates: List<SongItem>,
        discoveryLevel: Float,
        hourOfDay: Int,
        nowMs: Long,
        limit: Int = 30,
    ): List<SongItem> {
        val ranked = rankSongs(candidates, discoveryLevel, hourOfDay, nowMs, moodChip)
        val filtered =
            if (moodChip == HomeMoodChip.MOST_REPLAYED) {
                val played = ranked.filter { (signals[it.id]?.playCount ?: 0) > 0 }
                if (played.size >= 3) played else ranked
            } else {
                ranked
            }
        return filtered.take(limit)
    }

    private fun adjustArtists(
        artistIds: List<String>,
        delta: Double,
    ) {
        for (artistId in artistIds) {
            if (artistId.isBlank()) continue
            val updated = ((artistAffinity[artistId] ?: 0.0) + delta).coerceIn(-15.0, 40.0)
            artistAffinity[artistId] = updated
        }
    }

    private fun putSignal(signal: SongMicroSignal) {
        signals[signal.songId] = signal
        if (signals.size > MAX_TRACKED_SIGNALS) {
            val oldest = signals.values.minByOrNull { it.lastUpdatedMs }?.songId
            if (oldest != null) signals.remove(oldest)
        }
    }

    companion object {
        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        private val CHILL_KEYWORDS = listOf("chill", "lo-fi", "lofi", "ambient", "night", "acoustic", "sleep", "slow", "rain", "soft")
        private val ENERGY_KEYWORDS = listOf("remix", "mix", "fast", "pump", "party", "dance", "club", "rock", "hype", "bass", "power")
        private val FOCUS_KEYWORDS = listOf("instrumental", "piano", "study", "focus", "classical", "ambient", "jazz", "beat", "flow")
    }
}
