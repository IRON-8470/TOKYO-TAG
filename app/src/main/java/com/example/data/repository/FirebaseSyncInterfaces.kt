package com.example.data.repository

import android.content.Context
import com.example.domain.model.GameSession
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.WinnerSide
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class BackendIntegrationStatus(
    val isFirebaseConfigured: Boolean = false,
    val isAuthConnected: Boolean = false,
    val isFirestoreConnected: Boolean = false,
    val isCloudFunctionsReady: Boolean = false,
    val mapEngineLabel: String = "MapLibre Native + OpenStreetMap（APIキー不要）",
    val setupNotes: String = "google-services.json および Cloud Functions 未構成のため、ローカル仮データモードで動作しています。",
)

data class FirebaseAuthState(
    val isSignedIn: Boolean = false,
    val uid: String? = null,
    val displayName: String? = null,
    val email: String? = null,
    val photoUrl: String? = null,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
)

interface FirebaseAuthGateway {
    val isConfigured: Boolean
    val authState: StateFlow<FirebaseAuthState>
    suspend fun getCurrentPlayerUid(): String
    suspend fun signInWithGooglePlaceholder(): Result<String>
    suspend fun attemptSilentSignIn(context: Context): Result<String>
    suspend fun signInWithGoogle(activityContext: Context): Result<String>
    suspend fun syncUserProfile(displayName: String, avatarUri: String? = null): Result<Unit>
    suspend fun signOut(onBeforeSignOut: suspend () -> Unit = {})
    fun clearAuthError()
}

interface CloudFunctionsGameAuthority {
    val isConfigured: Boolean
    suspend fun requestStartGame(gameId: String): Result<GameSession>
    suspend fun requestConfirmTeamCapture(gameId: String, catcherId: String, teamId: String): Result<Unit>
    suspend fun requestMissionCompletion(gameId: String, missionId: String, playerId: String): Result<Unit>
    suspend fun requestUseReward(gameId: String, rewardId: String, playerId: String): Result<Unit>
    suspend fun requestEndGame(gameId: String, winnerSide: WinnerSide): Result<Unit>
}

interface FirestoreGpsSyncGateway {
    val isConfigured: Boolean
    suspend fun uploadUnsyncedLogs(logs: List<GpsLogPoint>): Result<List<Long>>
}

class UnconfiguredBackendStub : FirebaseAuthGateway, CloudFunctionsGameAuthority, FirestoreGpsSyncGateway {
    override val isConfigured: Boolean = false
    override val authState: StateFlow<FirebaseAuthState> = MutableStateFlow(FirebaseAuthState())

    override suspend fun getCurrentPlayerUid(): String = "local_player_self"

    override suspend fun signInWithGooglePlaceholder(): Result<String> =
        Result.failure(IllegalStateException("Firebase Authentication が未設定です"))

    override suspend fun attemptSilentSignIn(context: Context): Result<String> =
        Result.failure(IllegalStateException("Firebase Authentication が未設定です"))

    override suspend fun signInWithGoogle(activityContext: Context): Result<String> =
        Result.failure(IllegalStateException("Firebase Authentication が未設定です"))

    override suspend fun syncUserProfile(displayName: String, avatarUri: String?): Result<Unit> =
        Result.success(Unit)

    override suspend fun signOut(onBeforeSignOut: suspend () -> Unit) {
        onBeforeSignOut()
    }

    override fun clearAuthError() = Unit

    override suspend fun requestStartGame(gameId: String): Result<GameSession> =
        Result.failure(IllegalStateException("Cloud Functions が未設定です（第3段階で連携予定）"))

    override suspend fun requestConfirmTeamCapture(gameId: String, catcherId: String, teamId: String): Result<Unit> =
        Result.failure(IllegalStateException("Cloud Functions が未設定です（第3段階で連携予定）"))

    override suspend fun requestMissionCompletion(gameId: String, missionId: String, playerId: String): Result<Unit> =
        Result.failure(IllegalStateException("Cloud Functions が未設定です（第3段階で連携予定）"))

    override suspend fun requestUseReward(gameId: String, rewardId: String, playerId: String): Result<Unit> =
        Result.failure(IllegalStateException("Cloud Functions が未設定です（第3段階で連携予定）"))

    override suspend fun requestEndGame(gameId: String, winnerSide: WinnerSide): Result<Unit> =
        Result.failure(IllegalStateException("Cloud Functions が未設定です（第3段階で連携予定）"))

    override suspend fun uploadUnsyncedLogs(logs: List<GpsLogPoint>): Result<List<Long>> =
        Result.failure(IllegalStateException("第2段階ではGPSログのFirestore連続送信は対象外です"))
}
