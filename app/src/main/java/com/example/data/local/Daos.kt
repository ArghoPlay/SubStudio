package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VideoDao {
    @Query("SELECT * FROM videos ORDER BY lastPlayedAt DESC")
    fun observeAllVideos(): Flow<List<VideoEntity>>

    @Query("SELECT * FROM videos WHERE uri = :uri LIMIT 1")
    fun observeVideo(uri: String): Flow<VideoEntity?>

    @Query("SELECT * FROM videos WHERE uri = :uri LIMIT 1")
    suspend fun getVideo(uri: String): VideoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVideo(video: VideoEntity)

    @Query("UPDATE videos SET lastPositionMs = :positionMs, lastPlayedAt = :playedAt WHERE uri = :uri")
    suspend fun updatePlaybackPosition(uri: String, positionMs: Long, playedAt: Long = System.currentTimeMillis())

    @Query("UPDATE videos SET activeSubtitleTrackId = :trackId WHERE uri = :uri")
    suspend fun updateActiveSubtitleTrack(uri: String, trackId: Long?)

    @Query("DELETE FROM videos WHERE uri = :uri")
    suspend fun deleteVideo(uri: String)
}

@Dao
interface SubtitleDao {
    @Query("SELECT * FROM subtitle_tracks WHERE videoUri = :videoUri ORDER BY updatedAt DESC")
    fun observeTracksForVideo(videoUri: String): Flow<List<SubtitleTrackEntity>>

    @Query("SELECT * FROM subtitle_tracks ORDER BY updatedAt DESC")
    fun observeAllTracks(): Flow<List<SubtitleTrackEntity>>

    @Query("SELECT * FROM subtitle_tracks WHERE id = :trackId LIMIT 1")
    suspend fun getTrackById(trackId: Long): SubtitleTrackEntity?

    @Query("SELECT * FROM subtitle_tracks WHERE id = :trackId LIMIT 1")
    fun observeTrackById(trackId: Long): Flow<SubtitleTrackEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrack(track: SubtitleTrackEntity): Long

    @Update
    suspend fun updateTrack(track: SubtitleTrackEntity)

    @Query("UPDATE subtitle_tracks SET syncOffsetMs = :offsetMs, updatedAt = :updatedAt WHERE id = :trackId")
    suspend fun updateSyncOffset(trackId: Long, offsetMs: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM subtitle_tracks WHERE id = :trackId")
    suspend fun deleteTrack(trackId: Long)

    @Query("SELECT * FROM subtitle_cues WHERE trackId = :trackId ORDER BY startMs ASC")
    fun observeCuesForTrack(trackId: Long): Flow<List<SubtitleCueEntity>>

    @Query("SELECT * FROM subtitle_cues WHERE trackId = :trackId ORDER BY startMs ASC")
    suspend fun getCuesForTrackSync(trackId: Long): List<SubtitleCueEntity>

    @Query("SELECT DISTINCT chunkIndex FROM subtitle_cues WHERE trackId = :trackId")
    suspend fun getCompletedChunkIndices(trackId: Long): List<Int>

    @Query("DELETE FROM subtitle_cues WHERE trackId = :trackId AND chunkIndex = :chunkIndex")
    suspend fun deleteCuesForChunk(trackId: Long, chunkIndex: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCues(cues: List<SubtitleCueEntity>)

    @Transaction
    suspend fun replaceChunkCues(trackId: Long, chunkIndex: Int, cues: List<SubtitleCueEntity>) {
        deleteCuesForChunk(trackId, chunkIndex)
        if (cues.isNotEmpty()) {
            insertCues(cues)
        }
    }

    @Query("UPDATE subtitle_tracks SET label = :label, updatedAt = :updatedAt WHERE id = :trackId")
    suspend fun updateTrackLabel(trackId: Long, label: String, updatedAt: Long = System.currentTimeMillis())

    @Update
    suspend fun updateCue(cue: SubtitleCueEntity)

    @Query("DELETE FROM subtitle_cues WHERE id = :cueId")
    suspend fun deleteCue(cueId: Long)
}
