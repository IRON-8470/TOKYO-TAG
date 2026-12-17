package com.example.domain.model

const val MAX_PUBLISHABLE_FIX_AGE_MS = 120_000L
const val STALE_SNAPSHOT_GRACE_MINUTES = 3L

data class PublishEligibilityResult(
    val shouldPublish: Boolean,
    val isDelayedFallback: Boolean = false,
    val isEarlyFreshRefresh: Boolean = false,
    val reason: String? = null,
    val nextEligibleAtMillis: Long = 0L,
)

fun computeNextPublishAtMillis(
    session: GameSession,
    uid: String,
): Long {
    val intervalMs = session.rules.locationRule.publishIntervalMinutes.coerceAtLeast(1) * 60_000L
    val snapshotPublishedAt = session.publishedSnapshots
        .filter { it.targetPlayerId == uid && it.publishedAtMillis > 0L }
        .maxOfOrNull { it.publishedAtMillis }
    val memberPublishedAt = session.participants
        .firstOrNull { it.id == uid }
        ?.lastLocationPublishedAtMillis
        ?.takeIf { it > 0L }
    val ownLastPublishedAt = listOfNotNull(snapshotPublishedAt, memberPublishedAt).maxOrNull()
    val anchor = ownLastPublishedAt
        ?: session.actualStartTimeMillis
        ?: session.startTimeMillis
    val normalNext = anchor + intervalMs
    val teamId = session.participants.firstOrNull { it.id == uid }?.teamId
    val rewardNext = if (teamId != null) {
        session.rewardsForTeam(teamId)
            .filter {
                (it.type == RewardType.SKIP_NEXT_LOCATION_PUBLISH ||
                    it.type == RewardType.DELAY_NEXT_PUBLISH_10M) &&
                    !it.effectConsumed &&
                    it.effectUntilMillis != null
            }
            .maxOfOrNull { it.effectUntilMillis ?: 0L }
            ?: 0L
    } else {
        0L
    }
    return maxOf(normalNext, rewardNext)
}

fun filterVisiblePublishedSnapshotsForOni(session: GameSession): List<PublishedLocationSnapshot> {
    if (session.status != GameStatus.ACTIVE) return emptyList()
    val participantsById = session.participants.associateBy { it.id }
    val capturedTeamIds = session.teams.filter { it.isCaptured }.map { it.teamId }.toSet()
    return session.publishedSnapshots
        .filter { snap ->
            val runner = participantsById[snap.targetPlayerId]
            val teamActive = snap.teamId == null || snap.teamId !in capturedTeamIds
            val runnerActive = runner == null ||
                (runner.role == PlayerRole.RUNNER && !runner.isCaptured && runner.gpsConsentGranted)
            val consentTimestampOk = runner?.gpsConsentUpdatedAtMillis == null ||
                snap.publishedAtMillis >= runner.gpsConsentUpdatedAtMillis
            teamActive && runnerActive && consentTimestampOk
        }
        .sortedWith(
            compareByDescending<PublishedLocationSnapshot> { it.publishedAtMillis }
                .thenByDescending { it.capturedAtMillis }
        )
        .distinctBy { it.targetPlayerId }
}

fun isPublishedSnapshotStale(
    publishedAtMillis: Long,
    capturedAtMillis: Long = publishedAtMillis,
    isDelayedFallback: Boolean,
    publishIntervalMinutes: Int,
    nowMillis: Long,
): Boolean {
    if (isDelayedFallback) return true
    val referenceAt = if (capturedAtMillis > 0L) capturedAtMillis else publishedAtMillis
    if (referenceAt <= 0L) return false
    val thresholdMs = (publishIntervalMinutes.coerceAtLeast(1) + STALE_SNAPSHOT_GRACE_MINUTES) * 60_000L
    return (nowMillis - referenceAt) > thresholdMs
}

fun isPublishedSnapshotStale(
    publishedAtMillis: Long,
    isDelayedFallback: Boolean,
    publishIntervalMinutes: Int,
    nowMillis: Long,
): Boolean = isPublishedSnapshotStale(
    publishedAtMillis = publishedAtMillis,
    capturedAtMillis = publishedAtMillis,
    isDelayedFallback = isDelayedFallback,
    publishIntervalMinutes = publishIntervalMinutes,
    nowMillis = nowMillis,
)

