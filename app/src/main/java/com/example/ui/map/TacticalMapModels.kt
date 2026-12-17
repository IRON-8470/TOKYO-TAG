package com.example.ui.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.data.local.TokyoTransitCatalog
import com.example.domain.model.GameEvent
import com.example.domain.model.GameEventType
import com.example.domain.model.GameTeam
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.MissionItem
import com.example.domain.model.PlayerParticipant
import com.example.domain.model.PlayerRole
import com.example.domain.model.PublishedLocationSnapshot
import com.example.domain.model.isPublishedSnapshotStale
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class MapCoordinate(
    val latitude: Double,
    val longitude: Double,
) {
    val isValid: Boolean
        get() = latitude in -85.0..85.0 &&
            longitude in -180.0..180.0 &&
            !(latitude == 0.0 && longitude == 0.0)
}

object OsmTileConfig {
    const val STYLE_ASSET_URI = "asset://osm_raster_style.json"
    const val TILE_URL_TEMPLATE = "https://tile.openstreetmap.org/{z}/{x}/{y}.png"
    const val ATTRIBUTION_TEXT = "© OpenStreetMap contributors"
    val TOKYO_STATION_COORDINATE = MapCoordinate(latitude = 35.6812, longitude = 139.7671)
    const val DEFAULT_ZOOM = 13.0
    const val MIN_ZOOM = 5.0
    const val MAX_ZOOM = 19.0
}

enum class MapMarkerCategory {
    SELF,
    TEAM_MEMBER,
    ONI,
    RUNNER_SNAPSHOT,
    MISSION,
    EVENT_CAPTURE,
    EVENT_MISSION,
    CUSTOM,
}

/**
 * 将来的なマーカー追加・チーム色分けにそのまま対応できる拡張可能なマーカー仕様。
 */
data class MapMarkerSpec(
    val id: String,
    val position: MapCoordinate,
    val title: String,
    val category: MapMarkerCategory,
    val colorHex: Long,
    val teamId: String? = null,
    val subtitle: String? = null,
    val roleLabel: String? = null,
    val teamName: String? = null,
    val recordedAtMillis: Long? = null,
    val publishedAtMillis: Long? = null,
    val accuracyMeters: Float? = null,
    val isWeakSignal: Boolean = false,
    val isDelayedFallback: Boolean = false,
    val isStale: Boolean = false,
    val radiusDp: Float = 8f,
    val haloRadiusDp: Float = 15f,
    val strokeColorHex: Long = 0xFFFFFFFFL,
)

/**
 * 将来的なポリライン追加・チーム色分けにそのまま対応できる拡張可能なポリライン仕様。
 */
data class MapPolylineSpec(
    val id: String,
    val points: List<MapCoordinate>,
    val colorHex: Long,
    val widthDp: Float = 4f,
    val teamId: String? = null,
    val label: String? = null,
)

data class TacticalMapOverlayData(
    val markers: List<MapMarkerSpec> = emptyList(),
    val polylines: List<MapPolylineSpec> = emptyList(),
)

/**
 * 将来のチーム別色分け表示に利用するカラーパレット解決ヘルパー。
 */
object TeamMapColorPalette {
    private val teamSwatches = listOf(
        0xFF00BFA5L, // Teal
        0xFF29B6F6L, // Sky Blue
        0xFFAB47BCL, // Purple
        0xFFFF7043L, // Deep Orange
        0xFF66BB6AL, // Green
        0xFFFFCA28L, // Amber
        0xFFEC407AL, // Pink
        0xFF5C6BC0L, // Indigo
    )

    fun colorHexForTeam(
        teamId: String?,
        role: PlayerRole? = null,
        explicitTeamColors: Map<String, Long> = emptyMap(),
    ): Long {
        if (!teamId.isNullOrBlank()) {
            explicitTeamColors[teamId]?.let { return it }
            val idx = (teamId.hashCode() and Int.MAX_VALUE) % teamSwatches.size
            return teamSwatches[idx]
        }
        return when (role) {
            PlayerRole.ONI -> 0xFFE53935L
            PlayerRole.RUNNER -> 0xFF00BFA5L
            null -> 0xFF29B6F6L
        }
    }
}

/**
 * 既存のゲーム状態（プレイヤー・スナップショット・ミッション・再生ログ）および
 * 将来のカスタムマーカー/ポリライン/チーム色マップを MapLibre 用オーバーレイへ統合変換する。
 */
