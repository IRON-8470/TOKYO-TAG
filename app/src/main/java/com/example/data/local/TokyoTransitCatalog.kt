package com.example.data.local

import com.example.domain.model.MissionItem
import com.example.domain.model.MissionType
import com.example.domain.model.RewardType
import com.example.domain.model.StationNode

object TokyoTransitCatalog {

    val yamanoteAndCoreStations: List<StationNode> = listOf(
        StationNode("tokyo", "東京", "JR山手線・中央線", 0xFF80C342, 35.6812, 139.7671, 0.72f, 0.52f),
        StationNode("kanda", "神田", "JR山手線・銀座線", 0xFF80C342, 35.6918, 139.7709, 0.72f, 0.42f),
        StationNode("akihabara", "秋葉原", "JR山手線・総武線", 0xFF80C342, 35.6984, 139.7731, 0.74f, 0.34f),
        StationNode("ueno", "上野", "JR山手線・銀座線", 0xFF80C342, 35.7141, 139.7774, 0.74f, 0.21f),
        StationNode("ikebukuro", "池袋", "JR山手線・丸ノ内線", 0xFF80C342, 35.7295, 139.7109, 0.34f, 0.16f),
        StationNode("takadanobaba", "高田馬場", "JR山手線・東西線", 0xFF80C342, 35.7123, 139.7038, 0.27f, 0.28f),
        StationNode("shinjuku", "新宿", "JR山手線・中央線", 0xFF80C342, 35.6896, 139.7006, 0.25f, 0.46f),
        StationNode("harajuku", "原宿", "JR山手線", 0xFF80C342, 35.6702, 139.7027, 0.28f, 0.61f),
        StationNode("shibuya", "渋谷", "JR山手線・銀座線", 0xFF80C342, 35.6580, 139.7016, 0.29f, 0.72f),
        StationNode("ebisu", "恵比寿", "JR山手線・日比谷線", 0xFF80C342, 35.6467, 139.7101, 0.36f, 0.81f),
        StationNode("shinagawa", "品川", "JR山手線・京浜東北", 0xFF80C342, 35.6285, 139.7388, 0.59f, 0.87f),
        StationNode("shimbashi", "新橋", "JR山手線・銀座線", 0xFF80C342, 35.6664, 139.7583, 0.69f, 0.66f),
        StationNode("ochanomizu", "御茶ノ水", "JR中央線・丸ノ内線", 0xFFF15A22, 35.6996, 139.7652, 0.64f, 0.37f),
        StationNode("yotsuya", "四ツ谷", "JR中央線・南北線", 0xFFF15A22, 35.6860, 139.7302, 0.43f, 0.47f),
        StationNode("roppongi", "六本木", "日比谷線・大江戸線", 0xFFF39700, 35.6628, 139.7314, 0.46f, 0.68f),
        StationNode("asakusa", "浅草", "東京メトロ銀座線", 0xFFF39700, 35.7118, 139.7983, 0.88f, 0.22f),
        StationNode("ginza", "銀座", "銀座線・丸ノ内線", 0xFFE60012, 35.6712, 139.7650, 0.71f, 0.59f),
    )

    val yamanoteLoopIds: List<String> = listOf(
        "tokyo", "kanda", "akihabara", "ueno", "ikebukuro",
        "takadanobaba", "shinjuku", "harajuku", "shibuya",
        "ebisu", "shinagawa", "shimbashi", "tokyo"
    )

    val chuoLineIds: List<String> = listOf("shinjuku", "yotsuya", "ochanomizu", "kanda", "tokyo")

    val metroCrossIds: List<String> = listOf("shibuya", "roppongi", "ginza", "asakusa")

    fun stationByName(name: String): StationNode {
        return yamanoteAndCoreStations.firstOrNull { it.nameJa == name }
            ?: yamanoteAndCoreStations.first()
    }

    fun nearestAreaLabel(latitude: Double, longitude: Double): String {
        if (latitude == 0.0 && longitude == 0.0) return "東京周辺"
        val closest = yamanoteAndCoreStations.minByOrNull { st ->
            val dLat = st.latitude - latitude
            val dLon = st.longitude - longitude
            dLat * dLat + dLon * dLon
        } ?: return "東京都内"
        val dLat = closest.latitude - latitude
        val dLon = closest.longitude - longitude
        val distSq = dLat * dLat + dLon * dLon
        // ~0.03度（約3km）以内なら駅周辺表記、それ以外は広域表記
        return if (distSq <= 0.0009) "${closest.nameJa}駅周辺" else "計測エリア内"
    }

    fun defaultMissionPool(): List<MissionItem> = listOf(
        MissionItem(
            id = "m_std_akihabara",
            title = "電気街ゲート突破",
            description = "秋葉原駅（電気街口付近）に到着し、ホーム上の安全エリアを確認して達成報告せよ。",
            type = MissionType.STATION_ARRIVAL,
            targetStationName = "秋葉原",
            targetMapX = 0.74f,
            targetMapY = 0.34f,
            rewardType = RewardType.SKIP_NEXT_LOCATION_PUBLISH,
        ),
        MissionItem(
            id = "m_std_roppongi",
            title = "六本木ヒルズ周辺チェック",
            description = "六本木駅周辺の指定施設エリア（徒歩5分圏内）に接近せよ。",
            type = MissionType.FACILITY_NEARBY,
            targetStationName = "六本木",
            targetMapX = 0.46f,
            targetMapY = 0.68f,
            rewardType = RewardType.REVEAL_ONI_LOCATION_ONCE,
        ),
        MissionItem(
            id = "m_std_ueno",
            title = "上野恩賜公園エリア到達",
            description = "上野駅公園口から指定エリアに入り、位置更新を待ってから達成報告せよ。",
            type = MissionType.AREA_VISIT,
            targetStationName = "上野",
            targetMapX = 0.74f,
            targetMapY = 0.21f,
            rewardType = RewardType.LIFT_TRANSIT_LIMIT_ONCE,
        ),
        MissionItem(
            id = "m_std_shinjuku",
            title = "新宿西口ターミナル潜入",
            description = "新宿駅西口ロータリー付近へ到達し、任意で風景写真を添付して報告せよ。",
            type = MissionType.STATION_ARRIVAL,
            targetStationName = "新宿",
            targetMapX = 0.25f,
            targetMapY = 0.46f,
            rewardType = RewardType.DELAY_NEXT_PUBLISH_10M,
        ),
        MissionItem(
            id = "m_std_shinagawa",
            title = "品川コンコース横断",
            description = "品川駅中央改札付近に到達し、JRから別路線へ乗り換えて脱出せよ。",
            type = MissionType.AREA_VISIT,
            targetStationName = "品川",
            targetMapX = 0.59f,
            targetMapY = 0.87f,
            rewardType = RewardType.GRACE_PERIOD_15M,
        ),
    )
}
