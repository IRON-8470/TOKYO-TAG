package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface GpsLogDao {
    @Query("SELECT * FROM gps_logs WHERE gameId = :gameId ORDER BY recordedAtMillis ASC")
    fun observeLogsForGame(gameId: String): Flow<List<GpsLogEntity>>

    @Query("SELECT * FROM gps_logs WHERE syncStatus != 'SYNCED' ORDER BY recordedAtMillis ASC LIMIT :limit")
    suspend fun getPendingOrFailedLogs(limit: Int = 50): List<GpsLogEntity>

    @Query("SELECT * FROM gps_logs WHERE isSynced = 0 OR syncStatus != 'SYNCED' ORDER BY recordedAtMillis ASC")
    suspend fun getUnsyncedLogs(): List<GpsLogEntity>

    @Query("SELECT * FROM gps_logs WHERE gameId = :gameId AND playerId = :playerId ORDER BY recordedAtMillis DESC LIMIT 1")
    suspend fun getLatestLogForPlayer(gameId: String, playerId: String): GpsLogEntity?

    @Query("SELECT * FROM gps_logs WHERE gameId = :gameId ORDER BY recordedAtMillis DESC LIMIT 1")
    suspend fun getLatestLogForGame(gameId: String): GpsLogEntity?

    @Query("SELECT COUNT(*) FROM gps_logs WHERE syncStatus != 'SYNCED'")
    fun observeUnsyncedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM gps_logs WHERE syncStatus = 'FAILED'")
    fun observeFailedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM gps_logs")
    fun observeTotalLogCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLog(log: GpsLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLogs(logs: List<GpsLogEntity>)

    @Query("UPDATE gps_logs SET isSynced = 1, syncStatus = 'SYNCED', syncedAtMillis = :syncedAtMillis WHERE id IN (:ids)")
    suspend fun markLogsSynced(ids: List<Long>, syncedAtMillis: Long = System.currentTimeMillis())

    @Query("UPDATE gps_logs SET isSynced = 0, syncStatus = 'FAILED' WHERE id IN (:ids)")
    suspend fun markLogsFailed(ids: List<Long>)

    @Query("DELETE FROM gps_logs WHERE gameId = :gameId")
    suspend fun deleteLogsForGame(gameId: String)

    @Query("DELETE FROM gps_logs")
    suspend fun clearAllLogs()
}
