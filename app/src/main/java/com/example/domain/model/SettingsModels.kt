package com.example.domain.model

enum class AppThemeMode(val labelJa: String, val descriptionJa: String) {
    LIGHT("ライト", "白を基調とした明るく見やすい表示"),
    DARK("ダーク", "黒・ネイビーを基調とした低照度向け表示"),
    SYSTEM("システム設定に従う", "端末のダークテーマ設定に合わせて自動切替"),
}

enum class AppPlayMode(val labelJa: String, val descriptionJa: String) {
    ONLINE_FIREBASE("オンラインモード（Firebase）", "複数端末でリアルタイムに待機室を作成・参加・同期"),
    LOCAL_DEMO("ローカル仮データモード", "端末内のデモデータでオフライン単体確認"),
}

data class UserPreferences(
    val playerId: String = "local_player_self",
    val playerName: String = "タクヤ（あなた）",
    val avatarUri: String? = null,
    val accountStatusLabel: String = "未サインイン",
    val firebaseUid: String? = null,
    val email: String? = null,
    val isSignedIn: Boolean = false,
)

data class NotificationPreferences(
    val notificationsEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val notifyGameStartEnd: Boolean = true,
    val notifyCapture: Boolean = true,
    val notifyMissionIssued: Boolean = true,
    val notifyMissionCompleted: Boolean = true,
    val notifyRewardGranted: Boolean = true,
)

data class LocationPreferences(
    val gpsLoggingEnabled: Boolean = true,
    val gpsIntervalSeconds: Int = 10,
    val backgroundServiceEnabled: Boolean = true,
)

data class PrivacyPreferences(
    val consentInGameLocationSnapshot: Boolean = true,
    val consentPostGameRouteHistory: Boolean = true,
    val shareRouteWithParticipants: Boolean = true,
)

data class AppSettingsState(
    val themeMode: AppThemeMode = AppThemeMode.LIGHT,
    val playMode: AppPlayMode = AppPlayMode.ONLINE_FIREBASE,
    val user: UserPreferences = UserPreferences(),
    val notifications: NotificationPreferences = NotificationPreferences(),
    val location: LocationPreferences = LocationPreferences(),
    val privacy: PrivacyPreferences = PrivacyPreferences(),
    val isFirebaseConfigured: Boolean = false,
    val mapEngineLabel: String = "MapLibre Native + OpenStreetMap（APIキー不要）",
    val cachedGpsLogCount: Int = 0,
)

