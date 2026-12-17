package com.example.ui.screens.game

import com.example.domain.model.GpsSignalState
import com.example.domain.model.GpsStatus

sealed interface UiGpsDisplayState {
    data object NormalActive : UiGpsDisplayState
    data object PermissionDenied : UiGpsDisplayState
    data object LocationDisabled : UiGpsDisplayState
    data object Hidden : UiGpsDisplayState
    data class Unstable(val message: String) : UiGpsDisplayState
    data class SignalLost(val message: String) : UiGpsDisplayState
}

class StatusDebounceEvaluator(
    private val elapsedRealtimeProvider: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private var gpsIssueStartElapsedMs: Long = 0L
    private var lastGpsStateKey: String = ""

    fun evaluateGps(gpsStatus: GpsStatus, isTrackingActive: Boolean): UiGpsDisplayState {
        val nowElapsed = elapsedRealtimeProvider()

        if (!gpsStatus.hasLocationPermission) {
            gpsIssueStartElapsedMs = 0L
            lastGpsStateKey = ""
            return UiGpsDisplayState.PermissionDenied
        }
        if (!gpsStatus.isDeviceLocationEnabled) {
            gpsIssueStartElapsedMs = 0L
            lastGpsStateKey = ""
            return UiGpsDisplayState.LocationDisabled
        }
        if (!isTrackingActive || gpsStatus.signalState == GpsSignalState.STOPPED || gpsStatus.signalState == GpsSignalState.IDLE) {
            gpsIssueStartElapsedMs = 0L
            lastGpsStateKey = ""
            return UiGpsDisplayState.Hidden
        }

        // 一時的な測位待ち(ACQUIRING)では状態表示をちらつかせず、有効状態として落ち着かせる
        val isTrouble = gpsStatus.signalState == GpsSignalState.WEAK_SIGNAL ||
            gpsStatus.signalState == GpsSignalState.SIGNAL_LOST

        if (!isTrouble) {
            gpsIssueStartElapsedMs = 0L
            lastGpsStateKey = ""
            return UiGpsDisplayState.NormalActive
        }

        val stateKey = gpsStatus.signalState.name
        if (stateKey != lastGpsStateKey) {
            lastGpsStateKey = stateKey
            if (gpsIssueStartElapsedMs == 0L) {
                gpsIssueStartElapsedMs = nowElapsed
            }
        } else if (gpsIssueStartElapsedMs == 0L) {
            gpsIssueStartElapsedMs = nowElapsed
        }

        val elapsed = nowElapsed - gpsIssueStartElapsedMs
        if (elapsed < GPS_TROUBLE_DEBOUNCE_MS) {
            return UiGpsDisplayState.NormalActive
        }

        return when (gpsStatus.signalState) {
            GpsSignalState.WEAK_SIGNAL -> {
                val acc = gpsStatus.lastAccuracyMeters?.toInt()
                val suffix = if (acc != null && acc > 0) "（±${acc}m）" else ""
                UiGpsDisplayState.Unstable("GPS精度が低下しています$suffix")
            }
            GpsSignalState.SIGNAL_LOST -> UiGpsDisplayState.SignalLost("GPS信号を取得できません")
            else -> UiGpsDisplayState.NormalActive
        }
    }

    companion object {
        const val GPS_TROUBLE_DEBOUNCE_MS = 15_000L
    }
}
