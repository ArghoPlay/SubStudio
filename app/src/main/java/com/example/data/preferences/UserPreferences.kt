package com.example.data.preferences

import androidx.compose.runtime.Immutable

enum class ThemeMode(val label: String) {
    SYSTEM("Follow System"),
    LIGHT("Light"),
    DARK("Dark"),
    AMOLED("AMOLED Pure Black")
}

@Immutable
data class UserPreferences(
    val serverUrl: String = "",
    val authToken: String = "",
    val whisperModel: String = "small",
    val whisperLanguage: String = "auto",
    val whisperTask: String = "transcribe",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val bakeSyncOnExport: Boolean = true
)