fun evaluatePublishEligibility(
    session: GameSession,
    uid: String,
    latestPoint: GpsLogPoint?,
    isOnline: Boolean,
    simulatedOffline: Boolean,
    nowMillis: Long,
    lastOnlineRecoveredAtMillis: Long = 0L,
): PublishEligibilityResult {
    if (session.status != GameStatus.ACTIVE) {
        return PublishEligibilityResult(
            shouldPublish = false,
            reason = "進行中のゲームのみ位置情報を公開できます。",
        )
    }

    val me = session.participants.firstOrNull { it.id == uid }
        ?: return PublishEligibilityResult(
            shouldPublish = false,
            reason = "ゲームの参加者情報が見つかりません。",
        )

    if (me.role != PlayerRole.RUNNER) {
        return PublishEligibilityResult(
            shouldPublish = false,
            reason = "位置情報の定期公開は逃走者のみ対象です。",
        )
    }

    if (me.isCaptured) {
        return PublishEligibilityResult(
            shouldPublish = false,
            reason = "捕獲済みの逃走者は位置公開を停止しています。",
        )
    }

    val myTeam = me.teamId?.let { tid -> session.teams.firstOrNull { it.teamId == tid } }
    if (myTeam == null || myTeam.role != PlayerRole.RUNNER || myTeam.isCaptured) {
        return PublishEligibilityResult(
            shouldPublish = false,
            reason = "捕獲済みまたは無効なチームのため位置公開を停止しています。",
        )
    }

    if (!me.gpsConsentGranted) {
        return PublishEligibilityResult(
            shouldPublish = false,
            reason = "位置スナップショット公開への同意がオフのため、位置公開を停止しています。",
        )
    }

    if (session.skipNextPublishForUser) {
        return PublishEligibilityResult(
            shouldPublish = false,
            reason = "公開スキップ設定が有効です。",
        )
    }

    val nextEligible = computeNextPublishAtMillis(session, uid)

    if (!isOnline || simulatedOffline) {
        return PublishEligibilityResult(
            shouldPublish = false,
            reason = "オフライン状態のため位置情報を公開できません（復帰後に前回取得位置または最新位置で再判定します）。",
            nextEligibleAtMillis = nextEligible,
        )
    }

    val validPoint = latestPoint?.takeIf {
        it.latitude in -85.0..85.0 &&
            it.longitude in -180.0..180.0 &&
            !(it.latitude == 0.0 && it.longitude == 0.0) &&
            it.recordedAtMillis > 0L
    } ?: return PublishEligibilityResult(
        shouldPublish = false,
        reason = "有効なGPS/ネットワーク位置がまだ1回も取得できていないため、位置公開を保留しました。",
        nextEligibleAtMillis = nextEligible,
    )

    val gameStartAnchor = (session.actualStartTimeMillis ?: session.startTimeMillis) - 300_000L
    if (validPoint.recordedAtMillis < gameStartAnchor) {
        return PublishEligibilityResult(
            shouldPublish = false,
            reason = "現在のゲーム中に取得した有効な位置情報がまだありません。",
            nextEligibleAtMillis = nextEligible,
        )
    }

    val isStaleFix = (nowMillis - validPoint.recordedAtMillis) > MAX_PUBLISHABLE_FIX_AGE_MS
    val latestOwnSnap = session.publishedSnapshots
        .filter { it.targetPlayerId == uid }
        .maxByOrNull { it.publishedAtMillis }

    val canRefreshEarlyFromFallback = latestOwnSnap != null &&
        latestOwnSnap.isDelayedFallback &&
        !isStaleFix &&
        validPoint.recordedAtMillis > latestOwnSnap.capturedAtMillis &&
        validPoint.recordedAtMillis > latestOwnSnap.publishedAtMillis

    if (canRefreshEarlyFromFallback) {
        return PublishEligibilityResult(
            shouldPublish = true,
            isDelayedFallback = false,
            isEarlyFreshRefresh = true,
            nextEligibleAtMillis = nextEligible,
        )
    }

    if (nowMillis < nextEligible) {
        val remainMin = ((nextEligible - nowMillis + 59_999L) / 60_000L).coerceAtLeast(1L)
        val reason = when {
            session.isSkipPublishActiveForTeam(myTeam.teamId, nowMillis) ->
                "位置公開スキップ報酬が発動中のため、次回の公開を1回免除しています（再開まで約${remainMin}分）。"
            session.isPublishDelayedForTeam(myTeam.teamId, nowMillis) ->
                "位置公開10分延期報酬が発動中のため、次回公開時刻を延長しています（あと約${remainMin}分）。"
            else ->
                "前回の公開から設定間隔（${session.rules.locationRule.publishIntervalMinutes}分）に達していません（あと約${remainMin}分）。"
        }
        return PublishEligibilityResult(
            shouldPublish = false,
            reason = reason,
            nextEligibleAtMillis = nextEligible,
        )
    }

    return PublishEligibilityResult(
        shouldPublish = true,
        isDelayedFallback = isStaleFix,
        isEarlyFreshRefresh = false,
        nextEligibleAtMillis = nextEligible,
    )
}
