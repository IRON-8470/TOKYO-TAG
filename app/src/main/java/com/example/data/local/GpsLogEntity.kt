package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.GpsSyncStatus
import com.example.domain.model.PlayerRole

@Entity(
    tableName = "gps_logs",
    indices = [
        Index(value = ["gameId", "recordedAtMillis"]),
        Index(value = ["isSynced"]),
        Index(value = ["logId"], unique = true),
        Index(value = ["syncStatus"]),
    ],
)
data class GpsLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val gameId: String,
    val playerId: String,
    val playerName: String,
    val latitude: Double,
    val longitude: Double,
    val mapX: Float,
    val mapY: Float,
    val accuracyMeters: Float,
    val speedMps: Float?,
    val recordedAtMillis: Long,
    val isSynced: Boolean = false,
    val logId: String,
    val teamId: String? = null,
    val roleName: String? = null,
    val gpsConsentGranted: Boolean = true,
    val altitudeMeters: Double? = null,
    val bearingDegrees: Float? = null,
    val syncedAtMillis: Long? = null,
    val syncStatus: String = if (isSynced) GpsSyncStatus.SYNCED.name else GpsSyncStatus.PENDING.name,
    val isWeakSignal: Boolean = accuracyMeters > 50f,
) {
    fun toDomain(): GpsLogPoint {
        val parsedStatus = enumValues<GpsSyncStatus>().firstOrNull { it.name == syncStatus }
            ?: if (isSynced) GpsSyncStatus.SYNCED else GpsSyncStatus.PENDING
        val parsedRole = roleName?.let { raw -> enumValues<PlayerRole>().firstOrNull { it.name == raw } }
        return GpsLogPoint(
            id = id,
            gameId = gameId,
            playerId = playerId,
            playerName = playerName,
            latitude = latitude,
            longitude = longitude,
            mapX = mapX,
            mapY = mapY,
            accuracyMeters = accuracyMeters,
            speedMps = speedMps,
            recordedAtMillis = recordedAtMillis,
            isSynced = parsedStatus == GpsSyncStatus.SYNCED,
            logId = logId,
            teamId = teamId,
            role = parsedRole,
            gpsConsentGranted = gpsConsentGranted,
            altitudeMeters = altitudeMeters,
            bearingDegrees = bearingDegrees,
            syncedAtMillis = syncedAtMillis,
            syncStatus = parsedStatus,
            isWeakSignal = isWeakSignal,
        )
    }

    companion object {
        fun fromDomain(point: GpsLogPoint): GpsLogEntity = GpsLogEntity(
            id = point.id,
            gameId = point.gameId,
            playerId = point.playerId,
            playerName = point.playerName,
            latitude = point.latitude,
            longitude = point.longitude,
            mapX = point.mapX,
            mapY = point.mapY,
            accuracyMeters = point.accuracyMeters,
            speedMps = point.speedMps,
            recordedAtMillis = point.recordedAtMillis,
            isSynced = point.syncStatus == GpsSyncStatus.SYNCED,
            logId = point.logId,
            teamId = point.teamId,
            roleName = point.role?.name,
            gpsConsentGranted = point.gpsConsentGranted,
            altitudeMeters = point.altitudeMeters,
            bearingDegrees = point.bearingDegrees,
            syncedAtMillis = point.syncedAtMillis,
            syncStatus = point.syncStatus.name,
            isWeakSignal = point.isWeakSignal,
        )
    }
}
