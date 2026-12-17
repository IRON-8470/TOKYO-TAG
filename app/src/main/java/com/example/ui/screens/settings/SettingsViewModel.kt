package com.example.ui.screens.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.firebase.FirestoreGameRepository
import com.example.data.local.UserPreferencesDataStore
import com.example.data.repository.FirebaseAuthGateway
import com.example.data.repository.FirebaseAuthState
import com.example.data.repository.GameRepository
import com.example.data.repository.LocationRepository
import com.example.domain.model.AppPlayMode
import com.example.domain.model.AppSettingsState
import com.example.domain.model.AppThemeMode
import com.example.domain.model.GpsStatus
import com.example.domain.model.LocationPreferences
import com.example.domain.model.NotificationPreferences
import com.example.domain.model.PrivacyPreferences
import com.example.domain.model.SyncState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettingsState = AppSettingsState(),
    val gpsStatus: GpsStatus = GpsStatus(),
    val authState: FirebaseAuthState = FirebaseAuthState(),
    val syncState: SyncState = SyncState.ONLINE,
    val statusMessage: String? = null,
)

class SettingsViewModel(
    private val preferencesDataStore: UserPreferencesDataStore,
    private val locationRepository: LocationRepository,
    private val gameRepository: GameRepository,
    private val authGateway: FirebaseAuthGateway,
    private val firestoreRepository: FirestoreGameRepository,
) : ViewModel() {

    private val _statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        preferencesDataStore.settingsFlow,
        locationRepository.gpsStatus,
        locationRepository.totalLocalLogCount,
        authGateway.authState,
        gameRepository.syncState,
        _statusMessage,
    ) { values ->
        val prefs = values[0] as AppSettingsState
        val gps = values[1] as GpsStatus
        val totalLogs = values[2] as Int
        val auth = values[3] as FirebaseAuthState
        val sync = values[4] as SyncState
        val msg = values[5] as String?

        val enrichedUser = prefs.user.copy(
            playerId = if (auth.isSignedIn && !auth.uid.isNullOrBlank()) auth.uid else prefs.user.playerId,
            firebaseUid = auth.uid,
            email = auth.email,
            isSignedIn = auth.isSignedIn,
            accountStatusLabel = when {
                prefs.playMode == AppPlayMode.LOCAL_DEMO -> "ローカル仮データID（オフライン検証中）"
                auth.isSignedIn -> "Firebase認証済み（UID: ${auth.uid?.take(8)}...）"
                else -> "未サインイン（Googleサインインが必要）"
            },
        )

        SettingsUiState(
            settings = prefs.copy(
                user = enrichedUser,
                isFirebaseConfigured = gameRepository.backendStatus.isFirebaseConfigured,
                mapEngineLabel = gameRepository.backendStatus.mapEngineLabel,
                cachedGpsLogCount = totalLogs,
            ),
            gpsStatus = gps,
            authState = auth,
            syncState = sync,
            statusMessage = msg ?: auth.errorMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState(),
    )

    fun updateThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            preferencesDataStore.updateThemeMode(mode)
        }
    }

    fun updatePlayMode(mode: AppPlayMode) {
        viewModelScope.launch {
            preferencesDataStore.updatePlayMode(mode)
            _statusMessage.value = "${mode.labelJa} に切り替えました"
        }
    }

    fun signInWithGoogle(context: Context) {
        viewModelScope.launch {
            authGateway.signInWithGoogle(context)
                .onSuccess { uid ->
                    _statusMessage.value = "Googleアカウントでサインインしました（UID: ${uid.take(8)}...）"
                }
                .onFailure { err ->
                    _statusMessage.value = err.message ?: "サインインに失敗しました"
                }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            authGateway.signOut(
                onBeforeSignOut = {
                    firestoreRepository.detachAllListenersOnSignOut()
                }
            )
            _statusMessage.value = "サインアウトしました"
        }
    }

    fun updatePlayerName(name: String) {
        viewModelScope.launch {
            val safe = name.trim().ifBlank { "プレイヤー" }.take(40)
            preferencesDataStore.updatePlayerName(safe)
            val avatar = preferencesDataStore.settingsFlow.first().user.avatarUri
            val syncRes = authGateway.syncUserProfile(safe, avatar)
            _statusMessage.value = if (syncRes.isSuccess) {
                "プレイヤー名を保存し、クラウドプロフィールを更新しました"
            } else {
                "端末に保存しました（クラウド同期エラー: ${syncRes.exceptionOrNull()?.message ?: ""}）"
            }
        }
    }

    fun updateAvatarUri(uri: String?) {
        viewModelScope.launch {
            preferencesDataStore.updateAvatarUri(uri)
            val name = preferencesDataStore.settingsFlow.first().user.playerName
            authGateway.syncUserProfile(name, uri)
            _statusMessage.value = "プロフィール画像を更新しました"
        }
    }

    fun updateNotifications(transform: (NotificationPreferences) -> NotificationPreferences) {
        viewModelScope.launch { preferencesDataStore.updateNotifications(transform) }
    }

    fun updateLocation(transform: (LocationPreferences) -> LocationPreferences) {
        viewModelScope.launch { preferencesDataStore.updateLocation(transform) }
    }

    fun updatePrivacy(transform: (PrivacyPreferences) -> PrivacyPreferences) {
        viewModelScope.launch {
            val previousConsent = preferencesDataStore.settingsFlow.first().privacy.consentInGameLocationSnapshot
            preferencesDataStore.updatePrivacy(transform)
            val currentConsent = preferencesDataStore.settingsFlow.first().privacy.consentInGameLocationSnapshot
            if (previousConsent != currentConsent) {
                gameRepository.updateLocationConsent(currentConsent)
                    .onFailure { err ->
                        _statusMessage.value = "公開同意設定の同期エラー: ${err.message ?: "再試行してください"}"
                    }
            }
        }
    }

    fun refreshPermissions(hasLocation: Boolean, hasNotification: Boolean) {
        locationRepository.updatePermissionState(hasLocation, hasNotification)
    }

    fun deleteAllSavedData() {
        viewModelScope.launch {
            gameRepository.deleteAllLocalHistory()
            _statusMessage.value = "端末内に保存されたGPSログおよびローカル履歴を削除しました"
        }
    }

    fun clearMessage() {
        _statusMessage.value = null
        authGateway.clearAuthError()
    }

    companion object {
        fun factory(
            preferencesDataStore: UserPreferencesDataStore,
            locationRepository: LocationRepository,
            gameRepository: GameRepository,
            authGateway: FirebaseAuthGateway,
            firestoreRepository: FirestoreGameRepository,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(
                    preferencesDataStore = preferencesDataStore,
                    locationRepository = locationRepository,
                    gameRepository = gameRepository,
                    authGateway = authGateway,
                    firestoreRepository = firestoreRepository,
                ) as T
            }
        }
    }
}
