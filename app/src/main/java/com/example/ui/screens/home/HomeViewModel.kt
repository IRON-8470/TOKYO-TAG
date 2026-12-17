package com.example.ui.screens.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.UserPreferencesDataStore
import com.example.data.repository.DualModeGameRepository
import com.example.data.repository.FirebaseAuthGateway
import com.example.data.repository.FirebaseAuthState
import com.example.data.repository.GameRepository
import com.example.data.repository.LocationRepository
import com.example.domain.model.AppPlayMode
import com.example.domain.model.AppSettingsState
import com.example.domain.model.GameSession
import com.example.domain.model.SyncState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val playerName: String = "タクヤ（あなた）",
    val playMode: AppPlayMode = AppPlayMode.ONLINE_FIREBASE,
    val isSignedIn: Boolean = false,
    val firebaseUid: String? = null,
    val authBusy: Boolean = false,
    val authErrorMessage: String? = null,
    val onlineErrorMessage: String? = null,
    val activeGame: GameSession? = null,
    val lobbyGame: GameSession? = null,
    val recentPastGame: GameSession? = null,
    val pastGameCount: Int = 0,
    val syncState: SyncState = SyncState.ONLINE,
    val unsyncedLogCount: Int = 0,
    val isFirebaseConfigured: Boolean = true,
)

class HomeViewModel(
    private val gameRepository: GameRepository,
    locationRepository: LocationRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val authGateway: FirebaseAuthGateway,
) : ViewModel() {

    private val dualModeRepo: DualModeGameRepository? = gameRepository as? DualModeGameRepository

    val uiState: StateFlow<HomeUiState> = combine(
        preferencesDataStore.settingsFlow,
        gameRepository.activeGame,
        gameRepository.lobbyGame,
        gameRepository.pastGames,
        gameRepository.syncState,
        locationRepository.unsyncedCount,
        authGateway.authState,
        dualModeRepo?.onlineErrorMessage ?: kotlinx.coroutines.flow.flowOf(null),
    ) { values ->
        val settings = values[0] as AppSettingsState
        val active = values[1] as GameSession?
        val lobby = values[2] as GameSession?
        @Suppress("UNCHECKED_CAST")
        val past = values[3] as List<GameSession>
        val sync = values[4] as SyncState
        val unsynced = values[5] as Int
        val auth = values[6] as FirebaseAuthState
        val onlineError = values[7] as String?

        HomeUiState(
            playerName = settings.user.playerName,
            playMode = settings.playMode,
            isSignedIn = auth.isSignedIn,
            firebaseUid = auth.uid,
            authBusy = auth.isBusy,
            authErrorMessage = auth.errorMessage,
            onlineErrorMessage = onlineError,
            activeGame = active,
            lobbyGame = lobby,
            recentPastGame = past.firstOrNull(),
            pastGameCount = past.size,
            syncState = sync,
            unsyncedLogCount = unsynced,
            isFirebaseConfigured = gameRepository.backendStatus.isFirebaseConfigured,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HomeUiState(),
    )

    fun signInWithGoogle(context: Context) {
        viewModelScope.launch {
            authGateway.signInWithGoogle(context)
        }
    }

    fun retryOnlineSync() {
        dualModeRepo?.retryOnlineSync()
    }

    fun switchPlayMode(mode: AppPlayMode) {
        viewModelScope.launch {
            preferencesDataStore.updatePlayMode(mode)
        }
    }

    fun clearAuthError() {
        authGateway.clearAuthError()
    }

    fun refreshOnResume() {
        viewModelScope.launch {
            gameRepository.refreshActiveGameOnResume()
        }
    }

    companion object {
        fun factory(
            gameRepository: GameRepository,
            locationRepository: LocationRepository,
            preferencesDataStore: UserPreferencesDataStore,
            authGateway: FirebaseAuthGateway,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return HomeViewModel(gameRepository, locationRepository, preferencesDataStore, authGateway) as T
            }
        }
    }
}
