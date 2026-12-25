/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

import com.metrolist.shared.equalizer.BOULT_Z60_DEFAULT_DELAY_MS
import com.metrolist.shared.equalizer.BOULT_Z60_PROFILE_ID
import com.metrolist.shared.equalizer.BluetoothEqProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

class MusicServiceInitOrderTest {
    @Test
    fun musicServiceExposesExpectedLateinitLifecycleFields() {
        val fieldNames = MusicService::class.java.declaredFields.map { it.name }.toSet()
        val expected =
            listOf(
                "player",
                "castManager",
                "playbackRestoreJob",
                "automotiveLibrary",
                "scrobbleManager",
                "syncPlayback",
                "listeningHistory",
                "sleepTimerController",
                "queueCoordinator",
                "transitions",
                "videoMode",
                "bluetoothProfileManager",
            )
        expected.forEach { name ->
            assertTrue("Missing expected MusicService field: $name", name in fieldNames)
        }
        val onCreate = MusicService::class.java.getMethod("onCreate")
        val onDestroy = MusicService::class.java.getDeclaredMethod("onDestroy")
        assertTrue(Modifier.isPublic(onCreate.modifiers))
        assertTrue(Modifier.isPublic(onDestroy.modifiers))
    }

    @Test
    fun bluetoothEqMatchesBoultAndGoBoultZ60Profiles() {
        val defaults = BluetoothEqProfiles.decode("")
        val boult = BluetoothEqProfiles.matchForDevice("Boult Audio Z60", defaults)
        val goBoult = BluetoothEqProfiles.matchForDevice("GOBOULT Z60 Pro", defaults)
        val unrelated = BluetoothEqProfiles.matchForDevice("Car Audio", defaults)

        assertNotNull(boult)
        assertNotNull(goBoult)
        assertNull(unrelated)
        assertEquals(BOULT_Z60_PROFILE_ID, boult?.id)
        assertEquals(10, boult?.equalizerProfile?.bands?.size)
        assertEquals(BOULT_Z60_DEFAULT_DELAY_MS, boult?.audioDelayCompensationMs)
    }
}
