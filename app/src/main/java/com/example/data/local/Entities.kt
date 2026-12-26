package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class SubtitleSourceType {
    WHISPER_HOSTED,
    EXTERNAL_FILE
}

enum class GenerationStatus {
    IDLE,
    IN_PROGRESS,
    PAUSED,
    COMPLETED,
    ERROR
}

@Entity(tableName = "videos")
data class VideoEntity(
    @PrimaryKey
    val uri: String,
    val title: String,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val mimeType: String,
    val lastPositionMs: Long = 0L,
    val activeSubtitleTrackId: Long? = null,
    val lastPlayedAt: Long = System.currentTimeMillis(),
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "subtitle_tracks",
    foreignKeys = [
        ForeignKey(
            entity = VideoEntity::class,
            parentColumns = ["uri"],
            childColumns = ["videoUri"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["videoUri"])]
)
data class SubtitleTrackEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val videoUri: String,
    val label: String,
    val languageCode: String = "auto",
    val sourceType: SubtitleSourceType,
    val audioTrackIndex: Int = 0,
    val syncOffsetMs: Long = 0L,
    val totalChunks: Int = 0,
    val completedChunks: Int = 0,
    val status: GenerationStatus = GenerationStatus.IDLE,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "subtitle_cues",
    foreignKeys = [
        ForeignKey(
            entity = SubtitleTrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["trackId", "startMs"]),
        Index(value = ["trackId", "chunkIndex"])
    ]
)
data class SubtitleCueEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val trackId: Long,
    val chunkIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String
)
