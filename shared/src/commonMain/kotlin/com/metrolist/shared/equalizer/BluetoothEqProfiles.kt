/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.equalizer

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val BOULT_Z60_PROFILE_ID = "bt_preset_boult_z60"
const val BOULT_Z60_DEFAULT_DELAY_MS = 140

@Immutable
@Serializable
data class BluetoothDeviceEqProfile(
    val id: String,
    val displayName: String,
    val matchTokens: List<String>,
    val equalizerProfile: EqualizerProfile,
    val lateNightNormalization: Boolean = false,
    val audioDelayCompensationMs: Int = 0,
    val autoResumeOnConnect: Boolean = false,
)

object BluetoothEqProfiles {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    /**
     * Default 10-band clarity profile tuned for Boult / GOBOULT Z60 earbuds:
     * gently tames sub/mid-bass bloat (60-125 Hz), keeps midrange clean,
     * and lifts upper-mid vocal/detail presence (2-8 kHz) without harshness.
     */
    fun defaultBoultZ60Profile(): BluetoothDeviceEqProfile {
        val gains = listOf(-1.5, -2.0, -1.0, 0.5, 1.0, 2.0, 2.5, 2.0, 1.0, 0.5)
        val frequencies = listOf(31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
        val bands =
            frequencies.zip(gains).map { (freq, gain) ->
                ParametricEqBand(frequency = freq, gain = gain, q = 1.41, filterType = FilterType.PK, enabled = true)
            }
        return BluetoothDeviceEqProfile(
            id = BOULT_Z60_PROFILE_ID,
            displayName = "Boult / GOBOULT Z60",
            matchTokens = listOf("boult", "goboult", "z60"),
            equalizerProfile =
                EqualizerProfile(
                    id = BOULT_Z60_PROFILE_ID,
                    name = "GOBOULT Z60 Clarity",
                    bands = bands,
                    preamp = -2.5,
                    source = "built_in",
                    rig = "tws",
                    outputGainDb = -2.5,
                ),
            lateNightNormalization = false,
            audioDelayCompensationMs = BOULT_Z60_DEFAULT_DELAY_MS,
            autoResumeOnConnect = true,
        )
    }

    fun decode(raw: String): List<BluetoothDeviceEqProfile> {
        if (raw.isBlank()) return listOf(defaultBoultZ60Profile())
        val parsed = runCatching { json.decodeFromString<List<BluetoothDeviceEqProfile>>(raw) }.getOrNull()
        return if (parsed.isNullOrEmpty()) listOf(defaultBoultZ60Profile()) else parsed
    }

    fun encode(profiles: List<BluetoothDeviceEqProfile>): String = json.encodeToString(profiles)

    fun matchForDevice(
        deviceName: String?,
        profiles: List<BluetoothDeviceEqProfile>,
    ): BluetoothDeviceEqProfile? {
        val normalized = deviceName?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return profiles.firstOrNull { profile ->
            profile.matchTokens.any { token ->
                token.isNotBlank() && normalized.contains(token.trim().lowercase())
            }
        }
    }
}