fun buildTacticalMapOverlay(
    viewerRole: PlayerRole? = null,
    selfPlayer: PlayerParticipant? = null,
    teamMates: List<PlayerParticipant> = emptyList(),
    oniPlayers: List<PlayerParticipant> = emptyList(),
    showOniLocations: Boolean = false,
    publishedSnapshots: List<PublishedLocationSnapshot> = emptyList(),
    capturedTeamIds: Set<String> = emptySet(),
    capturedPlayerIds: Set<String> = emptySet(),
    teams: List<GameTeam> = emptyList(),
    activeMissions: List<MissionItem> = emptyList(),
    playbackLogsByPlayer: Map<String, List<GpsLogPoint>> = emptyMap(),
    playbackProgress: Float = 1f,
    playbackEvents: List<GameEvent> = emptyList(),
    playerColors: Map<String, Color> = emptyMap(),
    teamColors: Map<String, Long> = emptyMap(),
    extraMarkers: List<MapMarkerSpec> = emptyList(),
    extraPolylines: List<MapPolylineSpec> = emptyList(),
    nowMillis: Long = System.currentTimeMillis(),
    publishIntervalMinutes: Int = 15,
): TacticalMapOverlayData {
    val markers = mutableListOf<MapMarkerSpec>()
    val polylines = mutableListOf<MapPolylineSpec>()
    val teamNameById = teams.associate { it.teamId to it.teamName }

    if (viewerRole != PlayerRole.ONI) {
        activeMissions.forEach { mission ->
            val coord = resolveMissionCoordinate(mission)
            markers += MapMarkerSpec(
                id = "mission_${mission.id}",
                position = coord,
                title = "★ ${mission.title}",
                subtitle = "${mission.targetStationName} • 報酬: ${mission.rewardType.titleJa}",
                roleLabel = "ミッション目標",
                category = MapMarkerCategory.MISSION,
                colorHex = 0xFFFFB300L,
                radiusDp = 7.5f,
                haloRadiusDp = 16f,
            )
        }
    }

    if (viewerRole == PlayerRole.ONI) {
        // 鬼は未捕獲・同意済みの逃走者の最新公開スナップショットを閲覧（再同意前の過去位置は除外）
        val participantsById = teamMates.associateBy { it.id }
        val latestActiveSnapshots = publishedSnapshots
            .filter { snap ->
                val runner = participantsById[snap.targetPlayerId]
                val teamActive = snap.teamId == null || snap.teamId !in capturedTeamIds
                val notCaptured = snap.targetPlayerId !in capturedPlayerIds && (runner == null || !runner.isCaptured)
                val consentOk = runner == null || (
                    runner.role == PlayerRole.RUNNER &&
                        runner.gpsConsentGranted &&
                        (runner.gpsConsentUpdatedAtMillis == null ||
                            snap.publishedAtMillis >= runner.gpsConsentUpdatedAtMillis)
                    )
                teamActive && notCaptured && consentOk
            }
            .sortedWith(
                compareByDescending<PublishedLocationSnapshot> { it.publishedAtMillis }
                    .thenByDescending { it.capturedAtMillis }
            )
            .distinctBy { it.targetPlayerId }

        latestActiveSnapshots.forEach { snap ->
            val coord = resolveCoordinate(snap.latitude, snap.longitude, snap.mapX, snap.mapY)
            val baseTeamName = snap.teamName ?: snap.teamId?.let { teamNameById[it] } ?: "逃走者チーム"
            val titleText = if (snap.targetPlayerName.isNotBlank() && snap.targetPlayerName != baseTeamName) {
                "$baseTeamName (${snap.targetPlayerName})"
            } else {
                baseTeamName
            }
            val snapColor = TeamMapColorPalette.colorHexForTeam(
                teamId = snap.teamId,
                role = PlayerRole.RUNNER,
                explicitTeamColors = teamColors,
            )
            val stale = isPublishedSnapshotStale(
                publishedAtMillis = snap.publishedAtMillis,
                capturedAtMillis = snap.capturedAtMillis,
                isDelayedFallback = snap.isDelayedFallback,
                publishIntervalMinutes = publishIntervalMinutes,
                nowMillis = nowMillis,
            )
            val acquiredAtLabel = formatMarkerClockJst(snap.capturedAtMillis)
            markers += MapMarkerSpec(
                id = "snap_${snap.id}",
                position = coord,
                title = titleText,
                subtitle = snap.nearStationName,
                roleLabel = if (stale) {
                    "⚠ 古い位置情報 (取得 $acquiredAtLabel)"
                } else {
                    "公開位置スナップショット (取得 $acquiredAtLabel)"
                },
                teamName = baseTeamName,
                recordedAtMillis = snap.capturedAtMillis,
                publishedAtMillis = snap.publishedAtMillis,
                accuracyMeters = snap.accuracyMeters,
                isDelayedFallback = snap.isDelayedFallback,
                isStale = stale,
                category = MapMarkerCategory.RUNNER_SNAPSHOT,
                teamId = snap.teamId,
                colorHex = snapColor,
                radiusDp = 8f,
                haloRadiusDp = 17f,
                strokeColorHex = if (stale) 0xFFFFB300L else 0xFFFFFFFFL,
            )
        }
    } else if (viewerRole == PlayerRole.RUNNER) {
        // 逃走者は同じチームの仲間位置のみ表示（他チームや鬼は条件外で表示しない）
        val myTeamId = selfPlayer?.teamId
        if (!myTeamId.isNullOrBlank()) {
            val teammateColor = TeamMapColorPalette.colorHexForTeam(myTeamId, PlayerRole.RUNNER, teamColors)
            teamMates
                .filter { it.id != selfPlayer?.id && it.teamId == myTeamId && !it.isCaptured }
                .forEach { mate ->
                    val coord = resolveCoordinate(mate.latitude, mate.longitude, mate.mapX, mate.mapY)
                    markers += MapMarkerSpec(
                        id = "mate_${mate.id}",
                        position = coord,
                        title = mate.name,
                        subtitle = mate.currentStationName,
                        roleLabel = "同チーム逃走者",
                        teamName = teamNameById[myTeamId],
                        category = MapMarkerCategory.TEAM_MEMBER,
                        teamId = myTeamId,
                        colorHex = teammateColor,
                        radiusDp = 7.5f,
                        haloRadiusDp = 15f,
                    )
                }
        }
    }

    if (showOniLocations) {
        oniPlayers
            .filter { it.id != selfPlayer?.id }
            .forEach { oni ->
                val coord = resolveCoordinate(oni.latitude, oni.longitude, oni.mapX, oni.mapY)
                val color = TeamMapColorPalette.colorHexForTeam(oni.teamId, PlayerRole.ONI, teamColors)
                    .takeIf { !oni.teamId.isNullOrBlank() && teamColors.containsKey(oni.teamId) }
                    ?: 0xFFE53935L
                markers += MapMarkerSpec(
                    id = "oni_${oni.id}",
                    position = coord,
                    title = "鬼:${oni.name}",
                    subtitle = oni.currentStationName,
                    roleLabel = "鬼",
                    teamName = oni.teamId?.let { teamNameById[it] },
                    category = MapMarkerCategory.ONI,
                    teamId = oni.teamId,
                    colorHex = color,
                    radiusDp = 8f,
                    haloRadiusDp = 17f,
                )
            }
    }

    selfPlayer?.let { me ->
        val coord = resolveCoordinate(me.latitude, me.longitude, me.mapX, me.mapY)
        val selfColor = when {
            !me.teamId.isNullOrBlank() && teamColors.containsKey(me.teamId) -> teamColors.getValue(me.teamId)
            me.role == PlayerRole.ONI -> 0xFFE53935L
            else -> 0xFF00BFA5L
        }
        markers += MapMarkerSpec(
            id = "self_${me.id}",
            position = coord,
            title = "あなた（${me.name}）",
            subtitle = me.currentStationName,
            roleLabel = me.role.labelJa,
            teamName = me.teamId?.let { teamNameById[it] },
            category = MapMarkerCategory.SELF,
            teamId = me.teamId,
            colorHex = selfColor,
            radiusDp = 9.5f,
            haloRadiusDp = 20f,
        )
    }

    if (playbackLogsByPlayer.isNotEmpty()) {
        val allPoints = playbackLogsByPlayer.values.flatten()
        val minTs = allPoints.minOfOrNull { it.recordedAtMillis } ?: 0L
        val maxTs = allPoints.maxOfOrNull { it.recordedAtMillis } ?: 1L
        val cutoffTs = minTs + ((maxTs - minTs) * playbackProgress.coerceIn(0f, 1f)).toLong()

        playbackLogsByPlayer.forEach { (playerId, pts) ->
            val visiblePts = pts.filter { it.recordedAtMillis <= cutoffTs }
            if (visiblePts.isNotEmpty()) {
                val colorHex = playerColors[playerId]?.toArgb()?.toLong()?.and(0xFFFFFFFFL)
                    ?: 0xFF00BFA5L
                val coords = visiblePts.map { resolveCoordinate(it.latitude, it.longitude, it.mapX, it.mapY) }
                val latestPt = visiblePts.last()
                if (coords.size >= 2) {
                    polylines += MapPolylineSpec(
                        id = "route_$playerId",
                        points = coords,
                        colorHex = colorHex,
                        widthDp = 4f,
                        label = latestPt.playerName,
                    )
                }
                markers += MapMarkerSpec(
                    id = "head_$playerId",
                    position = coords.last(),
                    title = latestPt.playerName,
                    subtitle = TokyoTransitCatalog.nearestAreaLabel(latestPt.latitude, latestPt.longitude),
                    roleLabel = latestPt.role?.labelJa ?: "参加者",
                    recordedAtMillis = latestPt.recordedAtMillis,
                    accuracyMeters = latestPt.accuracyMeters,
                    isWeakSignal = latestPt.isWeakSignal,
                    category = MapMarkerCategory.TEAM_MEMBER,
                    colorHex = colorHex,
                    radiusDp = 6.5f,
                    haloRadiusDp = 12f,
                )
            }
        }

        playbackEvents
            .filter { it.timestampMillis <= cutoffTs && it.mapX != null && it.mapY != null }
            .forEach { ev ->
                val coord = normalizedMapToTokyoCoordinate(ev.mapX!!, ev.mapY!!)
                val isCapture = ev.type == GameEventType.PLAYER_CAPTURED
                markers += MapMarkerSpec(
                    id = "ev_${ev.id}",
                    position = coord,
                    title = if (isCapture) "捕獲: ${ev.title}" else "★達成: ${ev.title}",
                    subtitle = ev.description,
                    recordedAtMillis = ev.timestampMillis,
                    category = if (isCapture) MapMarkerCategory.EVENT_CAPTURE else MapMarkerCategory.EVENT_MISSION,
                    colorHex = if (isCapture) 0xFFE53935L else 0xFFFFB300L,
                    radiusDp = 6.5f,
                    haloRadiusDp = 12f,
                )
            }
    }

    markers += extraMarkers
    polylines += extraPolylines
    return TacticalMapOverlayData(markers = markers, polylines = polylines)
}

