package com.example.ui.screens.join

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.UserPreferencesDataStore
import com.example.data.repository.FirebaseAuthGateway
import com.example.data.repository.GameRepository
import com.example.domain.model.AppPlayMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class JoinGameUiState(
    val codeInput: String = "",
    val isJoining: Boolean = false,
    val errorMessage: String? = null,
    val sampleCodes: List<Pair<String, String>> = emptyList(),
    val cameraPermissionGranted: Boolean = false,
    val showQrScannerPreview: Boolean = false,
    val playMode: AppPlayMode = AppPlayMode.ONLINE_FIREBASE,
    val requiresSignIn: Boolean = false,
    val isSigningIn: Boolean = false,
)

class JoinGameViewModel(
    private val gameRepository: GameRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val authGateway: FirebaseAuthGateway,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        JoinGameUiState(sampleCodes = gameRepository.getSampleLobbyCodes())
    )
    val uiState: StateFlow<JoinGameUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(preferencesDataStore.settingsFlow, authGateway.authState) { settings, auth ->
                Triple(
                    settings.playMode,
                    settings.playMode == AppPlayMode.ONLINE_FIREBASE && !auth.isSignedIn,
                    auth.isBusy,
                )
            }.collect { (mode, needsSignIn, authBusy) ->
                _uiState.update {
                    it.copy(
                        playMode = mode,
                        requiresSignIn = needsSignIn,
                        isSigningIn = authBusy,
                        sampleCodes = if (mode == AppPlayMode.LOCAL_DEMO) gameRepository.getSampleLobbyCodes() else emptyList(),
                    )
                }
            }
        }
    }

    fun signInWithGoogle(context: Context) {
        viewModelScope.launch {
            authGateway.signInWithGoogle(context)
                .onSuccess { _uiState.update { it.copy(errorMessage = null) } }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun onCodeChange(input: String) {
        val digitsOnly = input.filter { it.isDigit() }.take(6)
        _uiState.update { it.copy(codeInput = digitsOnly, errorMessage = null) }
    }

    fun onCameraPermissionResult(granted: Boolean) {
        _uiState.update {
            it.copy(
                cameraPermissionGranted = granted,
                showQrScannerPreview = granted,
                errorMessage = if (!granted) "QRコード読み取りにはカメラ権限が必要です。6桁コードの手入力でも参加できます。" else null,
            )
        }
    }

    fun closeQrPreview() {
        _uiState.update { it.copy(showQrScannerPreview = false) }
    }

    fun joinWithCode(codeOverride: String? = null, onJoined: (String) -> Unit) {
        val code = codeOverride ?: _uiState.value.codeInput
        viewModelScope.launch {
            _uiState.update { it.copy(isJoining = true, errorMessage = null) }
            val name = preferencesDataStore.settingsFlow.first().user.playerName
            val result = gameRepository.joinGameByCode(code, name)
            result.onSuccess { session ->
                _uiState.update { it.copy(isJoining = false) }
                onJoined(session.id)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isJoining = false,
                        errorMessage = err.message ?: "参加に失敗しました",
                    )
                }
            }
        }
    }

    companion object {
        fun factory(
            gameRepository: GameRepository,
            preferencesDataStore: UserPreferencesDataStore,
            authGateway: FirebaseAuthGateway,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return JoinGameViewModel(gameRepository, preferencesDataStore, authGateway) as T
            }
        }
    }
}
