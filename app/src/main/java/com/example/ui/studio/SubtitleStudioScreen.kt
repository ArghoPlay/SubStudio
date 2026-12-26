package com.example.ui.studio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.GenerationStatus
import com.example.data.local.SubtitleTrackEntity
import com.example.ui.common.formatDuration
import com.example.ui.common.formatFileSize
import com.example.ui.common.formatSyncOffset
import com.example.ui.theme.MonoTimecodeStyle
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess

private val WHISPER_MODELS = listOf("tiny", "base", "small", "medium", "large-v3-turbo")
private val WHISPER_LANGUAGES = listOf(
    "auto" to "Auto Detect",
    "en" to "English",
    "es" to "Spanish",
    "fr" to "French",
    "de" to "German",
    "ja" to "Japanese",
    "ko" to "Korean",
    "zh" to "Chinese",
    "hi" to "Hindi",
    "bn" to "Bengali",
    "ar" to "Arabic"
)

private val MEDIA_MIME_TYPES = arrayOf(
    "video/*",
    "audio/*",
    "application/x-matroska",
    "application/octet-stream"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubtitleStudioScreen(
    viewModel: StudioViewModel,
    onOpenTrackEditor: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var serverUrlDraft by remember(uiState.preferences.serverUrl) {
        mutableStateOf(uiState.preferences.serverUrl)
    }
    var tokenDraft by remember(uiState.preferences.authToken) {
        mutableStateOf(uiState.preferences.authToken)
    }
    var serverExpanded by rememberSaveable(uiState.preferences.serverUrl.isBlank()) {
        mutableStateOf(uiState.preferences.serverUrl.isBlank())
    }
    var pendingExportTrackId by remember { mutableStateOf<Long?>(null) }
    var pendingResumeTrackId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        val resumeId = pendingResumeTrackId
        pendingResumeTrackId = null
        viewModel.startGeneration(existingTrackId = resumeId)
    }

    val startWithNotificationPermission: (Long?) -> Unit = { existingTrackId ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingResumeTrackId = existingTrackId
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startGeneration(existingTrackId = existingTrackId)
        }
    }

    val pickMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.importMediaForStudio(uri)
        }
    }

    val importSubtitlesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) viewModel.importExternalSubtitles(uri)
    }

    val exportSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri: Uri? ->
        val trackId = pendingExportTrackId
        if (uri != null && trackId != null) {
            viewModel.exportTrackToSrt(trackId, uri)
        }
        pendingExportTrackId = null
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Subtitle Studio", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = "Generate & refine subtitles offline",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 780.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    MediaAndAudioSelectionCard(
                        uiState = uiState,
                        onSelectMedia = viewModel::selectMedia,
                        onDeleteMedia = viewModel::deleteMedia,
                        onPickNewMedia = { pickMediaLauncher.launch(MEDIA_MIME_TYPES) },
                        onSelectAudio = viewModel::selectAudioTrack,
                        onOpenAudioPicker = viewModel::openAudioTrackPicker
                    )
                }

                item {
                    WhisperServerConfigCard(
                        serverUrl = serverUrlDraft,
                        savedServerUrl = uiState.preferences.serverUrl,
                        expanded = serverExpanded,
                        onToggleExpanded = { serverExpanded = !serverExpanded },
                        onServerUrlChange = { serverUrlDraft = it },
                        authToken = tokenDraft,
                        onAuthTokenChange = { tokenDraft = it },
                        testState = uiState.serverTestState,
                        onSave = { viewModel.saveServerConfig(serverUrlDraft, tokenDraft) },
                        onTest = { viewModel.testServerConnection(serverUrlDraft, tokenDraft) }
                    )
                }

                val bgJob = uiState.generationProgress
                if (bgJob != null &&
                    bgJob.status == GenerationStatus.IN_PROGRESS &&
                    bgJob.videoUri != uiState.selectedVideo?.uri
                ) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Running in background: ${bgJob.videoTitle}",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${bgJob.currentChunk}/${bgJob.totalChunks} · ${bgJob.stageLabel}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(
                                    onClick = { viewModel.selectMedia(bgJob.videoUri) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("View")
                                }
                            }
                        }
                    }
                }

                if (uiState.selectedVideo != null) {
                    item {
                        WhisperGenerationCard(
                            uiState = uiState,
                            onSelectModel = { model ->
                                viewModel.updateWhisperOptions(
                                    model = model,
                                    language = uiState.preferences.whisperLanguage,
                                    task = uiState.preferences.whisperTask
                                )
                            },
                            onSelectLanguage = { lang ->
                                viewModel.updateWhisperOptions(
                                    model = uiState.preferences.whisperModel,
                                    language = lang,
                                    task = uiState.preferences.whisperTask
                                )
                            },
                            onSelectTask = { task ->
                                viewModel.updateWhisperOptions(
                                    model = uiState.preferences.whisperModel,
                                    language = uiState.preferences.whisperLanguage,
                                    task = task
                                )
                            },
                            onStart = { startWithNotificationPermission(null) },
                            onPause = viewModel::pauseGeneration,
                            onImportSubtitles = {
                                importSubtitlesLauncher.launch(
                                    arrayOf("text/*", "application/x-subrip", "application/octet-stream")
                                )
                            }
                        )
                    }

                    item {
                        SavedTracksCard(
                            tracks = uiState.savedTracksForVideo,
                            onResumeTrack = { trackId -> startWithNotificationPermission(trackId) },
                            onOpenEditor = onOpenTrackEditor,
                            onExportTrack = { track ->
                                pendingExportTrackId = track.id
                                val base = uiState.selectedVideo?.title?.substringBeforeLast('.') ?: "subtitles"
                                exportSrtLauncher.launch("$base.srt")
                            },
                            onDeleteTrack = viewModel::deleteTrack
                        )
                    }
                }
            }
        }
    }

    if (uiState.showAudioTrackPicker && uiState.audioTracks.size > 1) {
        AlertDialog(
            onDismissRequest = viewModel::dismissAudioTrackPicker,
            title = { Text("Choose Audio Version") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "This file has ${uiState.audioTracks.size} audio tracks. Select which one to transcribe:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    uiState.audioTracks.forEach { track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { viewModel.selectAudioTrack(track.audioIndex) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = uiState.selectedAudioIndex == track.audioIndex,
                                onClick = { viewModel.selectAudioTrack(track.audioIndex) }
                            )
                            Column(modifier = Modifier.padding(start = 8.dp)) {
                                Text(track.displayLabel, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = "${track.sampleRate / 1000} kHz",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = viewModel::dismissAudioTrackPicker,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Use Selected Audio")
                }
            }
        )
    }
}

