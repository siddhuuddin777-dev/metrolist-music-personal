/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.network

import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CachingDnsTest {
    @Test
    fun cachesHostUntilTtlExpiresAndEvictsOnFailure() {
        var now = 1_000L
        var lookups = 0
        var shouldFail = false
        val addr = InetAddress.getByAddress("music.youtube.com", byteArrayOf(127, 0, 0, 1))
        val dns =
            CachingDns(
                delegate =
                    object : Dns {
                        override fun lookup(hostname: String): List<InetAddress> {
                            lookups++
                            if (shouldFail) throw UnknownHostException(hostname)
                            return listOf(addr)
                        }
                    },
                ttlMs = 60_000L,
                maxEntries = 2,
                nowMs = { now },
            )

        assertEquals(listOf(addr), dns.lookup("music.youtube.com"))
        assertEquals(listOf(addr), dns.lookup("MUSIC.YOUTUBE.COM"))
        assertEquals(1, lookups)

        now += 61_000L
        assertEquals(listOf(addr), dns.lookup("music.youtube.com"))
        assertEquals(2, lookups)

        now += 61_000L
        shouldFail = true
        assertFailsWith<UnknownHostException> { dns.lookup("music.youtube.com") }
        assertEquals(0, dns.cachedCount())
    }
}
