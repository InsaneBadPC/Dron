// language: Kotlin, file: TrimRepository.kt, target: Android API 26+
package cz.wolfie.drone.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dronePreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "wolfie_drone_trim_prefs"
)

enum class FlightProfile(
    val id: String,
    val labelCs: String,
    val defaultExpo: Float,
    val defaultMaxPower: Int
) {
    INDOOR(
        id = "indoor",
        labelCs = "Interiér",
        defaultExpo = 0.40f,
        defaultMaxPower = 60
    ),
    OUTDOOR(
        id = "outdoor",
        labelCs = "Venku",
        defaultExpo = 0.25f,
        defaultMaxPower = 100
    );

    companion object {
        fun fromId(id: String?): FlightProfile =
            entries.firstOrNull { it.id == id } ?: INDOOR
    }
}

data class FlightControlSettings(
    val activeProfile: FlightProfile = FlightProfile.INDOOR,
    val rollTrim: Int = 0,
    val pitchTrim: Int = 0,
    val yawTrim: Int = 0,
    val expo: Float = 0.40f,
    val deadzone: Float = 0.06f,
    val maxPowerPercent: Int = 60,
    val altitudeHold: Boolean = true,
    val headlessMode: Boolean = false,
    val opticalFlowEnabled: Boolean = true,
    val showHudLabels: Boolean = true,
    val showCrosshair: Boolean = true
)

class TrimRepository(private val context: Context) {

    companion object {
        const val TRIM_MIN = -40
        const val TRIM_MAX = 40
        const val POWER_MIN = 10
        const val POWER_MAX = 100
        const val EXPO_MIN = 0.0f
        const val EXPO_MAX = 1.0f
        const val DEADZONE_MIN = 0.0f
        const val DEADZONE_MAX = 0.25f
        const val DEFAULT_DEADZONE = 0.06f

        private val KEY_ACTIVE_PROFILE = stringPreferencesKey("active_profile")
        private val KEY_ALTITUDE_HOLD = booleanPreferencesKey("altitude_hold")
        private val KEY_HEADLESS_MODE = booleanPreferencesKey("headless_mode")
        private val KEY_OPTICAL_FLOW = booleanPreferencesKey("optical_flow_enabled")
        private val KEY_SHOW_HUD_LABELS = booleanPreferencesKey("show_hud_labels")
        private val KEY_SHOW_CROSSHAIR = booleanPreferencesKey("show_crosshair")

        private fun rollTrimKey(p: FlightProfile) = intPreferencesKey("${p.id}_roll_trim")
        private fun pitchTrimKey(p: FlightProfile) = intPreferencesKey("${p.id}_pitch_trim")
        private fun yawTrimKey(p: FlightProfile) = intPreferencesKey("${p.id}_yaw_trim")
        private fun expoKey(p: FlightProfile) = floatPreferencesKey("${p.id}_expo")
        private fun deadzoneKey(p: FlightProfile) = floatPreferencesKey("${p.id}_deadzone")
        private fun maxPowerKey(p: FlightProfile) = intPreferencesKey("${p.id}_max_power")

        fun clampTrim(value: Int): Int = value.coerceIn(TRIM_MIN, TRIM_MAX)
        fun clampPower(value: Int): Int = value.coerceIn(POWER_MIN, POWER_MAX)
        fun clampExpo(value: Float): Float = value.coerceIn(EXPO_MIN, EXPO_MAX)
        fun clampDeadzone(value: Float): Float = value.coerceIn(DEADZONE_MIN, DEADZONE_MAX)
    }

    val settingsFlow: Flow<FlightControlSettings> = context.dronePreferencesDataStore.data.map { prefs ->
        val profile = FlightProfile.fromId(prefs[KEY_ACTIVE_PROFILE])
        FlightControlSettings(
            activeProfile = profile,
            rollTrim = clampTrim(prefs[rollTrimKey(profile)] ?: 0),
            pitchTrim = clampTrim(prefs[pitchTrimKey(profile)] ?: 0),
            yawTrim = clampTrim(prefs[yawTrimKey(profile)] ?: 0),
            expo = clampExpo(prefs[expoKey(profile)] ?: profile.defaultExpo),
            deadzone = clampDeadzone(prefs[deadzoneKey(profile)] ?: DEFAULT_DEADZONE),
            maxPowerPercent = clampPower(prefs[maxPowerKey(profile)] ?: profile.defaultMaxPower),
            altitudeHold = prefs[KEY_ALTITUDE_HOLD] ?: true,
            headlessMode = prefs[KEY_HEADLESS_MODE] ?: false,
            opticalFlowEnabled = prefs[KEY_OPTICAL_FLOW] ?: true,
            showHudLabels = prefs[KEY_SHOW_HUD_LABELS] ?: true,
            showCrosshair = prefs[KEY_SHOW_CROSSHAIR] ?: true
        )
    }

