/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.metrolist.shared.settings.Settings
import java.io.File

private const val DEFAULT_SIMPLE_CACHE_MAX_BYTES = 256L * 1024L * 1024L
private const val SIMPLE_CACHE_DIR_NAME = "audio_stream_cache"

/**
 * Bounded LRU ExoPlayer SimpleCache singleton for non-range HTTP audio streams,
 * ensuring replaying or scrubbing back reuses cached bytes instead of re-downloading.
 */
@OptIn(UnstableApi::class)
internal object PlaybackSimpleCache {
    @Volatile
    private var instance: SimpleCache? = null

    @Volatile
    private var currentBudgetBytes: Long = -1L

    fun maxBytesForSetting(maxSongCacheSizeMb: Int = Settings.shared.maxSongCacheSize): Long =
        when {
            maxSongCacheSizeMb == 0 -> 0L
            maxSongCacheSizeMb < 0 -> DEFAULT_SIMPLE_CACHE_MAX_BYTES
            else -> minOf(maxSongCacheSizeMb.toLong() * 1024L * 1024L, DEFAULT_SIMPLE_CACHE_MAX_BYTES)
        }

    fun get(context: Context): SimpleCache? {
        val budget = maxBytesForSetting()
        if (budget <= 0L) return null
        val existing = instance
        if (existing != null && currentBudgetBytes == budget) return existing
        return synchronized(this) {
            val cached = instance
            if (cached != null && currentBudgetBytes == budget) return cached
            cached?.let { runCatching { it.release() } }
            val dir = File(context.applicationContext.cacheDir, SIMPLE_CACHE_DIR_NAME)
            val created =
                runCatching {
                    SimpleCache(
                        dir,
                        LeastRecentlyUsedCacheEvictor(budget),
                        StandaloneDatabaseProvider(context.applicationContext),
                    )
                }.getOrNull()
            instance = created
            currentBudgetBytes = if (created != null) budget else -1L
            created
        }
    }

    fun wrapDataSourceFactory(
        context: Context,
        upstream: DataSource.Factory,
    ): DataSource.Factory {
        val cache = get(context) ?: return upstream
        return CacheDataSource
            .Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun release() {
        synchronized(this) {
            instance?.let { runCatching { it.release() } }
            instance = null
            currentBudgetBytes = -1L
        }
    }
}
