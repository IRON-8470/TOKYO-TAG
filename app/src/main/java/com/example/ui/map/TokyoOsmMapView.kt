package com.example.ui.map

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.net.ConnectivityReceiver
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

private const val POLYLINE_SOURCE_ID = "tokyo_tag_polylines_source"
private const val POLYLINE_LAYER_ID = "tokyo_tag_polylines_layer"
private const val MARKER_SOURCE_ID = "tokyo_tag_markers_source"
private const val MARKER_HALO_LAYER_ID = "tokyo_tag_markers_halo_layer"
private const val MARKER_CIRCLE_LAYER_ID = "tokyo_tag_markers_circle_layer"

private enum class MapConnectionState {
    NORMAL,
    OFFLINE_NO_MAP,
    OFFLINE_KEEP_MAP,
    STYLE_ERROR,
    PARTIAL_TILE_DEGRADED,
}

/**
 * MapLibre Native for Android + OpenStreetMap タイルを表示する再利用可能なCompose地図コンポーネント。
 * - APIキーやGoogle Cloud請求先アカウント不要
 * - 初期表示は東京駅付近 (35.6812, 139.7671)
 * - 拡大・縮小・スクロール・回転・北向きリセット（コンパス）対応
 * - OpenStreetMap著作権表記を常時表示
 * - 通信切断・スタイル異常・一部タイル取得失敗を明確に区別し、表示済みの地図を可能な限り維持する
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun TokyoOsmMapView(
    overlayData: TacticalMapOverlayData,
    modifier: Modifier = Modifier,
    initialCenter: MapCoordinate = OsmTileConfig.TOKYO_STATION_COORDINATE,
    initialZoom: Double = OsmTileConfig.DEFAULT_ZOOM,
    userLocation: MapCoordinate? = null,
    showRecenterButton: Boolean = true,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val isOnline by remember(context) {
        OsmNetworkMonitor.observeConnectivity(context)
    }.collectAsStateWithLifecycle(initialValue = OsmNetworkMonitor.isOnlineNow(context))

    val tileHealth by MapLibreInitializer.tileHealth.collectAsStateWithLifecycle()

    var sdkInitialized by remember { mutableStateOf(false) }
    var styleLoadErrorMessage by remember { mutableStateOf<String?>(null) }
    var reloadAttempt by remember { mutableIntStateOf(0) }
    var mapLibreMapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var isStyleReady by remember { mutableStateOf(false) }
    var hasRenderedMap by remember { mutableStateOf(false) }
    var hasConfiguredCamera by remember { mutableStateOf(false) }
    var cameraBearingDegrees by remember { mutableDoubleStateOf(0.0) }
    var selectedMarkerId by remember { mutableStateOf<String?>(null) }
    var dismissedPartialErrorKey by remember { mutableStateOf<String?>(null) }

    val latestMarkers by rememberUpdatedState(overlayData.markers)
    val latestOverlayData by rememberUpdatedState(overlayData)
    val latestIsOnline by rememberUpdatedState(isOnline)

    val mapView = remember(context) {
        sdkInitialized = MapLibreInitializer.ensureInitialized(context)
        if (!sdkInitialized) {
            null
        } else {
            runCatching {
                MapView(context).apply {
                    onCreate(Bundle())
                    setOnTouchListener { view, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN,
                            MotionEvent.ACTION_MOVE -> {
                                view.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                            MotionEvent.ACTION_UP,
                            MotionEvent.ACTION_CANCEL -> {
                                view.parent?.requestDisallowInterceptTouchEvent(false)
                            }
                        }
                        false
                    }
                    addOnDidFinishLoadingStyleListener {
                        isStyleReady = true
                        styleLoadErrorMessage = null
                    }
                    addOnDidFinishRenderingMapListener { fully ->
                        if (fully) {
                            hasRenderedMap = true
                            styleLoadErrorMessage = null
                        }
                    }
                    addOnDidFinishLoadingMapListener {
                        hasRenderedMap = true
                        styleLoadErrorMessage = null
                        MapLibreInitializer.markMapLoadSucceeded()
                    }
                    addOnDidFailLoadingMapListener {
                        // 一部タイル取得失敗やオフライン時は地図全体を覆わず、スタイル読込自体が失敗した場合のみ区別する
                        if (latestIsOnline && !isStyleReady) {
                            styleLoadErrorMessage = "地図スタイルを読み込めません"
                        }
                    }
                }
            }.onFailure {
                styleLoadErrorMessage = "地図エンジンの初期化に失敗しました"
            }.getOrNull()
        }
    }

    // ライフサイクル連動と安全な破棄
    DisposableEffect(lifecycleOwner, mapView) {
        if (mapView == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                runCatching {
                    when (event) {
                        Lifecycle.Event.ON_START -> mapView.onStart()
                        Lifecycle.Event.ON_RESUME -> mapView.onResume()
                        Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                        Lifecycle.Event.ON_STOP -> mapView.onStop()
                        else -> Unit
                    }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                runCatching {
                    ConnectivityReceiver.instance(context).setConnected(null)
                    mapView.onPause()
                    mapView.onStop()
                    mapView.onDestroy()
                }
                mapLibreMapRef = null
                isStyleReady = false
                hasRenderedMap = false
                hasConfiguredCamera = false
            }
        }
    }

    // MapLibreMap の初回セットアップ（MapView ごとに 1 回のみリスナー登録・スタイル初期化）
    LaunchedEffect(mapView) {
        val mv = mapView ?: return@LaunchedEffect
        runCatching {
            mv.getMapAsync { map ->
                mapLibreMapRef = map
                configureMapSettings(
                    map = map,
                    initialCenter = initialCenter,
                    initialZoom = initialZoom,
                    alreadyInitialized = hasConfiguredCamera,
                )
                hasConfiguredCamera = true

                map.addOnCameraMoveListener {
                    cameraBearingDegrees = map.cameraPosition.bearing
                }

                map.addOnMapClickListener { latLng ->
                    val markers = latestMarkers
                    if (markers.isEmpty()) {
                        selectedMarkerId = null
                        return@addOnMapClickListener false
                    }
                    val tapPoint = map.projection.toScreenLocation(latLng)
                    val rendered = runCatching {
                        map.queryRenderedFeatures(
                            tapPoint,
                            MARKER_CIRCLE_LAYER_ID,
                            MARKER_HALO_LAYER_ID,
                        )
                    }.getOrDefault(emptyList())
                    val featureMarkerId = rendered.firstOrNull()?.let { feature ->
                        if (feature.hasProperty("markerId")) feature.getStringProperty("markerId")
                        else feature.id()
                    }
                    val matched = if (!featureMarkerId.isNullOrBlank()) {
                        markers.firstOrNull { it.id == featureMarkerId }
                    } else {
                        val hitRadiusPx = with(density) { 28.dp.toPx() }
                        markers
                            .filter { it.position.isValid }
                            .mapNotNull { m ->
                                val screenPos = map.projection.toScreenLocation(
                                    LatLng(m.position.latitude, m.position.longitude)
                                )
                                val dist = hypot(tapPoint.x - screenPos.x, tapPoint.y - screenPos.y)
                                if (dist <= hitRadiusPx) m to dist else null
                            }
                            .minByOrNull { it.second }
                            ?.first
                    }
                    selectedMarkerId = matched?.id
                    matched != null
                }

                loadOsmStyleSafely(
                    map = map,
                    getOverlay = { latestOverlayData },
                    onReady = {
                        isStyleReady = true
                        styleLoadErrorMessage = null
                    },
                    onFailure = {
                        if (OsmNetworkMonitor.isOnlineNow(context)) {
                            styleLoadErrorMessage = "地図スタイルを読み込めません"
                        }
                    },
                )
            }
        }.onFailure {
            styleLoadErrorMessage = "地図の初期化に失敗しました"
        }
    }

    // OS ネットワーク状態の変動を MapLibre へ通知し、回復時はカメラ位置を保ったままタイル取得を再開する
    LaunchedEffect(isOnline, mapLibreMapRef) {
        runCatching {
            ConnectivityReceiver.instance(context).setConnected(isOnline)
        }
        val map = mapLibreMapRef ?: return@LaunchedEffect
        if (isOnline) {
            MapLibreInitializer.resetTileHealth()
            dismissedPartialErrorKey = null
            styleLoadErrorMessage = null
            if (!isStyleReady) {
                loadOsmStyleSafely(
                    map = map,
                    getOverlay = { latestOverlayData },
                    onReady = {
                        isStyleReady = true
                        styleLoadErrorMessage = null
                    },
                    onFailure = {
                        styleLoadErrorMessage = "地図スタイルを読み込めません"
                    },
                )
            } else {
                runCatching { map.triggerRepaint() }
            }
        }
    }

    // ユーザーが明示的に「再読み込み」を押した時のみ手動リカバリを実行（短時間の自動リトライ連打は行わない）
    LaunchedEffect(reloadAttempt) {
        if (reloadAttempt <= 0) return@LaunchedEffect
        val map = mapLibreMapRef ?: return@LaunchedEffect
        dismissedPartialErrorKey = null
        if (!isStyleReady) {
            loadOsmStyleSafely(
                map = map,
                getOverlay = { latestOverlayData },
                onReady = {
                    isStyleReady = true
                    styleLoadErrorMessage = null
                },
                onFailure = {
                    styleLoadErrorMessage = "地図スタイルを読み込めません"
                },
            )
        } else {
            runCatching { map.triggerRepaint() }
        }
    }

    // オンライン復帰やタイル成功時に警告の閉じた状態をリセット
    LaunchedEffect(tileHealth.hasTileLoadError) {
        if (!tileHealth.hasTileLoadError) {
            dismissedPartialErrorKey = null
        }
    }

    // マーカー・ポリラインのリアルタイム更新（チーム色・経路再生・ミッション等）
    LaunchedEffect(overlayData, isStyleReady, mapLibreMapRef) {
        val map = mapLibreMapRef ?: return@LaunchedEffect
        if (!isStyleReady) return@LaunchedEffect
        runCatching {
            map.getStyle { style ->
                ensureOverlayLayers(style)
                updateOverlaySources(style, overlayData)
            }
        }
    }

    val partialErrorMessage = tileHealth.lastErrorMessage
    val connectionState: MapConnectionState = when {
        !sdkInitialized || mapView == null -> MapConnectionState.STYLE_ERROR
        !isOnline && !hasRenderedMap -> MapConnectionState.OFFLINE_NO_MAP
        !isOnline && hasRenderedMap -> MapConnectionState.OFFLINE_KEEP_MAP
        styleLoadErrorMessage != null && !isStyleReady -> MapConnectionState.STYLE_ERROR
        tileHealth.hasTileLoadError && partialErrorMessage != null &&
            dismissedPartialErrorKey != "${tileHealth.lastErrorCode}:$partialErrorMessage" ->
            MapConnectionState.PARTIAL_TILE_DEGRADED
        else -> MapConnectionState.NORMAL
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag("tokyo_tactical_map"),
    ) {
        if (mapView != null) {
            AndroidView(
                factory = { mapView },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 右上：現在地（または初期視点）移動ボタン・ズーム +/- ボタン（最小 48dp タッチ領域）
        if (showRecenterButton && mapLibreMapRef != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xCC0B162C),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                ) {
                    val targetCoord = if (userLocation != null && userLocation.isValid) userLocation else initialCenter
                    val buttonLabel = if (userLocation != null && userLocation.isValid) "現在地へ移動" else "東京駅付近へ戻る"
                    IconButton(
                        onClick = {
                            runCatching {
                                val currentZoom = mapLibreMapRef?.cameraPosition?.zoom ?: initialZoom
                                val camera = CameraPosition.Builder()
                                    .target(LatLng(targetCoord.latitude, targetCoord.longitude))
                                    .zoom(maxOf(currentZoom, initialZoom))
                                    .build()
                                mapLibreMapRef?.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 500)
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_recenter_tokyo_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MyLocation,
                            contentDescription = buttonLabel,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xCC0B162C),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                ) {
                    Column {
                        IconButton(
                            onClick = {
                                runCatching {
                                    mapLibreMapRef?.animateCamera(CameraUpdateFactory.zoomIn(), 250)
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("map_zoom_in_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "地図を拡大",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.width(48.dp),
                            color = Color.White.copy(alpha = 0.16f),
                        )
                        IconButton(
                            onClick = {
                                runCatching {
                                    mapLibreMapRef?.animateCamera(CameraUpdateFactory.zoomOut(), 250)
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("map_zoom_out_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Remove,
                                contentDescription = "地図を縮小",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }

        // 右下：標準コンパスと重複しない統一デザインの独自コンパスボタン（北向きリセット）
        if (mapLibreMapRef != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = 10.dp),
                shape = RoundedCornerShape(12.dp),
                color = Color(0xCC0B162C),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
            ) {
                IconButton(
                    onClick = {
                        runCatching {
                            val current = mapLibreMapRef?.cameraPosition
                            if (current != null) {
                                val northCamera = CameraPosition.Builder(current)
                                    .bearing(0.0)
                                    .tilt(0.0)
                                    .build()
                                mapLibreMapRef?.animateCamera(
                                    CameraUpdateFactory.newCameraPosition(northCamera),
                                    350,
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = "コンパス：北向きに戻す" }
                        .testTag("map_compass_reset_button"),
                ) {
                    CompassNeedleIcon(
                        bearingDegrees = cameraBearingDegrees,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        // 左上：非ブロッキングの警告バナー＆タップしたマーカー詳細カード（右端の操作ボタン群と重ならないよう end = 68.dp を確保）
        val selectedMarker = selectedMarkerId?.let { id -> overlayData.markers.firstOrNull { it.id == id } }
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 10.dp, top = 10.dp, end = 68.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (connectionState == MapConnectionState.OFFLINE_KEEP_MAP) {
                Surface(
                    modifier = Modifier.testTag("osm_map_offline_banner"),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    tonalElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "オフライン（表示中の地図を保持）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else if (connectionState == MapConnectionState.PARTIAL_TILE_DEGRADED && partialErrorMessage != null) {
                Surface(
                    modifier = Modifier.testTag("osm_map_tile_warning_banner"),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, top = 2.dp, bottom = 2.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = partialErrorMessage,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        IconButton(
                            onClick = {
                                dismissedPartialErrorKey = "${tileHealth.lastErrorCode}:$partialErrorMessage"
                            },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "地図データ警告を閉じる",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            if (selectedMarker != null) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 260.dp)
                        .testTag("map_marker_detail_card"),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, Color(selectedMarker.colorHex).copy(alpha = 0.7f)),
                    tonalElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 10.dp, end = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(Color(selectedMarker.colorHex)),
                                )
                                Text(
                                    text = selectedMarker.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            selectedMarker.roleLabel?.let { role ->
                                val teamPart = selectedMarker.teamName?.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""
                                Text(
                                    text = "$role$teamPart",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                            selectedMarker.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val timeLine = buildList {
                                selectedMarker.recordedAtMillis?.takeIf { it > 0L }?.let {
                                    add("取得時刻 ${formatMapTime(it)}")
                                }
                                selectedMarker.publishedAtMillis?.takeIf { it > 0L }?.let {
                                    add("公開 ${formatMapTime(it)}")
                                }
                                selectedMarker.accuracyMeters?.let {
                                    add("精度 ±${it.toInt()}m")
                                }
                            }.joinToString(" • ")
                            if (timeLine.isNotBlank()) {
                                Text(
                                    text = timeLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (selectedMarker.isStale || selectedMarker.isDelayedFallback) {
                                val recordedText = selectedMarker.recordedAtMillis?.takeIf { it > 0L }?.let(::formatMapTime)
                                Text(
                                    text = if (recordedText != null) {
                                        "⚠ 古い位置情報（取得時刻 $recordedText の情報です。最新位置ではありません）"
                                    } else {
                                        "⚠ 古い位置情報（最新位置ではありません）"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        IconButton(
                            onClick = { selectedMarkerId = null },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "マーカー詳細を閉じる",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        // 中央エラーカード：本当に未表示かつ通信断・スタイル読込不可のときだけ表示
        if (connectionState == MapConnectionState.OFFLINE_NO_MAP ||
            connectionState == MapConnectionState.STYLE_ERROR
        ) {
            val titleText = if (connectionState == MapConnectionState.OFFLINE_NO_MAP) {
                "通信できないため地図を読み込めません"
            } else {
                styleLoadErrorMessage ?: "地図スタイルを読み込めません"
            }
            val descText = if (connectionState == MapConnectionState.OFFLINE_NO_MAP) {
                "通信環境が回復すると OpenStreetMap の地図タイルを自動で読み込みます。"
            } else {
                "地図スタイルの初期化または読み込みに失敗しました。再試行してください。"
            }
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .testTag("osm_map_offline_banner"),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                tonalElevation = 4.dp,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = descText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        onClick = {
                            MapLibreInitializer.resetTileHealth()
                            styleLoadErrorMessage = null
                            reloadAttempt += 1
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("osm_map_retry_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("再読み込み")
                    }
                }
            }
        }

        // OpenStreetMap 著作権表示（右下コンパスと重ならないよう end = 68.dp の余白を確保して常時表示）
        Surface(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 68.dp)
                .testTag("osm_attribution_label"),
            shape = RoundedCornerShape(8.dp),
            color = Color(0xD9FFFFFF),
            border = BorderStroke(1.dp, Color(0x33000000)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = OsmTileConfig.ATTRIBUTION_TEXT,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF1E293B),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CompassNeedleIcon(
    bearingDegrees: Double,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val radius = size.minDimension / 2f
        val cx = size.width / 2f
        val cy = size.height / 2f

        drawCircle(
            color = Color.White.copy(alpha = 0.28f),
            radius = radius - 1.dp.toPx(),
            style = Stroke(width = 1.4.dp.toPx()),
        )

        rotate(degrees = (-bearingDegrees).toFloat()) {
            val northPath = Path().apply {
                moveTo(cx, cy - radius * 0.78f)
                lineTo(cx + radius * 0.28f, cy)
                lineTo(cx - radius * 0.28f, cy)
                close()
            }
            drawPath(northPath, color = Color(0xFFFF5252))

            val southPath = Path().apply {
                moveTo(cx, cy + radius * 0.78f)
                lineTo(cx + radius * 0.28f, cy)
                lineTo(cx - radius * 0.28f, cy)
                close()
            }
            drawPath(southPath, color = Color.White.copy(alpha = 0.9f))

            drawCircle(
                color = Color(0xFF0B162C),
                radius = radius * 0.14f,
            )
        }
    }
}

private fun loadOsmStyleSafely(
    map: MapLibreMap,
    getOverlay: () -> TacticalMapOverlayData,
    onReady: () -> Unit,
    onFailure: () -> Unit,
) {
    runCatching {
        map.setStyle(Style.Builder().fromUri(OsmTileConfig.STYLE_ASSET_URI)) { style ->
            ensureOverlayLayers(style)
            updateOverlaySources(style, getOverlay())
            onReady()
        }
    }.onFailure {
        onFailure()
    }
}

private fun configureMapSettings(
    map: MapLibreMap,
    initialCenter: MapCoordinate,
    initialZoom: Double,
    alreadyInitialized: Boolean,
) {
    if (!alreadyInitialized) {
        map.cameraPosition = CameraPosition.Builder()
            .target(LatLng(initialCenter.latitude, initialCenter.longitude))
            .zoom(initialZoom)
            .build()
    }
    map.setMinZoomPreference(OsmTileConfig.MIN_ZOOM)
    map.setMaxZoomPreference(OsmTileConfig.MAX_ZOOM)
    // OpenStreetMap タイル利用規約に基づき大量先読みを無効化し、標準タイルキャッシュは有効化する
    map.setPrefetchesTiles(false)
    map.setTileCacheEnabled(true)
    map.uiSettings.apply {
        isZoomGesturesEnabled = true
        isScrollGesturesEnabled = true
        isDoubleTapGesturesEnabled = true
        isQuickZoomGesturesEnabled = true
        isRotateGesturesEnabled = true
        isTiltGesturesEnabled = false
        // 自前の Compose 版著作権バッジ・独自コンパスボタンと二重表示／重複配置にならないよう標準UIは無効化
        isAttributionEnabled = false
        isLogoEnabled = false
        isCompassEnabled = false
    }
}

private fun ensureOverlayLayers(style: Style) {
    if (style.getSource(POLYLINE_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(POLYLINE_SOURCE_ID))
    }
    if (style.getLayer(POLYLINE_LAYER_ID) == null) {
        val lineLayer = LineLayer(POLYLINE_LAYER_ID, POLYLINE_SOURCE_ID).withProperties(
            PropertyFactory.lineColor(Expression.get("color")),
            PropertyFactory.lineWidth(Expression.get("width")),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineOpacity(0.9f),
        )
        style.addLayer(lineLayer)
    }

    if (style.getSource(MARKER_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(MARKER_SOURCE_ID))
    }
    if (style.getLayer(MARKER_HALO_LAYER_ID) == null) {
        val haloLayer = CircleLayer(MARKER_HALO_LAYER_ID, MARKER_SOURCE_ID).withProperties(
            PropertyFactory.circleColor(Expression.get("color")),
            PropertyFactory.circleRadius(Expression.get("haloRadius")),
            PropertyFactory.circleOpacity(0.24f),
        )
        style.addLayer(haloLayer)
    }
    if (style.getLayer(MARKER_CIRCLE_LAYER_ID) == null) {
        val markerLayer = CircleLayer(MARKER_CIRCLE_LAYER_ID, MARKER_SOURCE_ID).withProperties(
            PropertyFactory.circleColor(Expression.get("color")),
            PropertyFactory.circleRadius(Expression.get("radius")),
            PropertyFactory.circleStrokeColor(Expression.get("strokeColor")),
            PropertyFactory.circleStrokeWidth(2.2f),
        )
        style.addLayer(markerLayer)
    }
}

private fun formatMapTime(millis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.JAPAN).format(Date(millis))

private fun updateOverlaySources(style: Style, overlayData: TacticalMapOverlayData) {
    style.getSourceAs<GeoJsonSource>(POLYLINE_SOURCE_ID)?.setGeoJson(
        buildPolylineFeatureCollection(overlayData.polylines)
    )
    style.getSourceAs<GeoJsonSource>(MARKER_SOURCE_ID)?.setGeoJson(
        buildMarkerFeatureCollection(overlayData.markers)
    )
}
