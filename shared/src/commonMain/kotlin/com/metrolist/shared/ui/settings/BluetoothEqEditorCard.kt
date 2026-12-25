/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.metrolist.shared.equalizer.BOULT_Z60_PROFILE_ID
import com.metrolist.shared.equalizer.BluetoothDeviceEqProfile
import com.metrolist.shared.equalizer.BluetoothEqProfiles
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.bt_eq_auto_resume
import com.metrolist.shared.generated.resources.bt_eq_auto_resume_desc
import com.metrolist.shared.generated.resources.bt_eq_band_gain
import com.metrolist.shared.generated.resources.bt_eq_delay_label
import com.metrolist.shared.generated.resources.bt_eq_delay_value
import com.metrolist.shared.generated.resources.bt_eq_editor_summary
import com.metrolist.shared.generated.resources.bt_eq_editor_title
import com.metrolist.shared.generated.resources.bt_eq_freq_hz
import com.metrolist.shared.generated.resources.bt_eq_freq_khz
import com.metrolist.shared.generated.resources.bt_eq_late_night
import com.metrolist.shared.generated.resources.bt_eq_reset_default
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MAX_DELAY_MS = 300
private const val DELAY_STEP_MS = 10
private const val MIN_GAIN_DB = -6f
private const val MAX_GAIN_DB = 6f

@Composable
internal fun BluetoothEqEditorCard(onSettingValueChanged: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var profiles by remember(Settings.shared.bluetoothEqProfilesJson) {
        mutableStateOf(BluetoothEqProfiles.decode(Settings.shared.bluetoothEqProfilesJson))
    }
    val profile =
        remember(profiles) {
            profiles.firstOrNull { it.id == BOULT_Z60_PROFILE_ID } ?: BluetoothEqProfiles.defaultBoultZ60Profile()
        }

    fun saveProfile(updated: BluetoothDeviceEqProfile) {
        val nextList =
            if (profiles.any { it.id == updated.id }) {
                profiles.map { if (it.id == updated.id) updated else it }
            } else {
                listOf(updated) + profiles
            }
        profiles = nextList
        Settings.shared.bluetoothEqProfilesJson = BluetoothEqProfiles.encode(nextList)
        onSettingValueChanged()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(Res.string.bt_eq_editor_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(Res.string.bt_eq_editor_summary, profile.audioDelayCompensationMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = if (expanded) MetrolistIcons.Outlined.KeyboardArrowUp else MetrolistIcons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.bt_eq_delay_label),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(Res.string.bt_eq_delay_value, profile.audioDelayCompensationMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Slider(
                    value = profile.audioDelayCompensationMs.toFloat(),
                    onValueChange = { raw ->
                        val snapped = ((raw / DELAY_STEP_MS).roundToInt() * DELAY_STEP_MS).coerceIn(0, MAX_DELAY_MS)
                        if (snapped != profile.audioDelayCompensationMs) {
                            saveProfile(profile.copy(audioDelayCompensationMs = snapped))
                        }
                    },
                    valueRange = 0f..MAX_DELAY_MS.toFloat(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = stringResource(Res.string.bt_eq_auto_resume),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(Res.string.bt_eq_auto_resume_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = profile.autoResumeOnConnect,
                        onCheckedChange = { checked -> saveProfile(profile.copy(autoResumeOnConnect = checked)) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(Res.string.bt_eq_late_night),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Switch(
                        checked = profile.lateNightNormalization,
                        onCheckedChange = { checked -> saveProfile(profile.copy(lateNightNormalization = checked)) },
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                profile.equalizerProfile.bands.forEachIndexed { index, band ->
                    val freqLabel =
                        if (band.frequency >= 1000.0) {
                            stringResource(Res.string.bt_eq_freq_khz, (band.frequency / 1000.0).roundToInt())
                        } else {
                            stringResource(Res.string.bt_eq_freq_hz, band.frequency.roundToInt())
                        }
                    val formattedGain = formatHalfStepDb(band.gain)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = freqLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(Res.string.bt_eq_band_gain, formattedGain),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Slider(
                            value = band.gain.toFloat().coerceIn(MIN_GAIN_DB, MAX_GAIN_DB),
                            onValueChange = { raw ->
                                val stepped = ((raw * 2f).roundToInt() / 2.0).coerceIn(MIN_GAIN_DB.toDouble(), MAX_GAIN_DB.toDouble())
                                if (stepped != band.gain) {
                                    val updatedBands =
                                        profile.equalizerProfile.bands.toMutableList().apply {
                                            this[index] = band.copy(gain = stepped)
                                        }
                                    saveProfile(
                                        profile.copy(
                                            equalizerProfile = profile.equalizerProfile.copy(bands = updatedBands),
                                        ),
                                    )
                                }
                            },
                            valueRange = MIN_GAIN_DB..MAX_GAIN_DB,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { saveProfile(BluetoothEqProfiles.defaultBoultZ60Profile()) }) {
                        Text(text = stringResource(Res.string.bt_eq_reset_default))
                    }
                }
            }
        }
    }
}

private fun formatHalfStepDb(gain: Double): String {
    val halfSteps = (gain * 2.0).roundToInt()
    val sign = if (halfSteps > 0) "+" else if (halfSteps < 0) "-" else ""
    val absHalf = abs(halfSteps)
    val whole = absHalf / 2
    val frac = if (absHalf % 2 == 1) ".5" else ".0"
    return "$sign$whole$frac"
}
