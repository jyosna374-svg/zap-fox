package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [TransferEntity::class, PeerEntity::class, ClipboardEntity::class],
    version = 3,
    exportSchema = false
)
abstract class BeamBridgeDatabase : RoomDatabase() {
    abstract fun transferDao(): TransferDao
    abstract fun peerDao(): PeerDao
    abstract fun clipboardDao(): ClipboardDao

    companion object {
        @Volatile
        private var INSTANCE: BeamBridgeDatabase? = null

        fun getInstance(context: Context): BeamBridgeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BeamBridgeDatabase::class.java,
                    "beambridge_local.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
