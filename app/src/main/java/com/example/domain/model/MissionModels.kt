package com.example.domain.model

enum class MissionType(val labelJa: String) {
    STATION_ARRIVAL("指定駅到着"),
    FACILITY_NEARBY("指定施設接近"),
    AREA_VISIT("指定エリア到達"),
    CUSTOM_CONDITION("カスタム条件"),
}

enum class MissionStatus(val labelJa: String) {
    ACTIVE("進行中"),
    COMPLETED("達成済み"),
    EXPIRED("期限切れ"),
}

enum class RewardType(
    val titleJa: String,
    val descriptionJa: String,
    val defaultUses: Int = 1,
) {
    SKIP_NEXT_LOCATION_PUBLISH(
        titleJa = "位置公開スキップ",
        descriptionJa = "次回の逃走者位置情報公開を1回だけスキップします",
    ),
    LIFT_TRANSIT_LIMIT_ONCE(
        titleJa = "連続乗車制限解除",
        descriptionJa = "連続乗車駅数の上限を1回だけ解除して長距離移動できます",
    ),
    REVEAL_ONI_LOCATION_ONCE(
        titleJa = "鬼レーダー探知",
        descriptionJa = "鬼の現在位置スナップショットを1回だけ（3分間）確認できます",
    ),
    DELAY_NEXT_PUBLISH_10M(
        titleJa = "位置公開10分延期",
        descriptionJa = "次の位置情報公開タイミングを10分間遅らせます",
    ),
    GRACE_PERIOD_15M(
        titleJa = "一時ステルス猶予",
        descriptionJa = "15分間、位置公開時の駅名詳細をエリア表示のみに緩和します",
    ),
}

enum class RewardStatus(val labelJa: String) {
    AVAILABLE("使用可能"),
    ACTIVE_EFFECT("効果発動中"),
    EXHAUSTED("使用済み");

    companion object {
        fun fromRaw(raw: String?): RewardStatus =
            entries.firstOrNull { it.name == raw } ?: AVAILABLE
    }
}

data class MissionItem(
    val id: String,
    val title: String,
    val description: String,
    val type: MissionType,
    val targetStationName: String,
    val targetMapX: Float = 0.5f,
    val targetMapY: Float = 0.5f,
    val issuedAtMillis: Long = 0L,
    val deadlineMillis: Long = 0L,
    val status: MissionStatus = MissionStatus.ACTIVE,
    val rewardType: RewardType = RewardType.SKIP_NEXT_LOCATION_PUBLISH,
    val customRewardLabel: String? = null,
    val isCustom: Boolean = false,
    val completedByPlayerId: String? = null,
    val completedByPlayerName: String? = null,
    val completedAtMillis: Long? = null,
    val proofPhotoUri: String? = null,
    val templateId: String = id,
    val teamId: String? = null,
    val teamName: String? = null,
    val rewardId: String? = null,
) {
    val isCompleted: Boolean
        get() = status == MissionStatus.COMPLETED
}

data class RewardItem(
    val id: String,
    val type: RewardType,
    val title: String = type.titleJa,
    val description: String = type.descriptionJa,
    val remainingUses: Int = type.defaultUses,
    val maxUses: Int = type.defaultUses,
    val grantedAtMillis: Long,
    val sourceMissionTitle: String,
    val teamId: String? = null,
    val teamName: String? = null,
    val sourceMissionDocId: String? = null,
    val status: RewardStatus = if (remainingUses > 0) RewardStatus.AVAILABLE else RewardStatus.EXHAUSTED,
    val effectUntilMillis: Long? = null,
    val effectConsumed: Boolean = false,
    val lastUsedByPlayerId: String? = null,
    val lastUsedByPlayerName: String? = null,
    val lastUsedAtMillis: Long? = null,
) {
    fun isEffectCurrentlyActive(nowMillis: Long): Boolean =
        effectUntilMillis != null && effectUntilMillis > nowMillis && !effectConsumed

    fun effectiveStatus(nowMillis: Long): RewardStatus = when {
        remainingUses > 0 -> RewardStatus.AVAILABLE
        isEffectCurrentlyActive(nowMillis) -> RewardStatus.ACTIVE_EFFECT
        else -> RewardStatus.EXHAUSTED
    }
}

enum class GameEventType(val labelJa: String) {
    GAME_STARTED("ゲーム開始"),
    GAME_ENDED("ゲーム終了"),
    GAME_ABORTED("ゲーム中止"),
    CAPTURE_REQUESTED("確保確認依頼"),
    CAPTURE_REJECTED("確保依頼拒否"),
    PLAYER_CAPTURED("逃走者チーム捕獲"),
    LOCATION_PUBLISHED("位置情報公開"),
    MISSION_ISSUED("ミッション発行"),
    MISSION_COMPLETED("ミッション達成"),
    REWARD_GRANTED("報酬付与"),
    REWARD_USED("報酬使用"),
}

data class GameEvent(
    val id: String,
    val gameId: String,
    val type: GameEventType,
    val title: String,
    val description: String,
    val timestampMillis: Long,
    val actorPlayerId: String? = null,
    val targetPlayerId: String? = null,
    val targetTeamId: String? = null,
    val capturedMemberIds: List<String> = emptyList(),
    val mapX: Float? = null,
    val mapY: Float? = null,
)
