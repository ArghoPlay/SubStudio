package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class LumaConverters {
    @TypeConverter
    fun fromSourceType(value: SubtitleSourceType): String = value.name

    @TypeConverter
    fun toSourceType(value: String): SubtitleSourceType = SubtitleSourceType.valueOf(value)

    @TypeConverter
    fun fromGenerationStatus(value: GenerationStatus): String = value.name

    @TypeConverter
    fun toGenerationStatus(value: String): GenerationStatus = GenerationStatus.valueOf(value)
}

@Database(
    entities = [
        VideoEntity::class,
        SubtitleTrackEntity::class,
        SubtitleCueEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(LumaConverters::class)
abstract class LumaDatabase : RoomDatabase() {
    abstract fun videoDao(): VideoDao
    abstract fun subtitleDao(): SubtitleDao

    companion object {
        @Volatile
        private var INSTANCE: LumaDatabase? = null

        fun getInstance(context: Context): LumaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LumaDatabase::class.java,
                    "lumaplay.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
