package com.example.ui.editor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.SubtitleCueEntity
import com.example.data.local.SubtitleTrackEntity
import com.example.data.subtitles.SubtitleSrtCodec
import com.example.ui.common.formatSyncOffset
import com.example.ui.theme.MonoTimecodeStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubtitleEditorScreen(
    viewModel: EditorViewModel,
    onGoToStudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var searchQuery by remember { mutableStateOf("") }
    var editingCue by remember { mutableStateOf<SubtitleCueEntity?>(null) }
    var renamingTrack by remember { mutableStateOf<SubtitleTrackEntity?>(null) }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val filteredCues by remember(uiState.cues, searchQuery) {
        derivedStateOf {
            val q = searchQuery.trim()
            if (q.isEmpty()) {
                uiState.cues
            } else {
                uiState.cues.filter { it.text.contains(q, ignoreCase = true) }
            }
        }
    }

    val exportSrtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-subrip")
    ) { uri: Uri? ->
        if (uri != null) viewModel.exportSelectedAsSrt(uri)
    }

    val exportVttLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/vtt")
    ) { uri: Uri? ->
        if (uri != null) viewModel.exportSelectedAsVtt(uri)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Subtitles Editor", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = if (uiState.selectedTrack != null) {
                                "${uiState.cues.size} cues · Sync ${formatSyncOffset(uiState.selectedTrack?.syncOffsetMs ?: 0L)}"
                            } else {
                                "Search cues, adjust timing, and export"
                            },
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
            if (uiState.allTracks.isEmpty()) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 440.dp)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Subtitles,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp)
                    )
                    Text("No saved subtitle tracks yet", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Pick a video or audio file in Studio to generate subtitles with Whisper or import an existing .srt/.vtt file.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onGoToStudio,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("editor_open_studio_button")
                    ) {
                        Text("Go to Studio")
                    }
                }
            } else {
                val activeTrack = uiState.selectedTrack
                LazyColumn(
                    modifier = Modifier.widthIn(max = 780.dp),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        TrackSelectorCard(
                            tracks = uiState.allTracks,
                            mediaTitlesByUri = uiState.mediaTitlesByUri,
                            selectedTrack = activeTrack,
                            onSelectTrack = viewModel::selectTrack,
                            onRenameTrack = { renamingTrack = it },
                            onDeleteTrack = viewModel::deleteTrack,
                            onExportSrt = {
                                val base = activeTrack?.label?.replace(' ', '_')?.lowercase() ?: "subtitles"
                                exportSrtLauncher.launch("$base.srt")
                            },
                            onExportVtt = {
                                val base = activeTrack?.label?.replace(' ', '_')?.lowercase() ?: "subtitles"
                                exportVttLauncher.launch("$base.vtt")
                            }
                        )
                    }

                    if (activeTrack != null) {
                        item {
                            SyncAndSearchCard(
                                syncOffsetMs = activeTrack.syncOffsetMs,
                                searchQuery = searchQuery,
                                matchCount = filteredCues.size,
                                totalCount = uiState.cues.size,
                                onSearchChange = { searchQuery = it },
                                onNudgeSync = viewModel::nudgeSync,
                                onResetSync = viewModel::resetSync
                            )
                        }
                    }

                    if (filteredCues.isEmpty() && searchQuery.isNotBlank()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "No cues match \"${searchQuery.trim()}\"",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    TextButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Clear Search")
                                    }
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = filteredCues,
                            key = { _, cue -> cue.id }
                        ) { index, cue ->
                            CueEditorRow(
                                cueNumber = index + 1,
                                cue = cue,
                                syncOffsetMs = activeTrack?.syncOffsetMs ?: 0L,
                                onEdit = { editingCue = cue }
                            )
                        }
                    }
                }
            }
        }
    }

    editingCue?.let { targetCue ->
        CueEditDialog(
            cue = targetCue,
            onDismiss = { editingCue = null },
            onSave = { updated ->
                viewModel.updateCue(updated)
                editingCue = null
            },
            onDelete = {
                viewModel.deleteCue(targetCue.id)
                editingCue = null
            }
        )
    }

    renamingTrack?.let { track ->
        var labelDraft by remember(track.id) { mutableStateOf(track.label) }
        AlertDialog(
            onDismissRequest = { renamingTrack = null },
            title = { Text("Rename Track") },
            text = {
                OutlinedTextField(
                    value = labelDraft,
                    onValueChange = { labelDraft = it },
                    singleLine = true,
                    label = { Text("Track label") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = labelDraft.trim().isNotEmpty(),
                    onClick = {
                        viewModel.renameSelectedTrack(labelDraft)
                        renamingTrack = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(
                    onClick = { renamingTrack = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun TrackSelectorCard(
    tracks: List<SubtitleTrackEntity>,
    mediaTitlesByUri: Map<String, String>,
    selectedTrack: SubtitleTrackEntity?,
    onSelectTrack: (Long) -> Unit,
    onRenameTrack: (SubtitleTrackEntity) -> Unit,
    onDeleteTrack: (Long) -> Unit,
    onExportSrt: () -> Unit,
    onExportVtt: () -> Unit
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
                Text("Saved Tracks (${tracks.size})", style = MaterialTheme.typography.titleMedium)
                if (selectedTrack != null) {
                    Row {
                        IconButton(onClick = { onRenameTrack(selectedTrack) }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Rename track")
                        }
                        IconButton(onClick = { onDeleteTrack(selectedTrack.id) }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete track")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                tracks.forEach { track ->
                    val mediaTitle = mediaTitlesByUri[track.videoUri]
                    val chipText = if (mediaTitle != null) {
                        "${track.label} · ${mediaTitle.substringBeforeLast('.')}"
                    } else {
                        track.label
                    }
                    FilterChip(
                        selected = track.id == selectedTrack?.id,
                        onClick = { onSelectTrack(track.id) },
                        label = {
                            Text(
                                text = chipText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 220.dp)
                            )
                        }
                    )
                }
            }

            if (selectedTrack != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onExportSrt,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("editor_export_srt_button")
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_export_srt))
                    }
                    OutlinedButton(
                        onClick = onExportVtt,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("editor_export_vtt_button")
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_export_vtt))
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncAndSearchCard(
    syncOffsetMs: Long,
    searchQuery: String,
    matchCount: Int,
    totalCount: Int,
    onSearchChange: (String) -> Unit,
    onNudgeSync: (Long) -> Unit,
    onResetSync: () -> Unit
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
                Text(
                    text = "Global Timing Shift: ${formatSyncOffset(syncOffsetMs)}",
                    style = MaterialTheme.typography.titleSmall
                )
                if (syncOffsetMs != 0L) {
                    TextButton(
                        onClick = onResetSync,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Reset")
                    }
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = { onNudgeSync(-500L) }, modifier = Modifier.height(48.dp)) { Text("-0.5s") }
                OutlinedButton(onClick = { onNudgeSync(-100L) }, modifier = Modifier.height(48.dp)) { Text("-0.1s") }
                OutlinedButton(onClick = { onNudgeSync(100L) }, modifier = Modifier.height(48.dp)) { Text("+0.1s") }
                OutlinedButton(onClick = { onNudgeSync(500L) }, modifier = Modifier.height(48.dp)) { Text("+0.5s") }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Search subtitle text…") },
                supportingText = if (searchQuery.isNotBlank()) {
                    { Text("Showing $matchCount of $totalCount cues") }
                } else null,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Outlined.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("editor_search_input")
            )
        }
    }
}

@Composable
private fun CueEditorRow(
    cueNumber: Int,
    cue: SubtitleCueEntity,
    syncOffsetMs: Long,
    onEdit: () -> Unit
) {
    val startText = SubtitleSrtCodec.formatSrtTimestamp((cue.startMs + syncOffsetMs).coerceAtLeast(0L))
    val endText = SubtitleSrtCodec.formatSrtTimestamp((cue.endMs + syncOffsetMs).coerceAtLeast(0L))
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onEdit)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "#$cueNumber · $startText → $endText",
                    style = MonoTimecodeStyle,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = cue.text,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = "Edit cue #$cueNumber",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CueEditDialog(
    cue: SubtitleCueEntity,
    onDismiss: () -> Unit,
    onSave: (SubtitleCueEntity) -> Unit,
    onDelete: () -> Unit
) {
    var textDraft by remember(cue.id) { mutableStateOf(cue.text) }
    var startMsDraft by remember(cue.id) { mutableStateOf(cue.startMs) }
    var endMsDraft by remember(cue.id) { mutableStateOf(cue.endMs) }

    val trimmedText = textDraft.trim()
    val hasValidText = trimmedText.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Subtitle Cue") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${SubtitleSrtCodec.formatSrtTimestamp(startMsDraft)} → ${
                        SubtitleSrtCodec.formatSrtTimestamp(endMsDraft)
                    }",
                    style = MonoTimecodeStyle,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val shiftCue: (Long) -> Unit = { delta ->
                        val dur = (endMsDraft - startMsDraft).coerceAtLeast(250L)
                        val newStart = (startMsDraft + delta).coerceAtLeast(0L)
                        startMsDraft = newStart
                        endMsDraft = newStart + dur
                    }
                    OutlinedButton(onClick = { shiftCue(-500L) }, modifier = Modifier.height(48.dp)) { Text("-0.5s") }
                    OutlinedButton(onClick = { shiftCue(-100L) }, modifier = Modifier.height(48.dp)) { Text("-0.1s") }
                    OutlinedButton(onClick = { shiftCue(100L) }, modifier = Modifier.height(48.dp)) { Text("+0.1s") }
                    OutlinedButton(onClick = { shiftCue(500L) }, modifier = Modifier.height(48.dp)) { Text("+0.5s") }
                }
                OutlinedTextField(
                    value = textDraft,
                    onValueChange = { textDraft = it },
                    minLines = 2,
                    maxLines = 5,
                    isError = !hasValidText,
                    supportingText = if (!hasValidText) {
                        { Text("Subtitle text cannot be empty") }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = hasValidText,
                onClick = {
                    onSave(cue.copy(startMs = startMsDraft, endMs = endMsDraft, text = trimmedText))
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onDelete,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel")
                }
            }
        }
    )
}
