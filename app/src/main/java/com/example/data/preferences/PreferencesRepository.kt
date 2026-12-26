package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "lumaplay_prefs")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val SERVER_URL = stringPreferencesKey("whisper_server_url")
        val AUTH_TOKEN = stringPreferencesKey("whisper_auth_token")
        val WHISPER_MODEL = stringPreferencesKey("whisper_model")
        val WHISPER_LANGUAGE = stringPreferencesKey("whisper_language")
        val WHISPER_TASK = stringPreferencesKey("whisper_task")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val BAKE_SYNC_ON_EXPORT = booleanPreferencesKey("bake_sync_on_export")
    }

    val preferences: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        val themeMode = prefs[Keys.THEME_MODE]
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM

        UserPreferences(
            serverUrl = prefs[Keys.SERVER_URL].orEmpty(),
            authToken = prefs[Keys.AUTH_TOKEN].orEmpty(),
            whisperModel = prefs[Keys.WHISPER_MODEL] ?: "small",
            whisperLanguage = prefs[Keys.WHISPER_LANGUAGE] ?: "auto",
            whisperTask = prefs[Keys.WHISPER_TASK] ?: "transcribe",
            themeMode = themeMode,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
            bakeSyncOnExport = prefs[Keys.BAKE_SYNC_ON_EXPORT] ?: true
        )
    }

    suspend fun setServerConfig(url: String, token: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SERVER_URL] = url.trim().trimEnd('/')
            prefs[Keys.AUTH_TOKEN] = token.trim()
        }
    }

    suspend fun setWhisperOptions(model: String, language: String, task: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.WHISPER_MODEL] = model
            prefs[Keys.WHISPER_LANGUAGE] = language
            prefs[Keys.WHISPER_TASK] = task
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setBakeSyncOnExport(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BAKE_SYNC_ON_EXPORT] = enabled }
    }
}
