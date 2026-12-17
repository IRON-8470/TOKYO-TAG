package com.example.domain.model

import java.util.UUID

enum class GpsSyncStatus(val labelJa: String) {
    PENDING("同期待ち"),
    SYNCED("同期完了"),
    FAILED("再送待ち"),
}

enum class GpsSignalState(val labelJa: String) {
    IDLE("GPS待機中"),
    ACQUIRING("GPS測位中"),
    ACTIVE("GPS取得中"),
    WEAK_SIGNAL("GPS信号が弱い"),
    SIGNAL_LOST("GPS信号を取得できません"),
    PERMISSION_DENIED("位置情報の権限なし"),
    STOPPED("GPS取得停止中"),
}

data class StationNode(
    val id: String,
    val nameJa: String,
    val lineName: String,
    val lineColorHex: Long,
    val latitude: Double,
    val longitude: Double,
    val mapX: Float,
    val mapY: Float,
)

data class PublishedLocationSnapshot(
    val id: String,
    val gameId: String,
    val targetPlayerId: String,
    val targetPlayerName: String,
    val latitude: Double,
    val longitude: Double,
    val mapX: Float,
    val mapY: Float,
    val nearStationName: String,
    val capturedAtMillis: Long,
    val accuracyMeters: Float,
    val isDelayedFallback: Boolean = false,
    val teamId: String? = null,
    val teamName: String? = null,
    val publishedAtMillis: Long = capturedAtMillis,
)

data class GpsLogPoint(
    val id: Long = 0L,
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
    val logId: String = UUID.randomUUID().toString(),
    val teamId: String? = null,
    val role: PlayerRole? = null,
    val gpsConsentGranted: Boolean = true,
    val altitudeMeters: Double? = null,
    val bearingDegrees: Float? = null,
    val syncedAtMillis: Long? = null,
    val syncStatus: GpsSyncStatus = if (isSynced) GpsSyncStatus.SYNCED else GpsSyncStatus.PENDING,
    val isWeakSignal: Boolean = accuracyMeters > 50f,
)

data class GpsStatus(
    val hasLocationPermission: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val isTrackingActive: Boolean = false,
    val isBackgroundServiceRunning: Boolean = false,
    val signalState: GpsSignalState = GpsSignalState.STOPPED,
    val lastAccuracyMeters: Float? = null,
    val lastUpdatedMillis: Long? = null,
    val lastLatitude: Double? = null,
    val lastLongitude: Double? = null,
    val lastAltitudeMeters: Double? = null,
    val lastSpeedMps: Float? = null,
    val lastBearingDegrees: Float? = null,
    val unsyncedLogCount: Int = 0,
    val failedLogCount: Int = 0,
    val lastFailureAtMillis: Long? = null,
    val errorMessage: String? = null,
    val isDeviceLocationEnabled: Boolean = true,
) {
    val isLowAccuracy: Boolean
        get() = (lastAccuracyMeters ?: 0f) > 50f
}
