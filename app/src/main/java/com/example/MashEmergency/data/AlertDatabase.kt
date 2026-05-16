package com.example.MashEmergency.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import java.util.concurrent.ConcurrentHashMap

@Database(
    entities = [AlertEntity::class],
    version = 6,
    exportSchema = false
)
abstract class AlertDatabase : RoomDatabase() {

    abstract fun alertDao(): AlertDao

    companion object {
        private val instances = ConcurrentHashMap<String, AlertDatabase>()

        fun getInstance(context: Context, dbName: String = "alerts.db"): AlertDatabase {
            return instances.getOrPut(dbName) {
                Room.databaseBuilder(
                    context.applicationContext,
                    AlertDatabase::class.java,
                    dbName
                )
                    .fallbackToDestructiveMigration()
                    .build()
            }
        }
    }
}