@Composable
private fun WhisperServerConfigCard(
    serverUrl: String,
    savedServerUrl: String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onServerUrlChange: (String) -> Unit,
    authToken: String,
    onAuthTokenChange: (String) -> Unit,
    testState: ServerTestState,
    onSave: () -> Unit,
    onTest: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onToggleExpanded)
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.CloudQueue, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text("Whisper Host Server", style = MaterialTheme.typography.titleMedium)
                        val summary = when {
                            testState is ServerTestState.Connected ->
                                "Connected · ${testState.health.model} (${testState.health.device})"
                            savedServerUrl.isNotBlank() -> savedServerUrl
                            else -> "Tap to configure server URL"
                        }
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (testState is ServerTestState.Connected) StatusSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = onToggleExpanded) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (expanded) "Collapse server settings" else "Expand server settings"
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = onServerUrlChange,
                        label = { Text("Server URL") },
                        placeholder = { Text("https://your-space.hf.space or http://192.168.1.10:8000") },
                        supportingText = { Text("Hugging Face Space, Google Colab tunnel, or local LAN URL") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("studio_server_url_input"),
                        shape = RoundedCornerShape(14.dp)
                    )

                    OutlinedTextField(
                        value = authToken,
                        onValueChange = onAuthTokenChange,
                        label = { Text("Access Token (Optional)") },
                        placeholder = { Text("Leave blank if your server has no token") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onSave,
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Save")
                        }
                        Button(
                            onClick = onTest,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("studio_test_server_button")
                        ) {
                            Text(stringResource(R.string.action_test_connection))
                        }
                    }

                    when (testState) {
                        ServerTestState.Idle -> Unit
                        ServerTestState.Testing -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("Checking server health…", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        is ServerTestState.Connected -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = StatusSuccess, modifier = Modifier.size(18.dp))
                                Text(
                                    "Connected · Model: ${testState.health.model} (${testState.health.device})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StatusSuccess
                                )
                            }
                        }
                        is ServerTestState.Failed -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = StatusError, modifier = Modifier.size(18.dp))
                                Text(testState.message, style = MaterialTheme.typography.bodySmall, color = StatusError)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaAndAudioSelectionCard(
    uiState: StudioUiState,
    onSelectMedia: (String) -> Unit,
    onDeleteMedia: (String) -> Unit,
    onPickNewMedia: () -> Unit,
    onSelectAudio: (Int) -> Unit,
    onOpenAudioPicker: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Source Media & Audio", style = MaterialTheme.typography.titleMedium)
                Button(
                    onClick = onPickNewMedia,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("studio_pick_media_button")
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_pick_media))
                }
            }

            if (uiState.allVideos.isEmpty()) {
                Text(
                    text = stringResource(R.string.empty_studio_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    uiState.allVideos.forEach { media ->
                        val isSelected = uiState.selectedVideo?.uri == media.uri
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectMedia(media.uri) }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = media.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val durationLabel = if (media.durationMs > 0L) {
                                        formatDuration(media.durationMs)
                                    } else {
                                        "Duration auto-detected on run"
                                    }
                                    Text(
                                        text = "$durationLabel · ${formatFileSize(media.fileSizeBytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { onDeleteMedia(media.uri) }) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = stringResource(R.string.cd_delete_media),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                if (uiState.audioTracks.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Outlined.Audiotrack, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                text = if (uiState.audioTracks.size > 1) {
                                    "Multi-Audio (${uiState.audioTracks.size} versions):"
                                } else {
                                    "Audio track:"
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        if (uiState.audioTracks.size > 1) {
                            TextButton(
                                onClick = onOpenAudioPicker,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Choose Version")
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        uiState.audioTracks.forEach { track ->
                            FilterChip(
                                selected = uiState.selectedAudioIndex == track.audioIndex,
                                onClick = { onSelectAudio(track.audioIndex) },
                                label = { Text(track.displayLabel) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WhisperGenerationCard(
    uiState: StudioUiState,
    onSelectModel: (String) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onSelectTask: (String) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onImportSubtitles: () -> Unit
) {
    val activeJob = uiState.generationProgress?.takeIf { it.videoUri == uiState.selectedVideo?.uri }
    val isRunning = activeJob?.status == GenerationStatus.IN_PROGRESS

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Whisper Quality & Transcription", style = MaterialTheme.typography.titleMedium)

            Text("Model (Accuracy vs Speed on Server)", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WHISPER_MODELS.forEach { model ->
                    FilterChip(
                        selected = uiState.preferences.whisperModel == model,
                        onClick = { onSelectModel(model) },
                        label = { Text(model) }
                    )
                }
            }

            Text("Spoken Language", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WHISPER_LANGUAGES.forEach { (code, label) ->
                    FilterChip(
                        selected = uiState.preferences.whisperLanguage == code,
                        onClick = { onSelectLanguage(code) },
                        label = { Text(label) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = uiState.preferences.whisperTask == "transcribe",
                    onClick = { onSelectTask("transcribe") },
                    label = { Text("Transcribe Original") }
                )
                FilterChip(
                    selected = uiState.preferences.whisperTask == "translate",
                    onClick = { onSelectTask("translate") },
                    label = { Text("Translate to English") }
                )
            }

            if (activeJob != null) {
                val fraction = if (activeJob.totalChunks > 0) {
                    activeJob.currentChunk.toFloat() / activeJob.totalChunks.toFloat()
                } else 0f
                val percent = (fraction.coerceIn(0f, 1f) * 100).toInt()

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = activeJob.stageLabel,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${activeJob.currentChunk}/${activeJob.totalChunks} ($percent%)",
                                style = MonoTimecodeStyle,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { fraction.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        if (isRunning) {
                            Text(
                                text = "Running in background with live progress notification.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (activeJob.latestCuePreview.isNotBlank()) {
                            Text(
                                text = "Latest: \"${activeJob.latestCuePreview.replace('\n', ' ')}\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        activeJob.errorMessage?.let { err ->
                            Text(err, style = MaterialTheme.typography.bodySmall, color = StatusError)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isRunning) {
                    Button(
                        onClick = onPause,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("studio_pause_generation_button")
                    ) {
                        Icon(Icons.Outlined.Pause, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pause Job")
                    }
                } else {
                    Button(
                        onClick = onStart,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("studio_start_generation_button")
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_generate_subtitles))
                    }
                }

                OutlinedButton(
                    onClick = onImportSubtitles,
                    modifier = Modifier.height(48.dp)
                ) {
                    Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Import")
                }
            }
        }
    }
}

@Composable
private fun SavedTracksCard(
    tracks: List<SubtitleTrackEntity>,
    onResumeTrack: (Long) -> Unit,
    onOpenEditor: (Long) -> Unit,
    onExportTrack: (SubtitleTrackEntity) -> Unit,
    onDeleteTrack: (Long) -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Subtitles, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Tracks for This Media", style = MaterialTheme.typography.titleMedium)
            }

            if (tracks.isEmpty()) {
                Text(
                    "No subtitle tracks saved for this file yet. Generate one above or import an existing .srt/.vtt file.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                tracks.forEach { track ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onOpenEditor(track.id) }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(track.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${track.status.name} · ${track.completedChunks}/${track.totalChunks} segments · Sync ${
                                        formatSyncOffset(track.syncOffsetMs)
                                    }",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (track.status == GenerationStatus.PAUSED || track.status == GenerationStatus.ERROR) {
                                TextButton(
                                    onClick = { onResumeTrack(track.id) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Resume")
                                }
                            }
                            IconButton(onClick = { onOpenEditor(track.id) }) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open in Subtitles Editor")
                            }
                            IconButton(onClick = { onExportTrack(track) }) {
                                Icon(Icons.Outlined.Download, contentDescription = "Export SRT")
                            }
                            IconButton(onClick = { onDeleteTrack(track.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete track")
                            }
                        }
                    }
                }
            }
        }
    }
}
