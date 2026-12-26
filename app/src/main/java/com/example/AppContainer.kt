package com.example

import android.content.Context
import com.example.data.local.LumaDatabase
import com.example.data.preferences.PreferencesRepository
import com.example.data.repository.VideoRepository
import com.example.data.whisper.AudioChunkExtractor
import com.example.data.whisper.SubtitleGenerationManager
import com.example.data.whisper.WhisperApiClient

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val database = LumaDatabase.getInstance(appContext)

    val preferencesRepository = PreferencesRepository(appContext)
    val videoRepository = VideoRepository(
        context = appContext,
        videoDao = database.videoDao(),
        subtitleDao = database.subtitleDao()
    )
    val audioChunkExtractor = AudioChunkExtractor(appContext)
    val whisperApiClient = WhisperApiClient()
    val subtitleGenerationManager = SubtitleGenerationManager(
        context = appContext,
        videoDao = database.videoDao(),
        subtitleDao = database.subtitleDao(),
        chunkExtractor = audioChunkExtractor,
        whisperClient = whisperApiClient
    )
}