fun buildMarkerFeatureCollection(markers: List<MapMarkerSpec>): FeatureCollection {
    val features = markers
        .filter { it.position.isValid }
        .map { marker ->
            Feature.fromGeometry(
                Point.fromLngLat(marker.position.longitude, marker.position.latitude),
                null,
                marker.id,
            ).apply {
                addStringProperty("markerId", marker.id)
                addStringProperty("title", marker.title)
                addStringProperty("category", marker.category.name)
                addStringProperty("color", toHexColorString(marker.colorHex))
                addStringProperty("strokeColor", toHexColorString(marker.strokeColorHex))
                addNumberProperty("radius", marker.radiusDp)
                addNumberProperty("haloRadius", marker.haloRadiusDp)
                marker.teamId?.let { addStringProperty("teamId", it) }
            }
        }
    return FeatureCollection.fromFeatures(features)
}

fun buildPolylineFeatureCollection(polylines: List<MapPolylineSpec>): FeatureCollection {
    val features = polylines
        .filter { it.points.size >= 2 }
        .mapNotNull { line ->
            val pts = line.points
                .filter { it.isValid }
                .map { Point.fromLngLat(it.longitude, it.latitude) }
            if (pts.size < 2) return@mapNotNull null
            Feature.fromGeometry(
                LineString.fromLngLats(pts),
                null,
                line.id,
            ).apply {
                addStringProperty("color", toHexColorString(line.colorHex))
                addNumberProperty("width", line.widthDp)
                line.teamId?.let { addStringProperty("teamId", it) }
            }
        }
    return FeatureCollection.fromFeatures(features)
}

