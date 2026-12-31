package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [SavedClip::class], version = 1, exportSchema = false)
abstract class SunoDatabase : RoomDatabase() {
    abstract fun savedClipDao(): SavedClipDao

    companion object {
        @Volatile
        private var INSTANCE: SunoDatabase? = null

        fun getInstance(context: Context): SunoDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SunoDatabase::class.java,
                    "sunovoice.db"
                )
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
