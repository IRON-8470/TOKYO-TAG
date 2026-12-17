package com.example.data.firebase

import android.util.Log
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

fun handleFirestoreError(exception: Throwable, operationType: OperationType, path: String?): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val auth = runCatching { FirebaseAuth.getInstance() }.getOrNull()
    val currentUser = auth?.currentUser

    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", provider.email)
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", currentUser?.email)
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}

fun toJapaneseFirestoreErrorMessage(exception: Throwable, fallback: String): String {
    val causes = generateSequence(exception) { it.cause }.toList()
    val firestoreEx = causes.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
    val networkEx = causes.filterIsInstance<FirebaseNetworkException>().firstOrNull()
    if (networkEx != null) {
        return "ネットワーク接続エラーが発生しました。通信状態を確認して再試行してください。"
    }
    return when (firestoreEx?.code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            "アクセス権限が拒否されました。ログイン状態またはホスト権限・ルール状態を確認してください。"
        FirebaseFirestoreException.Code.UNAVAILABLE,
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
            "サーバーとの通信に失敗しました。通信環境を確認して再試行してください。"
        FirebaseFirestoreException.Code.NOT_FOUND ->
            "対象のデータまたはルームが見つかりませんでした。"
        FirebaseFirestoreException.Code.ALREADY_EXISTS ->
            "既に登録済みのデータと重複しています。再試行してください。"
        FirebaseFirestoreException.Code.UNAUTHENTICATED ->
            "認証セッションが無効です。Googleアカウントでサインインし直してください。"
        FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
            "Firestoreの利用上限に達しました。しばらく時間を置いてからお試しください。"
        else -> exception.localizedMessage?.takeIf { it.isNotBlank() } ?: fallback
    }
}
