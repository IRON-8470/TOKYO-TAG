package com.example.ui.map

import android.content.Context
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Cache
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class TileHealthState(
    val consecutiveFailures: Int = 0,
    val lastErrorCode: Int? = null,
    val lastErrorMessage: String? = null,
    val lastUpdatedAtMillis: Long = 0L,
) {
    val hasTileLoadError: Boolean
        get() = consecutiveFailures >= TILE_FAILURE_THRESHOLD && lastErrorMessage != null

    companion object {
        const val TILE_FAILURE_THRESHOLD = 4
    }
}

/**
 * MapLibre SDK および OpenStreetMap タイル取得用の OkHttp クライアントを初期化する。
 * - OpenStreetMap Tile Usage Policy に従い、識別可能な User-Agent を付与する。
 * - サーバーの Cache-Control / Expires / ETag を尊重する標準 HTTP ディスクキャッシュを有効化する。
 * - パン/ズームに伴うリクエストキャンセルは失敗としてカウントせず、端末のオフライン状態とも混同しない。
 */
object MapLibreInitializer {

    private val initialized = AtomicBoolean(false)
    private val consecutiveFailures = AtomicInteger(0)
    private val _tileHealth = MutableStateFlow(TileHealthState())
    val tileHealth: StateFlow<TileHealthState> = _tileHealth.asStateFlow()

    val osmUserAgent: String by lazy {
        "TOKYO-TAG-Android/${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID})"
    }

    fun ensureInitialized(context: Context): Boolean {
        if (initialized.get()) return true
        val appContext = context.applicationContext
        return runCatching {
            MapLibre.getInstance(appContext)
            val cacheDir = File(appContext.cacheDir, "osm_tile_http_cache")
            val httpCache = Cache(cacheDir, 24L * 1024L * 1024L)
            val client = OkHttpClient.Builder()
                .cache(httpCache)
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .addInterceptor(
                    OsmPolicyInterceptor(
                        userAgent = osmUserAgent,
                        isNetworkConnected = { OsmNetworkMonitor.isOnlineNow(appContext) },
                        onSuccess = ::recordTileSuccess,
                        onOnlineFailure = ::recordOnlineTileFailure,
                    )
                )
                .build()
            HttpRequestUtil.setOkHttpClient(client)
            initialized.set(true)
            true
        }.getOrDefault(false)
    }

    fun resetTileHealth() {
        consecutiveFailures.set(0)
        if (_tileHealth.value != TileHealthState()) {
            _tileHealth.value = TileHealthState()
        }
    }

    fun markMapLoadSucceeded() {
        resetTileHealth()
    }

    internal fun recordTileSuccess() {
        if (consecutiveFailures.getAndSet(0) != 0 || _tileHealth.value.lastErrorMessage != null) {
            _tileHealth.value = TileHealthState()
        }
    }

    internal fun recordOnlineTileFailure(statusCode: Int?) {
        val count = consecutiveFailures.incrementAndGet()
        if (count < TileHealthState.TILE_FAILURE_THRESHOLD) return
        val msg = when (statusCode) {
            429 -> "OpenStreetMapサーバーが一時的に混雑しています（一部タイルを取得できません）"
            else -> "一部の地図データを取得できません"
        }
        val current = _tileHealth.value
        val now = System.currentTimeMillis()
        // 短時間に同じ状態を再送し続けないようクールダウンを設ける
        if (current.hasTileLoadError &&
            current.lastErrorCode == statusCode &&
            current.lastErrorMessage == msg &&
            (now - current.lastUpdatedAtMillis) < 5_000L
        ) {
            return
        }
        _tileHealth.value = TileHealthState(
            consecutiveFailures = count,
            lastErrorCode = statusCode,
            lastErrorMessage = msg,
            lastUpdatedAtMillis = now,
        )
    }

    internal class OsmPolicyInterceptor(
        private val userAgent: String,
        private val isNetworkConnected: () -> Boolean,
        private val onSuccess: () -> Unit,
        private val onOnlineFailure: (Int?) -> Unit,
    ) : Interceptor {

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request().newBuilder()
                .header("User-Agent", userAgent)
                .build()

            if (chain.call().isCanceled()) {
                return chain.proceed(request)
            }

            return try {
                val response = chain.proceed(request)
                if (response.isSuccessful || response.code == 304) {
                    onSuccess()
                } else if (response.code >= 400 && isNetworkConnected()) {
                    onOnlineFailure(response.code)
                }
                response
            } catch (e: IOException) {
                if (!isCancellationException(chain.call().isCanceled(), e) && isNetworkConnected()) {
                    onOnlineFailure(null)
                }
                throw e
            }
        }
    }

    internal fun isCancellationException(callCanceled: Boolean, error: IOException): Boolean {
        if (callCanceled) return true
        val msg = error.message ?: ""
        if (msg.equals("Canceled", ignoreCase = true) ||
            msg.contains("cancel", ignoreCase = true) ||
            msg.contains("Socket closed", ignoreCase = true) ||
            msg.contains("stream was reset", ignoreCase = true)
        ) {
            return true
        }
        return error is InterruptedIOException && msg.contains("cancel", ignoreCase = true)
    }
}
