package com.example.data.firebase

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.example.data.local.UserPreferencesDataStore
import com.example.data.repository.FirebaseAuthGateway
import com.example.data.repository.FirebaseAuthState
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

tailrec fun Context?.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

class FirebaseAuthGatewayImpl(
    private val appContext: Context,
    private val preferencesDataStore: UserPreferencesDataStore,
) : FirebaseAuthGateway {

    override val isConfigured: Boolean = true

    private val gatewayScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val auth: FirebaseAuth by lazy {
        ensureFirebaseApp()
        Firebase.auth
    }
    private val db: FirebaseFirestore by lazy {
        ensureFirebaseApp()
        FirebaseFirestore.getInstance(appContext.getString(R.string.firestore_database_id))
    }
    private val credentialManager: CredentialManager by lazy {
        CredentialManager.create(appContext)
    }

    private fun ensureFirebaseApp() {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            runCatching { FirebaseApp.initializeApp(appContext) }
        }
    }

    private val _authState = MutableStateFlow(userToState(runCatching { auth.currentUser }.getOrNull()))
    override val authState: StateFlow<FirebaseAuthState> = _authState.asStateFlow()

    private val authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        _authState.update { prev ->
            userToState(firebaseAuth.currentUser).copy(
                isBusy = false,
                errorMessage = prev.errorMessage,
            )
        }
    }

    init {
        runCatching {
            auth.addAuthStateListener(authListener)
            auth.currentUser?.let { existing ->
                gatewayScope.launch {
                    runCatching { syncUserProfileInternal(existing) }
                }
            }
        }
    }

    private fun userToState(user: FirebaseUser?): FirebaseAuthState {
        return if (user == null) {
            FirebaseAuthState(isSignedIn = false)
        } else {
            FirebaseAuthState(
                isSignedIn = true,
                uid = user.uid,
                displayName = user.displayName,
                email = user.email,
                photoUrl = user.photoUrl?.toString(),
            )
        }
    }

    override suspend fun getCurrentPlayerUid(): String {
        return auth.currentUser?.uid ?: ""
    }

    override suspend fun signInWithGooglePlaceholder(): Result<String> =
        Result.failure(IllegalStateException("ActivityコンテキストからGoogleサインインを実行してください。"))

    override suspend fun attemptSilentSignIn(context: Context): Result<String> {
        val current = auth.currentUser
        if (current != null) {
            syncUserProfileInternal(current)
            return Result.success(current.uid)
        }
        val activity = context.findActivity() ?: return Result.failure(IllegalStateException("画面コンテキストを取得できません"))
        return try {
            val webClientId = appContext.getString(R.string.default_web_client_id)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(true)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()
            val response = credentialManager.getCredential(activity, request)
            handleGoogleCredential(response.credential)
        } catch (e: CancellationException) {
            throw e
        } catch (_: NoCredentialException) {
            // 過去に連携済みのGoogleアカウントがない場合はエラー表示せず、サインインボタンから実行してもらう
            Result.failure(IllegalStateException("未サインイン"))
        } catch (_: GetCredentialCancellationException) {
            Result.failure(IllegalStateException("サインインがキャンセルされました"))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun signInWithGoogle(activityContext: Context): Result<String> {
        val activity = activityContext.findActivity()
            ?: return Result.failure(IllegalStateException("サインイン画面を起動できませんでした。"))

        _authState.update { it.copy(isBusy = true, errorMessage = null) }
        return try {
            val webClientId = appContext.getString(R.string.default_web_client_id)
            val signInOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()
            val response = credentialManager.getCredential(activity, request)
            handleGoogleCredential(response.credential)
        } catch (e: CancellationException) {
            _authState.update { it.copy(isBusy = false) }
            throw e
        } catch (_: GetCredentialCancellationException) {
            val msg = "Googleサインインがキャンセルされました。"
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            Result.failure(IllegalStateException(msg))
        } catch (e: NoCredentialException) {
            val msg = "端末に利用可能なGoogleアカウントが見つかりません。Googleアカウントを追加して再試行してください。"
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            Result.failure(IllegalStateException(msg))
        } catch (e: GetCredentialException) {
            val msg = "Googleサインインに失敗しました: ${e.localizedMessage ?: e.type}"
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            Result.failure(IllegalStateException(msg, e))
        } catch (t: Throwable) {
            val msg = toJapaneseFirestoreErrorMessage(t, "Googleサインインに失敗しました。")
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            Result.failure(IllegalStateException(msg, t))
        }
    }

    private suspend fun handleGoogleCredential(credential: androidx.credentials.Credential): Result<String> {
        if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            val msg = "サポートされていない認証情報です。"
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            return Result.failure(IllegalStateException(msg))
        }
        val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
        val firebaseCred = GoogleAuthProvider.getCredential(googleCred.idToken, null)
        val authResult = auth.signInWithCredential(firebaseCred).await()
        val user = authResult.user
            ?: return Result.failure(IllegalStateException("Firebaseユーザー情報の取得に失敗しました。"))

        // 初回サインイン時にGoogle表示名を既定値として保存（既存名がカスタマイズ済みなら尊重）
        val prefs = preferencesDataStore.settingsFlow.first()
        val currentSavedName = prefs.user.playerName
        val googleName = user.displayName?.trim()?.take(40)
        if (!googleName.isNullOrBlank() && (currentSavedName == "タクヤ（あなた）" || currentSavedName == "プレイヤー")) {
            preferencesDataStore.updatePlayerName(googleName)
        }
        if (prefs.user.avatarUri == null && user.photoUrl != null) {
            preferencesDataStore.updateAvatarUri(user.photoUrl.toString())
        }

        val syncRes = syncUserProfileInternal(user)
        _authState.update {
            userToState(user).copy(
                isBusy = false,
                errorMessage = syncRes.exceptionOrNull()?.let { err ->
                    toJapaneseFirestoreErrorMessage(err, "プロフィールの同期に失敗しました。")
                },
            )
        }
        return if (syncRes.isSuccess) {
            Result.success(user.uid)
        } else {
            Result.failure(syncRes.exceptionOrNull() ?: IllegalStateException("プロフィール同期エラー"))
        }
    }

    private suspend fun syncUserProfileInternal(user: FirebaseUser): Result<Unit> {
        val prefs = preferencesDataStore.settingsFlow.first()
        val effectiveName = prefs.user.playerName.ifBlank { user.displayName ?: "プレイヤー" }.trim().take(40)
        val effectivePhoto = prefs.user.avatarUri ?: user.photoUrl?.toString()
        return writeUserProfile(user.uid, effectiveName, effectivePhoto)
    }

    override suspend fun syncUserProfile(displayName: String, avatarUri: String?): Result<Unit> {
        val user = auth.currentUser ?: return Result.success(Unit)
        val prefs = preferencesDataStore.settingsFlow.first()
        val safeName = displayName.trim().ifBlank { user.displayName ?: "プレイヤー" }.take(40)
        val safePhoto = avatarUri ?: prefs.user.avatarUri ?: user.photoUrl?.toString()
        return writeUserProfile(user.uid, safeName, safePhoto)
    }

    private suspend fun writeUserProfile(uid: String, displayName: String, photoUri: String?): Result<Unit> {
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val snap = docRef.get().await()
            val safePhoto = photoUri?.takeIf { it.isNotBlank() && it.length <= 500 }
            if (snap.exists()) {
                val updateMap = buildMap<String, Any> {
                    put("displayName", displayName)
                    if (safePhoto != null) {
                        put("profileImage", safePhoto)
                    }
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updateMap).await()
            } else {
                val createMap = UserProfileDto(
                    uid = uid,
                    displayName = displayName,
                    profileImage = safePhoto,
                ).toCreateMap()
                docRef.set(createMap).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "ユーザープロフィールの保存に失敗しました"), e))
        }
    }

    override suspend fun signOut(onBeforeSignOut: suspend () -> Unit) {
        withContext(NonCancellable) {
            onBeforeSignOut()
            runCatching { auth.signOut() }
            runCatching { credentialManager.clearCredentialState(ClearCredentialStateRequest()) }
            _authState.value = FirebaseAuthState(isSignedIn = false)
        }
    }

    override fun clearAuthError() {
        _authState.update { it.copy(errorMessage = null) }
    }
}
