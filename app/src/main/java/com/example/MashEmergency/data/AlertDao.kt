package com.example.MashEmergency.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface AlertDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(alert: AlertEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(alerts: List<AlertEntity>)

    @Query("SELECT * FROM alerts ORDER BY timestampUtc DESC")
    suspend fun getAllOnce(): List<AlertEntity>

    @Query("DELETE FROM alerts")
    suspend fun clearAll()
}