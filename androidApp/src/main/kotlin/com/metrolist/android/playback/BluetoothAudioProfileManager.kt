/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.metrolist.shared.equalizer.BluetoothDeviceEqProfile
import com.metrolist.shared.equalizer.BluetoothEqProfiles
import com.metrolist.shared.equalizer.EqualizerProfiles
import com.metrolist.shared.settings.LoudnessLevel
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * Monitors Bluetooth A2DP / BLE audio output routes, applies matching per-device Auto EQ profiles
 * (including the built-in Boult / GOBOULT Z60 clarity preset), toggles gentle Late-Night Normalization,
 * tracks lyrics/audio delay compensation, and notifies instant disconnect / reconnect events.
 */
internal class BluetoothAudioProfileManager(
    context: Context,
    private val onDisconnectImmediatePause: () -> Unit,
    private val onReconnectAutoResume: (BluetoothDeviceEqProfile?) -> Unit,
    private val onProfileChanged: () -> Unit,
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    private var savedEqEnabled: Boolean? = null
    private var savedEqProfileId: String? = null
    private var savedEqProfileJson: String? = null
    private var savedNormalization: Boolean? = null
    private var savedLoudness: LoudnessLevel? = null
    private var savedLyricsOffsetMs: Int? = null
    private var appliedProfileId: String? = null

    private val _activeProfile = MutableStateFlow<BluetoothDeviceEqProfile?>(null)
    val activeProfile: StateFlow<BluetoothDeviceEqProfile?> = _activeProfile.asStateFlow()

    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName.asStateFlow()

    private val callback =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                val btDevice = addedDevices.firstOrNull(::isBluetoothAudioOutput) ?: return
                val deviceName = btDevice.productName?.toString()?.takeIf { it.isNotBlank() }
                _connectedDeviceName.value = deviceName
                val matched = applyProfileForDevice(deviceName)
                if (Settings.shared.resumeOnBluetoothConnect || matched?.autoResumeOnConnect == true) {
                    onReconnectAutoResume(matched)
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (removedDevices.none(::isBluetoothAudioOutput)) return
                onDisconnectImmediatePause()
                val remaining =
                    runCatching {
                        audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                            ?.firstOrNull(::isBluetoothAudioOutput)
                    }.getOrNull()
                if (remaining == null) {
                    _connectedDeviceName.value = null
                    restorePreviousAudioSettings()
                } else {
                    val name = remaining.productName?.toString()?.takeIf { it.isNotBlank() }
                    _connectedDeviceName.value = name
                    applyProfileForDevice(name)
                }
            }
        }

    fun start() {
        if (registered || audioManager == null) return
        runCatching {
            audioManager.registerAudioDeviceCallback(callback, mainHandler)
            registered = true
            val current =
                audioManager
                    .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull(::isBluetoothAudioOutput)
            val name = current?.productName?.toString()?.takeIf { it.isNotBlank() }
            _connectedDeviceName.value = name
            if (name != null) applyProfileForDevice(name)
        }.onFailure {
            Timber.tag("BtAudioProfile").w(it, "Could not register AudioDeviceCallback")
        }
    }

    fun stop() {
        if (registered) {
            runCatching { audioManager?.unregisterAudioDeviceCallback(callback) }
            registered = false
        }
        restorePreviousAudioSettings()
    }

    fun reapplyActiveDeviceProfile() {
        val name = _connectedDeviceName.value
        if (name != null) {
            applyProfileForDevice(name)
        } else {
            restorePreviousAudioSettings()
        }
    }

    private fun applyProfileForDevice(deviceName: String?): BluetoothDeviceEqProfile? {
        val globalLateNightNorm = Settings.shared.lateNightNormalizationEnabled
        val profiles = BluetoothEqProfiles.decode(Settings.shared.bluetoothEqProfilesJson)
        val matched =
            if (Settings.shared.bluetoothAutoEqEnabled) {
                BluetoothEqProfiles.matchForDevice(deviceName, profiles)
            } else {
                null
            }
        if (matched == null) {
            if (globalLateNightNorm) {
                if (appliedProfileId != GENERIC_LATE_NIGHT_ID) {
                    restorePreviousAudioSettings()
                    snapshotCurrentAudioSettings()
                    appliedProfileId = GENERIC_LATE_NIGHT_ID
                    Settings.shared.audioNormalization = true
                    Settings.shared.loudnessLevel = LoudnessLevel.QUIET
                    onProfileChanged()
                }
            } else {
                restorePreviousAudioSettings()
            }
            return null
        }
        if (appliedProfileId == matched.id && _activeProfile.value == matched) {
            val wantNorm = matched.lateNightNormalization || globalLateNightNorm
            val currentNorm = Settings.shared.audioNormalization && Settings.shared.loudnessLevel == LoudnessLevel.QUIET
            if (wantNorm && !currentNorm) {
                Settings.shared.audioNormalization = true
                Settings.shared.loudnessLevel = LoudnessLevel.QUIET
                onProfileChanged()
            } else if (!wantNorm) {
                savedNormalization?.let { Settings.shared.audioNormalization = it }
                savedLoudness?.let { Settings.shared.loudnessLevel = it }
                onProfileChanged()
            }
            return matched
        }
        if (appliedProfileId != null && appliedProfileId != matched.id) {
            restorePreviousAudioSettings()
        }
        snapshotCurrentAudioSettings()
        appliedProfileId = matched.id
        _activeProfile.value = matched

        Settings.shared.equalizerEnabled = true
        Settings.shared.equalizerActiveProfileId = matched.equalizerProfile.id
        EqualizerProfiles.add(matched.equalizerProfile, enabled = true)

        if (matched.lateNightNormalization || globalLateNightNorm) {
            Settings.shared.audioNormalization = true
            Settings.shared.loudnessLevel = LoudnessLevel.QUIET
        } else {
            savedNormalization?.let { Settings.shared.audioNormalization = it }
            savedLoudness?.let { Settings.shared.loudnessLevel = it }
        }
        if (matched.audioDelayCompensationMs != 0) {
            Settings.shared.globalLyricsOffsetMs = -matched.audioDelayCompensationMs
        } else {
            savedLyricsOffsetMs?.let { Settings.shared.globalLyricsOffsetMs = it }
        }
        onProfileChanged()
        return matched
    }

    private fun snapshotCurrentAudioSettings() {
        if (savedEqEnabled != null) return
        savedEqEnabled = Settings.shared.equalizerEnabled
        savedEqProfileId = Settings.shared.equalizerActiveProfileId
        savedEqProfileJson = Settings.shared.equalizerCurrentProfileJson
        savedNormalization = Settings.shared.audioNormalization
        savedLoudness = Settings.shared.loudnessLevel
        savedLyricsOffsetMs = Settings.shared.globalLyricsOffsetMs
    }

    private fun restorePreviousAudioSettings() {
        if (appliedProfileId == null) return
        appliedProfileId = null
        _activeProfile.value = null
        savedEqEnabled?.let { Settings.shared.equalizerEnabled = it }
        savedEqProfileId?.let { Settings.shared.equalizerActiveProfileId = it }
        savedEqProfileJson?.let { Settings.shared.equalizerCurrentProfileJson = it }
        savedNormalization?.let { Settings.shared.audioNormalization = it }
        savedLoudness?.let { Settings.shared.loudnessLevel = it }
        savedLyricsOffsetMs?.let { Settings.shared.globalLyricsOffsetMs = it }
        savedEqEnabled = null
        savedEqProfileId = null
        savedEqProfileJson = null
        savedNormalization = null
        savedLoudness = null
        savedLyricsOffsetMs = null
        onProfileChanged()
    }

    companion object {
        private const val GENERIC_LATE_NIGHT_ID = "__generic_bt_late_night__"

        fun isBluetoothAudioOutput(device: AudioDeviceInfo): Boolean =
            when (device.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLE_SPEAKER,
                AudioDeviceInfo.TYPE_BLE_BROADCAST,
                -> true

                else -> false
            }
    }
}
