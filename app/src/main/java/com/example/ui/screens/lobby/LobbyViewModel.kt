package com.example.ui.screens.lobby

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.repository.GameRepository
import com.example.domain.model.GameRuleConfig
import com.example.domain.model.GameSession
import com.example.domain.model.MissionItem
import com.example.domain.model.PlayerRole
import com.example.domain.model.RoleAssignmentMode
import com.example.domain.model.TeamFormationMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class LobbyUiState(
    val isLoading: Boolean = true,
    val session: GameSession? = null,
    val isStarting: Boolean = false,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
)

class LobbyViewModel(
    private val gameId: String,
    private val gameRepository: GameRepository,
) : ViewModel() {

    private val _isStarting = MutableStateFlow(false)
    private val _isBusy = MutableStateFlow(false)
    private val _errorMessage = MutableStateFlow<String?>(null)
    private val _statusMessage = MutableStateFlow<String?>(null)

    private val sessionLoadFlow = gameRepository.observeGameById(gameId)
        .map<GameSession?, Pair<Boolean, GameSession?>> { session -> false to session }
        .onStart { emit(true to null) }

    val uiState: StateFlow<LobbyUiState> = combine(
        sessionLoadFlow,
        _isStarting,
        _isBusy,
        _errorMessage,
        _statusMessage,
    ) { loadPair, starting, busy, error, status ->
        LobbyUiState(
            isLoading = loadPair.first,
            session = loadPair.second,
            isStarting = starting,
            isBusy = busy,
            errorMessage = error,
            statusMessage = status,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LobbyUiState(),
    )

    fun clearMessages() {
        _errorMessage.value = null
        _statusMessage.value = null
    }

    fun toggleReady() {
        viewModelScope.launch {
            _errorMessage.value = null
            gameRepository.toggleReadyInLobby(gameId)
                .onFailure { err -> _errorMessage.value = err.message ?: "準備状態の更新に失敗しました" }
        }
    }

    fun saveManualTeam(
        teamId: String?,
        teamName: String,
        role: PlayerRole,
        memberIds: List<String>,
        onSaved: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            gameRepository.saveManualTeam(
                gameId = gameId,
                teamId = teamId,
                teamName = teamName,
                role = role,
                memberIds = memberIds,
            ).onSuccess {
                _isBusy.value = false
                _statusMessage.value = if (teamId == null) "チームを追加しました" else "チームを更新しました"
                onSaved()
            }.onFailure { err ->
                _isBusy.value = false
                _errorMessage.value = err.message ?: "チームの保存に失敗しました"
            }
        }
    }

    fun deleteTeam(teamId: String) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            gameRepository.deleteTeam(gameId, teamId)
                .onSuccess {
                    _isBusy.value = false
                    _statusMessage.value = "チームを削除し、メンバーを未所属に戻しました"
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _errorMessage.value = err.message ?: "チームの削除に失敗しました"
                }
        }
    }

    fun movePlayerToTeam(playerId: String, targetTeamId: String?) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            gameRepository.movePlayerToTeam(gameId, playerId, targetTeamId)
                .onSuccess {
                    _isBusy.value = false
                    _statusMessage.value = if (targetTeamId == null) "参加者を未所属に戻しました" else "所属チームを更新しました"
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _errorMessage.value = err.message ?: "チーム変更に失敗しました"
                }
        }
    }

    fun assignPlayerRoleAndTeam(
        playerId: String,
        role: PlayerRole,
        targetTeamId: String,
        targetTeamName: String,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            gameRepository.assignPlayerRoleAndTeam(
                gameId = gameId,
                playerId = playerId,
                role = role,
                targetTeamId = targetTeamId,
                targetTeamName = targetTeamName,
            ).onSuccess {
                _isBusy.value = false
                _statusMessage.value = "${targetTeamName} に割り当てました"
            }.onFailure { err ->
                _isBusy.value = false
                _errorMessage.value = err.message ?: "役割・チームの割り当てに失敗しました"
            }
        }
    }

    fun randomizeTeams(
        oniTeamCount: Int,
        runnerTeamCount: Int,
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            gameRepository.randomizeTeams(
                gameId = gameId,
                oniTeamCount = oniTeamCount,
                runnerTeamCount = runnerTeamCount,
            ).onSuccess {
                _isBusy.value = false
                _statusMessage.value = "ランダム編成を適用しました"
                onDone()
            }.onFailure { err ->
                _isBusy.value = false
                _errorMessage.value = err.message ?: "ランダム編成に失敗しました"
            }
        }
    }

    fun updateTeamFormationMode(
        mode: TeamFormationMode,
        autoOniTeamCount: Int,
        autoRunnerTeamCount: Int,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            gameRepository.updateTeamFormationMode(
                gameId = gameId,
                mode = mode,
                autoOniTeamCount = autoOniTeamCount,
                autoRunnerTeamCount = autoRunnerTeamCount,
            ).onSuccess {
                _isBusy.value = false
            }.onFailure { err ->
                _isBusy.value = false
                _errorMessage.value = err.message ?: "編成方式の変更に失敗しました"
            }
        }
    }

    fun saveLobbySettings(
        title: String,
        areaLabel: String,
        startTimeMillis: Long,
        endTimeMillis: Long,
        oniCount: Int,
        runnerCount: Int,
        maxPlayers: Int,
        teamFormationMode: TeamFormationMode,
        autoOniTeamCount: Int,
        autoRunnerTeamCount: Int,
        rules: GameRuleConfig,
        missionTemplates: List<MissionItem>? = null,
        onSaved: () -> Unit,
    ) {
        val roleAssignmentMode = if (teamFormationMode == TeamFormationMode.AUTO) {
            RoleAssignmentMode.RANDOM
        } else {
            RoleAssignmentMode.MANUAL
        }
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            gameRepository.updateLobbySettings(
                gameId = gameId,
                title = title,
                areaLabel = areaLabel,
                startTimeMillis = startTimeMillis,
                endTimeMillis = endTimeMillis,
                oniCount = oniCount,
                runnerCount = runnerCount,
                maxPlayers = maxPlayers,
                teamFormationMode = teamFormationMode,
                autoOniTeamCount = autoOniTeamCount,
                autoRunnerTeamCount = autoRunnerTeamCount,
                roleAssignmentMode = roleAssignmentMode,
                rules = rules,
                missionTemplates = missionTemplates,
            ).onSuccess {
                _isBusy.value = false
                _statusMessage.value = "待機ルームの設定を更新しました"
                onSaved()
            }.onFailure { err ->
                _isBusy.value = false
                _errorMessage.value = err.message ?: "設定の更新に失敗しました"
            }
        }
    }

    fun dissolveLobby(onDissolved: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            gameRepository.dissolveLobby(gameId)
                .onSuccess {
                    _isBusy.value = false
                    onDissolved()
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _errorMessage.value = err.message ?: "解散に失敗しました"
                }
        }
    }

    fun leaveLobby(onLeft: () -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            gameRepository.leaveLobby(gameId)
                .onSuccess {
                    _isBusy.value = false
                    onLeft()
                }
                .onFailure { err ->
                    _isBusy.value = false
                    _errorMessage.value = err.message ?: "離脱に失敗しました"
                }
        }
    }

    fun startGame(onStarted: (String) -> Unit) {
        viewModelScope.launch {
            _isStarting.value = true
            _errorMessage.value = null
            gameRepository.startGameFromLobby(gameId)
                .onSuccess { active ->
                    _isStarting.value = false
                    onStarted(active.id)
                }
                .onFailure { err ->
                    _isStarting.value = false
                    _errorMessage.value = err.message ?: "開始に失敗しました"
                }
        }
    }

    companion object {
        fun factory(gameId: String, gameRepository: GameRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return LobbyViewModel(gameId, gameRepository) as T
                }
            }
    }
}
