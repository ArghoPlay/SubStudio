package com.example.ui.editor

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.SubtitleCueEntity
import com.example.data.local.SubtitleTrackEntity
import com.example.data.preferences.PreferencesRepository
import com.example.data.preferences.UserPreferences
import com.example.data.repository.VideoRepository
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

@Immutable
data class EditorUiState(
    val allTracks: List<SubtitleTrackEntity> = emptyList(),
    val mediaTitlesByUri: Map<String, String> = emptyMap(),
    val selectedTrack: SubtitleTrackEntity? = null,
    val cues: List<SubtitleCueEntity> = emptyList(),
    val preferences: UserPreferences = UserPreferences()
)

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModel(
    private val videoRepository: VideoRepository,
    preferencesRepository: PreferencesRepository
) : ViewModel() {

    private val selectedTrackIdFlow = MutableStateFlow<Long?>(null)
    private val _messages = MutableSharedFlow<String>()
    val messages = _messages.asSharedFlow()

    private val cuesFlow = selectedTrackIdFlow.flatMapLatest { trackId ->
        if (trackId == null) flowOf(emptyList()) else videoRepository.observeCuesForTrack(trackId)
    }

    val uiState: StateFlow<EditorUiState> = combine(
        videoRepository.allSubtitleTracks,
        videoRepository.allVideos,
        selectedTrackIdFlow,
        cuesFlow,
        preferencesRepository.preferences
    ) { tracks, videos, selectedId, cues, prefs ->
        val effectiveTrack = tracks.firstOrNull { it.id == selectedId } ?: tracks.firstOrNull()
        val titlesMap = videos.associate { it.uri to it.title }
        EditorUiState(
            allTracks = tracks,
            mediaTitlesByUri = titlesMap,
            selectedTrack = effectiveTrack,
            cues = cues,
            preferences = prefs
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = EditorUiState()
    )

    init {
        viewModelScope.launch {
            videoRepository.allSubtitleTracks.collect { tracks ->
                val current = selectedTrackIdFlow.value
                if ((current == null || tracks.none { it.id == current }) && tracks.isNotEmpty()) {
                    selectedTrackIdFlow.value = tracks.first().id
                }
            }
        }
    }

    fun selectTrack(trackId: Long) {
        selectedTrackIdFlow.value = trackId
    }

    fun renameSelectedTrack(newLabel: String) {
        val trackId = uiState.value.selectedTrack?.id ?: return
        viewModelScope.launch {
            videoRepository.renameTrack(trackId, newLabel)
            _messages.emit("Track renamed.")
        }
    }

    fun deleteTrack(trackId: Long) {
        viewModelScope.launch {
            videoRepository.deleteSubtitleTrack(trackId)
            if (selectedTrackIdFlow.value == trackId) {
                selectedTrackIdFlow.value = null
            }
            _messages.emit("Subtitle track deleted.")
        }
    }

    fun nudgeSync(deltaMs: Long) {
        val track = uiState.value.selectedTrack ?: return
        viewModelScope.launch {
            videoRepository.updateSyncOffset(track.id, track.syncOffsetMs + deltaMs)
        }
    }

    fun resetSync() {
        val track = uiState.value.selectedTrack ?: return
        viewModelScope.launch {
            videoRepository.updateSyncOffset(track.id, 0L)
        }
    }

    fun updateCue(cue: SubtitleCueEntity) {
        viewModelScope.launch {
            videoRepository.updateCue(cue)
        }
    }

    fun deleteCue(cueId: Long) {
        viewModelScope.launch {
            videoRepository.deleteCue(cueId)
        }
    }

    fun exportSelectedAsSrt(targetUri: Uri) {
        val track = uiState.value.selectedTrack ?: return
        val bakeOffset = uiState.value.preferences.bakeSyncOnExport
        viewModelScope.launch {
            videoRepository.exportTrackAsSrt(track.id, targetUri, bakeSyncOffset = bakeOffset)
                .onSuccess { count -> _messages.emit("Exported $count cues to .srt") }
                .onFailure { _messages.emit(it.localizedMessage ?: "Export failed.") }
        }
    }

    fun exportSelectedAsVtt(targetUri: Uri) {
        val track = uiState.value.selectedTrack ?: return
        val bakeOffset = uiState.value.preferences.bakeSyncOnExport
        viewModelScope.launch {
            videoRepository.exportTrackAsVtt(track.id, targetUri, bakeSyncOffset = bakeOffset)
                .onSuccess { count -> _messages.emit("Exported $count cues to .vtt") }
                .onFailure { _messages.emit(it.localizedMessage ?: "Export failed.") }
        }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return EditorViewModel(
                        videoRepository = container.videoRepository,
                        preferencesRepository = container.preferencesRepository
                    ) as T
                }
            }
    }
}
