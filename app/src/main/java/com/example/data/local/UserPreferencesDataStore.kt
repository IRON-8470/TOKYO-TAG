package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppPlayMode
import com.example.domain.model.AppSettingsState
import com.example.domain.model.AppThemeMode
import com.example.domain.model.LocationPreferences
import com.example.domain.model.NotificationPreferences
import com.example.domain.model.PrivacyPreferences
import com.example.domain.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.tokyoTagDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "tokyo_tag_preferences"
)

class UserPreferencesDataStore(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PLAY_MODE = stringPreferencesKey("play_mode")
        val PLAYER_NAME = stringPreferencesKey("player_name")
        val AVATAR_URI = stringPreferencesKey("avatar_uri")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val VIBRATION_ENABLED = booleanPreferencesKey("vibration_enabled")
        val NOTIFY_GAME_START_END = booleanPreferencesKey("notify_game_start_end")
        val NOTIFY_CAPTURE = booleanPreferencesKey("notify_capture")
        val NOTIFY_MISSION_ISSUED = booleanPreferencesKey("notify_mission_issued")
        val NOTIFY_MISSION_COMPLETED = booleanPreferencesKey("notify_mission_completed")
        val NOTIFY_REWARD_GRANTED = booleanPreferencesKey("notify_reward_granted")
        val GPS_LOGGING_ENABLED = booleanPreferencesKey("gps_logging_enabled")
        val GPS_INTERVAL_SECONDS = intPreferencesKey("gps_interval_seconds")
        val BACKGROUND_SERVICE_ENABLED = booleanPreferencesKey("background_service_enabled")
        val CONSENT_SNAPSHOT = booleanPreferencesKey("consent_snapshot")
        val CONSENT_POST_GAME_ROUTE = booleanPreferencesKey("consent_post_game_route")
        val SHARE_ROUTE_WITH_PARTICIPANTS = booleanPreferencesKey("share_route_with_participants")
    }

    val settingsFlow: Flow<AppSettingsState> = context.tokyoTagDataStore.data.map { prefs ->
        val themeMode = prefs[Keys.THEME_MODE]?.let { raw ->
            enumValues<AppThemeMode>().firstOrNull { it.name == raw }
        } ?: AppThemeMode.LIGHT
        val playMode = prefs[Keys.PLAY_MODE]?.let { raw ->
            enumValues<AppPlayMode>().firstOrNull { it.name == raw }
        } ?: AppPlayMode.ONLINE_FIREBASE

        AppSettingsState(
            themeMode = themeMode,
            playMode = playMode,
            user = UserPreferences(
                playerName = prefs[Keys.PLAYER_NAME] ?: "タクヤ（あなた）",
                avatarUri = prefs[Keys.AVATAR_URI],
            ),
            notifications = NotificationPreferences(
                notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
                vibrationEnabled = prefs[Keys.VIBRATION_ENABLED] ?: true,
                notifyGameStartEnd = prefs[Keys.NOTIFY_GAME_START_END] ?: true,
                notifyCapture = prefs[Keys.NOTIFY_CAPTURE] ?: true,
                notifyMissionIssued = prefs[Keys.NOTIFY_MISSION_ISSUED] ?: true,
                notifyMissionCompleted = prefs[Keys.NOTIFY_MISSION_COMPLETED] ?: true,
                notifyRewardGranted = prefs[Keys.NOTIFY_REWARD_GRANTED] ?: true,
            ),
            location = LocationPreferences(
                gpsLoggingEnabled = prefs[Keys.GPS_LOGGING_ENABLED] ?: true,
                gpsIntervalSeconds = prefs[Keys.GPS_INTERVAL_SECONDS] ?: 10,
                backgroundServiceEnabled = prefs[Keys.BACKGROUND_SERVICE_ENABLED] ?: true,
            ),
            privacy = PrivacyPreferences(
                consentInGameLocationSnapshot = prefs[Keys.CONSENT_SNAPSHOT] ?: true,
                consentPostGameRouteHistory = prefs[Keys.CONSENT_POST_GAME_ROUTE] ?: true,
                shareRouteWithParticipants = prefs[Keys.SHARE_ROUTE_WITH_PARTICIPANTS] ?: true,
            ),
        )
    }

    suspend fun updateThemeMode(mode: AppThemeMode) {
        context.tokyoTagDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updatePlayMode(mode: AppPlayMode) {
        context.tokyoTagDataStore.edit { it[Keys.PLAY_MODE] = mode.name }
    }

    suspend fun updatePlayerName(name: String) {
        context.tokyoTagDataStore.edit { it[Keys.PLAYER_NAME] = name.ifBlank { "プレイヤー" } }
    }

    suspend fun updateAvatarUri(uri: String?) {
        context.tokyoTagDataStore.edit {
            if (uri == null) it.remove(Keys.AVATAR_URI) else it[Keys.AVATAR_URI] = uri
        }
    }

    suspend fun updateNotifications(transform: (NotificationPreferences) -> NotificationPreferences) {
        context.tokyoTagDataStore.edit { prefs ->
            val current = NotificationPreferences(
                notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
                vibrationEnabled = prefs[Keys.VIBRATION_ENABLED] ?: true,
                notifyGameStartEnd = prefs[Keys.NOTIFY_GAME_START_END] ?: true,
                notifyCapture = prefs[Keys.NOTIFY_CAPTURE] ?: true,
                notifyMissionIssued = prefs[Keys.NOTIFY_MISSION_ISSUED] ?: true,
                notifyMissionCompleted = prefs[Keys.NOTIFY_MISSION_COMPLETED] ?: true,
                notifyRewardGranted = prefs[Keys.NOTIFY_REWARD_GRANTED] ?: true,
            )
            val updated = transform(current)
            prefs[Keys.NOTIFICATIONS_ENABLED] = updated.notificationsEnabled
            prefs[Keys.VIBRATION_ENABLED] = updated.vibrationEnabled
            prefs[Keys.NOTIFY_GAME_START_END] = updated.notifyGameStartEnd
            prefs[Keys.NOTIFY_CAPTURE] = updated.notifyCapture
            prefs[Keys.NOTIFY_MISSION_ISSUED] = updated.notifyMissionIssued
            prefs[Keys.NOTIFY_MISSION_COMPLETED] = updated.notifyMissionCompleted
            prefs[Keys.NOTIFY_REWARD_GRANTED] = updated.notifyRewardGranted
        }
    }

    suspend fun updateLocation(transform: (LocationPreferences) -> LocationPreferences) {
        context.tokyoTagDataStore.edit { prefs ->
            val current = LocationPreferences(
                gpsLoggingEnabled = prefs[Keys.GPS_LOGGING_ENABLED] ?: true,
                gpsIntervalSeconds = prefs[Keys.GPS_INTERVAL_SECONDS] ?: 10,
                backgroundServiceEnabled = prefs[Keys.BACKGROUND_SERVICE_ENABLED] ?: true,
            )
            val updated = transform(current)
            prefs[Keys.GPS_LOGGING_ENABLED] = updated.gpsLoggingEnabled
            prefs[Keys.GPS_INTERVAL_SECONDS] = updated.gpsIntervalSeconds
            prefs[Keys.BACKGROUND_SERVICE_ENABLED] = updated.backgroundServiceEnabled
        }
    }

    suspend fun updatePrivacy(transform: (PrivacyPreferences) -> PrivacyPreferences) {
        context.tokyoTagDataStore.edit { prefs ->
            val current = PrivacyPreferences(
                consentInGameLocationSnapshot = prefs[Keys.CONSENT_SNAPSHOT] ?: true,
                consentPostGameRouteHistory = prefs[Keys.CONSENT_POST_GAME_ROUTE] ?: true,
                shareRouteWithParticipants = prefs[Keys.SHARE_ROUTE_WITH_PARTICIPANTS] ?: true,
            )
            val updated = transform(current)
            prefs[Keys.CONSENT_SNAPSHOT] = updated.consentInGameLocationSnapshot
            prefs[Keys.CONSENT_POST_GAME_ROUTE] = updated.consentPostGameRouteHistory
            prefs[Keys.SHARE_ROUTE_WITH_PARTICIPANTS] = updated.shareRouteWithParticipants
        }
    }
}
