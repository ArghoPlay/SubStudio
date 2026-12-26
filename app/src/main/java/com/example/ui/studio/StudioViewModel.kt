package com.example.ui.studio

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.SubtitleTrackEntity
import com.example.data.local.VideoEntity
import com.example.data.preferences.PreferencesRepository
import com.example.data.preferences.UserPreferences
import com.example.data.repository.ExtractedAudioTrackInfo
import com.example.data.repository.VideoRepository
import com.example.data.whisper.ActiveGenerationProgress
import com.example.data.whisper.SubtitleGenerationManager
import com.example.data.whisper.WhisperApiClient
import com.example.data.whisper.WhisperHealthResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ServerTestState {
    data object Idle : ServerTestState
    data object Testing : ServerTestState
    data class Connected(val health: WhisperHealthResponse) : ServerTestState
    data class Failed(val message: String) : ServerTestState
}

@Immutable
data class StudioUiState(
    val allVideos: List<VideoEntity> = emptyList(),
    val selectedVideo: VideoEntity? = null,
    val audioTracks: List<ExtractedAudioTrackInfo> = emptyList(),
    val selectedAudioIndex: Int = 0,
    val showAudioTrackPicker: Boolean = false,
    val savedTracksForVideo: List<SubtitleTrackEntity> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
    val serverTestState: ServerTestState = ServerTestState.Idle,
    val generationProgress: ActiveGenerationProgress? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class StudioViewModel(
    private val videoRepository: VideoRepository,
    private val preferencesRepository: PreferencesRepository,
    private val generationManager: SubtitleGenerationManager,
    private val whisperClient: WhisperApiClient
) : ViewModel() {

    private val selectedVideoUri = MutableStateFlow<String?>(null)
    private val audioTracksFlow = MutableStateFlow<List<ExtractedAudioTrackInfo>>(emptyList())
    private val selectedAudioIndexFlow = MutableStateFlow(0)
    private val showAudioTrackPickerFlow = MutableStateFlow(false)
    private val serverTestStateFlow = MutableStateFlow<ServerTestState>(ServerTestState.Idle)

    private val _messages = MutableSharedFlow<String>()
    val messages = _messages.asSharedFlow()

    private val tracksForSelectedVideo = selectedVideoUri.flatMapLatest { uri ->
        if (uri == null) flowOf(emptyList()) else videoRepository.observeTracksForVideo(uri)
    }

    private val selectionBundle = combine(
        selectedVideoUri,
        audioTracksFlow,
        selectedAudioIndexFlow,
        showAudioTrackPickerFlow,
        tracksForSelectedVideo
    ) { uri, audioTracks, audioIdx, showPicker, savedTracks ->
        SelectionBundle(uri, audioTracks, audioIdx, showPicker, savedTracks)
    }

    val uiState: StateFlow<StudioUiState> = combine(
        videoRepository.allVideos,
        selectionBundle,
        preferencesRepository.preferences,
        serverTestStateFlow,
        generationManager.progress
    ) { allVideos, bundle, prefs, testState, progress ->
        val selectedVideo = allVideos.firstOrNull { it.uri == bundle.videoUri } ?: allVideos.firstOrNull()
        StudioUiState(
            allVideos = allVideos,
            selectedVideo = selectedVideo,
            audioTracks = bundle.audioTracks,
            selectedAudioIndex = bundle.audioIndex,
            showAudioTrackPicker = bundle.showAudioTrackPicker,
            savedTracksForVideo = bundle.savedTracks,
            preferences = prefs,
            serverTestState = testState,
            generationProgress = progress
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = StudioUiState()
    )

    init {
        viewModelScope.launch {
            videoRepository.allVideos.collect { list ->
                val current = selectedVideoUri.value
                if ((current == null || list.none { it.uri == current }) && list.isNotEmpty()) {
                    selectMedia(list.first().uri)
                } else if (list.isEmpty()) {
                    selectedVideoUri.value = null
                    audioTracksFlow.value = emptyList()
                }
            }
        }
    }

    fun selectMedia(uri: String) {
        if (selectedVideoUri.value == uri) return
        selectedVideoUri.value = uri
        selectedAudioIndexFlow.value = 0
        viewModelScope.launch {
            audioTracksFlow.value = videoRepository.probeAudioTracks(Uri.parse(uri))
        }
    }

    fun importMediaForStudio(uri: Uri) {
        viewModelScope.launch {
            runCatching { videoRepository.addOrOpenMediaFromUri(uri) }
                .onSuccess {
                    selectedVideoUri.value = it.uri
                    selectedAudioIndexFlow.value = 0
                    val probed = videoRepository.probeAudioTracks(uri)
                    audioTracksFlow.value = probed
                    showAudioTrackPickerFlow.value = probed.size > 1
                }
                .onFailure { _messages.emit(it.localizedMessage ?: "Failed to load media file.") }
        }
    }

    fun deleteMedia(uri: String) {
        viewModelScope.launch {
            if (uiState.value.generationProgress?.videoUri == uri) {
                generationManager.pauseGeneration()
            }
            videoRepository.deleteVideo(uri)
            if (selectedVideoUri.value == uri) {
                selectedVideoUri.value = null
                audioTracksFlow.value = emptyList()
                showAudioTrackPickerFlow.value = false
            }
        }
    }

    fun selectAudioTrack(audioIndex: Int) {
        selectedAudioIndexFlow.value = audioIndex
    }

    fun openAudioTrackPicker() {
        if (audioTracksFlow.value.size > 1) {
            showAudioTrackPickerFlow.value = true
        }
    }

    fun dismissAudioTrackPicker() {
        showAudioTrackPickerFlow.value = false
    }

    fun saveServerConfig(url: String, token: String) {
        viewModelScope.launch {
            preferencesRepository.setServerConfig(url, token)
            serverTestStateFlow.value = ServerTestState.Idle
            _messages.emit("Whisper server settings saved.")
        }
    }

    fun updateWhisperOptions(model: String, language: String, task: String) {
        viewModelScope.launch {
            preferencesRepository.setWhisperOptions(model, language, task)
        }
    }

    fun testServerConnection(url: String, token: String) {
        viewModelScope.launch {
            preferencesRepository.setServerConfig(url, token)
            serverTestStateFlow.value = ServerTestState.Testing
            whisperClient.checkHealth(url, token)
                .onSuccess { serverTestStateFlow.value = ServerTestState.Connected(it) }
                .onFailure {
                    serverTestStateFlow.value = ServerTestState.Failed(
                        it.localizedMessage ?: "Could not connect to Whisper server."
                    )
                }
        }
    }

    fun startGeneration(existingTrackId: Long? = null) {
        val state = uiState.value
        val media = state.selectedVideo ?: run {
            viewModelScope.launch { _messages.emit("Select a media file first.") }
            return
        }
        val serverUrl = state.preferences.serverUrl
        if (serverUrl.isBlank()) {
            viewModelScope.launch { _messages.emit("Enter your Whisper server URL first.") }
            return
        }
        val selectedAudio = state.audioTracks.firstOrNull { it.audioIndex == state.selectedAudioIndex }
        val audioHint = if (state.audioTracks.size > 1 && selectedAudio != null) {
            "Audio ${selectedAudio.audioIndex + 1}: ${selectedAudio.shortLabel}"
        } else {
            null
        }
        generationManager.startOrResumeGeneration(
            videoUri = media.uri,
            videoTitle = media.title,
            durationMs = media.durationMs,
            audioTrackIndex = state.selectedAudioIndex,
            audioTrackHint = audioHint,
            serverUrl = serverUrl,
            authToken = state.preferences.authToken,
            model = state.preferences.whisperModel,
            language = state.preferences.whisperLanguage,
            task = state.preferences.whisperTask,
            existingTrackId = existingTrackId
        )
    }

    fun pauseGeneration() {
        generationManager.pauseGeneration()
    }

    fun importExternalSubtitles(subtitleUri: Uri) {
        val media = uiState.value.selectedVideo ?: return
        viewModelScope.launch {
            videoRepository.importExternalSubtitle(media.uri, subtitleUri)
                .onSuccess { track -> _messages.emit("Imported ${track.label} locally.") }
                .onFailure { _messages.emit(it.localizedMessage ?: "Failed to parse subtitle file.") }
        }
    }

    fun exportTrackToSrt(trackId: Long, targetUri: Uri) {
        val bakeOffset = uiState.value.preferences.bakeSyncOnExport
        viewModelScope.launch {
            videoRepository.exportTrackAsSrt(trackId, targetUri, bakeSyncOffset = bakeOffset)
                .onSuccess { count -> _messages.emit("Saved $count cues to .srt file.") }
                .onFailure { _messages.emit(it.localizedMessage ?: "Export failed.") }
        }
    }

    fun deleteTrack(trackId: Long) {
        viewModelScope.launch {
            videoRepository.deleteSubtitleTrack(trackId)
        }
    }

    private data class SelectionBundle(
        val videoUri: String?,
        val audioTracks: List<ExtractedAudioTrackInfo>,
        val audioIndex: Int,
        val showAudioTrackPicker: Boolean,
        val savedTracks: List<SubtitleTrackEntity>
    )

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return StudioViewModel(
                        videoRepository = container.videoRepository,
                        preferencesRepository = container.preferencesRepository,
                        generationManager = container.subtitleGenerationManager,
                        whisperClient = container.whisperApiClient
                    ) as T
                }
            }
    }
}