    suspend fun setActiveProfile(profile: FlightProfile) {
        context.dronePreferencesDataStore.edit { prefs ->
            prefs[KEY_ACTIVE_PROFILE] = profile.id
        }
    }

    suspend fun adjustRollTrim(delta: Int) {
        context.dronePreferencesDataStore.edit { prefs ->
            val profile = FlightProfile.fromId(prefs[KEY_ACTIVE_PROFILE])
            val key = rollTrimKey(profile)
            prefs[key] = clampTrim((prefs[key] ?: 0) + delta)
        }
    }

    suspend fun adjustPitchTrim(delta: Int) {
        context.dronePreferencesDataStore.edit { prefs ->
            val profile = FlightProfile.fromId(prefs[KEY_ACTIVE_PROFILE])
            val key = pitchTrimKey(profile)
            prefs[key] = clampTrim((prefs[key] ?: 0) + delta)
        }
    }

    suspend fun adjustYawTrim(delta: Int) {
        context.dronePreferencesDataStore.edit { prefs ->
            val profile = FlightProfile.fromId(prefs[KEY_ACTIVE_PROFILE])
            val key = yawTrimKey(profile)
            prefs[key] = clampTrim((prefs[key] ?: 0) + delta)
        }
    }

    suspend fun saveTrims(rollTrim: Int, pitchTrim: Int, yawTrim: Int) {
        context.dronePreferencesDataStore.edit { prefs ->
            val profile = FlightProfile.fromId(prefs[KEY_ACTIVE_PROFILE])
            prefs[rollTrimKey(profile)] = clampTrim(rollTrim)
            prefs[pitchTrimKey(profile)] = clampTrim(pitchTrim)
            prefs[yawTrimKey(profile)] = clampTrim(yawTrim)
        }
    }

    suspend fun resetTrims() {
        saveTrims(0, 0, 0)
    }

    suspend fun setExpo(expo: Float) {
        context.dronePreferencesDataStore.edit { prefs ->
            val profile = FlightProfile.fromId(prefs[KEY_ACTIVE_PROFILE])
            prefs[expoKey(profile)] = clampExpo(expo)
        }
    }

    suspend fun setDeadzone(deadzone: Float) {
        context.dronePreferencesDataStore.edit { prefs ->
            val profile = FlightProfile.fromId(prefs[KEY_ACTIVE_PROFILE])
            prefs[deadzoneKey(profile)] = clampDeadzone(deadzone)
        }
    }

    suspend fun setMaxPowerPercent(percent: Int) {
        context.dronePreferencesDataStore.edit { prefs ->
            val profile = FlightProfile.fromId(prefs[KEY_ACTIVE_PROFILE])
            prefs[maxPowerKey(profile)] = clampPower(percent)
        }
    }

    suspend fun setAltitudeHold(enabled: Boolean) {
        context.dronePreferencesDataStore.edit { prefs ->
            prefs[KEY_ALTITUDE_HOLD] = enabled
        }
    }

    suspend fun setHeadlessMode(enabled: Boolean) {
        context.dronePreferencesDataStore.edit { prefs ->
            prefs[KEY_HEADLESS_MODE] = enabled
        }
    }

    suspend fun setOpticalFlowEnabled(enabled: Boolean) {
        context.dronePreferencesDataStore.edit { prefs ->
            prefs[KEY_OPTICAL_FLOW] = enabled
        }
    }

    suspend fun setShowHudLabels(enabled: Boolean) {
        context.dronePreferencesDataStore.edit { prefs ->
            prefs[KEY_SHOW_HUD_LABELS] = enabled
        }
    }

    suspend fun setShowCrosshair(enabled: Boolean) {
        context.dronePreferencesDataStore.edit { prefs ->
            prefs[KEY_SHOW_CROSSHAIR] = enabled
        }
    }
}