fun toHexColorString(argb: Long): String {
    val rgb = (argb and 0xFFFFFFL).toInt()
    return String.format(Locale.US, "#%06X", rgb)
}

fun resolveMissionCoordinate(mission: MissionItem): MapCoordinate {
    val matchedStation = TokyoTransitCatalog.yamanoteAndCoreStations.firstOrNull {
        it.nameJa == mission.targetStationName
    }
    if (matchedStation != null) {
        return MapCoordinate(matchedStation.latitude, matchedStation.longitude)
    }
    return normalizedMapToTokyoCoordinate(mission.targetMapX, mission.targetMapY)
}

fun resolveCoordinate(
    latitude: Double,
    longitude: Double,
    fallbackMapX: Float,
    fallbackMapY: Float,
): MapCoordinate {
    val candidate = MapCoordinate(latitude, longitude)
    return if (candidate.isValid) {
        candidate
    } else {
        normalizedMapToTokyoCoordinate(fallbackMapX, fallbackMapY)
    }
}

/**
 * 従来の正規化座標 (mapX, mapY) しか持たない過去データ向けの東京中心部座標フォールバック。
 */
fun normalizedMapToTokyoCoordinate(mapX: Float, mapY: Float): MapCoordinate {
    val minLon = 139.675
    val maxLon = 139.815
    val maxLat = 35.742
    val minLat = 35.618
    val clampedX = mapX.coerceIn(0f, 1f)
    val clampedY = mapY.coerceIn(0f, 1f)
    return MapCoordinate(
        latitude = maxLat - (maxLat - minLat) * clampedY,
        longitude = minLon + (maxLon - minLon) * clampedX,
    )
}

private fun formatMarkerClockJst(millis: Long): String {
    if (millis <= 0L) return "--:--"
    return SimpleDateFormat("HH:mm", Locale.JAPAN).apply {
        timeZone = TimeZone.getTimeZone("Asia/Tokyo")
    }.format(Date(millis))
}
