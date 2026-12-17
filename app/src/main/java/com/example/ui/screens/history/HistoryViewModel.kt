package com.example.ui.screens.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.UserPreferencesDataStore
import com.example.data.repository.GameRepository
import com.example.domain.model.GameSession
import com.example.domain.model.GpsLogPoint
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

data class HistoryListUiState(
    val pastGames: List<GameSession> = emptyList(),
)

data class GameDetailUiState(
    val isLoading: Boolean = true,
    val session: GameSession? = null,
    val routeLogs: List<GpsLogPoint> = emptyList(),
    val shareOwnRouteEnabled: Boolean = true,
)

class HistoryViewModel(
    private val gameRepository: GameRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
) : ViewModel() {

    val listUiState: StateFlow<HistoryListUiState> = gameRepository.pastGames
        .combine(preferencesDataStore.settingsFlow) { games, _ ->
            HistoryListUiState(pastGames = games)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = HistoryListUiState(),
        )

    fun observeDetail(gameId: String): Flow<GameDetailUiState> =
        combine(
            gameRepository.observeGameById(gameId)
                .map<GameSession?, Pair<Boolean, GameSession?>> { false to it }
                .onStart { emit(true to null) },
            gameRepository.observeRouteLogsForGame(gameId),
            preferencesDataStore.settingsFlow,
        ) { loadPair, logs, settings ->
            GameDetailUiState(
                isLoading = loadPair.first,
                session = loadPair.second,
                routeLogs = logs,
                shareOwnRouteEnabled = settings.privacy.consentPostGameRouteHistory &&
                    settings.privacy.shareRouteWithParticipants,
            )
        }

    companion object {
        fun factory(
            gameRepository: GameRepository,
            preferencesDataStore: UserPreferencesDataStore,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return HistoryViewModel(gameRepository, preferencesDataStore) as T
            }
        }
    }
}
