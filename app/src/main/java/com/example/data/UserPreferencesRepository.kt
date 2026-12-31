package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.DeliveryStyle
import com.example.model.VoiceEngineMode
import com.example.model.VoiceProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "sunovoice_prefs")

data class UserPreferences(
    val selectedVoice: VoiceProfile = VoiceProfile.ORUS,
    val deliveryStyle: DeliveryStyle = DeliveryStyle.NATURAL,
    val playbackSpeed: Float = 1.0f,
    val engineMode: VoiceEngineMode = VoiceEngineMode.UNLIMITED_FREE,
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val VOICE_ID = stringPreferencesKey("selected_voice_id")
        val STYLE_ID = stringPreferencesKey("delivery_style_id")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val ENGINE_MODE = stringPreferencesKey("voice_engine_mode")
    }

    val preferences: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        UserPreferences(
            selectedVoice = VoiceProfile.fromId(prefs[Keys.VOICE_ID]),
            deliveryStyle = DeliveryStyle.fromId(prefs[Keys.STYLE_ID]),
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            engineMode = VoiceEngineMode.fromId(prefs[Keys.ENGINE_MODE]),
        )
    }

    suspend fun setVoice(voice: VoiceProfile) {
        context.dataStore.edit { it[Keys.VOICE_ID] = voice.id }
    }

    suspend fun setStyle(style: DeliveryStyle) {
        context.dataStore.edit { it[Keys.STYLE_ID] = style.id }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.dataStore.edit { it[Keys.PLAYBACK_SPEED] = speed }
    }

    suspend fun setEngineMode(mode: VoiceEngineMode) {
        context.dataStore.edit { it[Keys.ENGINE_MODE] = mode.id }
    }
}
