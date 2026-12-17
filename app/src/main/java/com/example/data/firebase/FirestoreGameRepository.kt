package com.example.data.firebase

import android.content.Context
import com.example.R
import com.example.data.local.TokyoTransitCatalog
import com.example.data.local.UserPreferencesDataStore
import com.example.data.repository.BackendIntegrationStatus
import com.example.data.repository.CloudFunctionsGameAuthority
import com.example.data.repository.FirebaseAuthGateway
import com.example.data.repository.FirestoreGpsSyncGateway
import com.example.data.repository.GameRepository
import com.example.data.repository.LocationRepository
import com.example.domain.model.CaptureRequestStatus
import com.example.domain.model.CreateGameDraft
import com.example.domain.model.GameEvent
import com.example.domain.model.GameEventType
import com.example.domain.model.GameRuleConfig
import com.example.domain.model.GameSession
import com.example.domain.model.GameStatus
import com.example.domain.model.GameTeam
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.MAX_PLAYERS
import com.example.domain.model.MAX_TEAM_COUNT
import com.example.domain.model.MIN_PLAYERS
import com.example.domain.model.MIN_TEAM_COUNT
import com.example.domain.model.MissionItem
import com.example.domain.model.MissionRuleConfig
import com.example.domain.model.MissionSelectionMethod
import com.example.domain.model.MissionStatus
import com.example.domain.model.NotificationPreferences
import com.example.domain.model.PlayerParticipant
import com.example.domain.model.PlayerRole
import com.example.domain.model.PublishedLocationSnapshot
import com.example.domain.model.RemoteGameStatus
import com.example.domain.model.RewardDrawMode
import com.example.domain.model.RewardItem
import com.example.domain.model.RewardStatus
import com.example.domain.model.RewardType
import com.example.domain.model.RoleAssignmentMode
import com.example.domain.model.SyncState
import com.example.domain.model.TeamFormationMode
import com.example.domain.model.WinnerSide
import com.example.domain.model.assignPlayerToRoleOrTeam
import com.example.domain.model.buildRandomTeamsBalanced
import com.example.domain.model.computeNextPublishAtMillis
import com.example.domain.model.deleteManualTeam
import com.example.domain.model.evaluatePublishEligibility
import com.example.domain.model.filterVisiblePublishedSnapshotsForOni
import com.example.domain.model.movePlayerBetweenTeams
import com.example.domain.model.reconcileTeamsPreservingAssignments
import com.example.domain.model.upsertManualTeam
import com.example.domain.model.validateGameSchedule
import com.example.domain.model.validateTeamFormation
import com.example.domain.model.victoryMessage
import com.example.service.NotificationHelper
import kotlinx.coroutines.sync.withLock
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.UUID
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class FirestoreGameRepository(
    context: Context,
    private val authGateway: FirebaseAuthGateway,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val locationRepository: LocationRepository,
    private val notificationHelper: NotificationHelper = NotificationHelper(context.applicationContext),
    private val notificationPrefsProvider: () -> NotificationPreferences = { NotificationPreferences() },
) : GameRepository, CloudFunctionsGameAuthority, FirestoreGpsSyncGateway {

    private val appContext = context.applicationContext
    private val db: FirebaseFirestore by lazy {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        }
        FirebaseFirestore.getInstance(appContext.getString(R.string.firestore_database_id))
    }
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val isConfigured: Boolean = true

    override val backendStatus: BackendIntegrationStatus
        get() = BackendIntegrationStatus(
            isFirebaseConfigured = true,
            isAuthConnected = authGateway.authState.value.isSignedIn,
            isFirestoreConnected = _syncState.value == SyncState.ONLINE || _syncState.value == SyncState.SYNCING,
            isCloudFunctionsReady = false,
            setupNotes = "Firebase Auth / Cloud Firestore 接続済み（第5段階：ミッション・報酬同期・GPS・ルール判定対応）。Cloud Functionsは未導入です。",
        )

    private val _activeGame = MutableStateFlow<GameSession?>(null)
    override val activeGame: StateFlow<GameSession?> = _activeGame.asStateFlow()

    private val _lobbyGame = MutableStateFlow<GameSession?>(null)
    override val lobbyGame: StateFlow<GameSession?> = _lobbyGame.asStateFlow()

    private val _pastGames = MutableStateFlow<List<GameSession>>(emptyList())
    override val pastGames: StateFlow<List<GameSession>> = _pastGames.asStateFlow()

    private val _syncState = MutableStateFlow(SyncState.ONLINE)
    override val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val _simulatedOffline = MutableStateFlow(false)
    override val simulatedOffline: StateFlow<Boolean> = _simulatedOffline.asStateFlow()

    private val _lastSyncError = MutableStateFlow<String?>(null)
    val lastSyncError: StateFlow<String?> = _lastSyncError.asStateFlow()

    private var userGamesRegistration: ListenerRegistration? = null
    private var activeMembersRegistration: ListenerRegistration? = null
    private var activeTeamsRegistration: ListenerRegistration? = null
    private var activeMissionsRegistration: ListenerRegistration? = null
    private var activeRewardsRegistration: ListenerRegistration? = null
    private var trackedActiveGameId: String? = null
    private var latestActiveDto: GameDto? = null
    private var latestActiveMembers: List<GameMemberDto> = emptyList()
    private var latestActiveTeams: List<GameTeamDto> = emptyList()
    private var latestActiveMissions: List<TeamMissionDto> = emptyList()
    private var latestActiveRewards: List<TeamRewardDto> = emptyList()
    private var listenerAttachedAtMillis: Long = System.currentTimeMillis()
    private val lastObservedTeamsByGame = mutableMapOf<String, Map<String, GameTeam>>()
    private val lastObservedMissionsByGame = mutableMapOf<String, Map<String, MissionItem>>()
    private val lastObservedRewardsByGame = mutableMapOf<String, Map<String, RewardItem>>()
    private val lastObservedGameStatusById = mutableMapOf<String, GameStatus>()
    private var isRepositoryEnabled: Boolean = false

    private val memberColors = listOf(
        0xFF00BFA5L,
        0xFFE53935L,
        0xFF29B6F6L,
        0xFFFF6D00L,
        0xFFAB47BCL,
        0xFF66BB6AL,
    )

    init {
        repoScope.launch {
            authGateway.authState.collect { auth ->
                if (isRepositoryEnabled && auth.isSignedIn && !auth.uid.isNullOrBlank()) {
                    attachUserGamesListener(auth.uid)
                } else {
                    detachUserListeners()
                }
            }
        }
    }

    fun setRepositoryActive(active: Boolean) {
        isRepositoryEnabled = active
        if (!active) {
            detachUserListeners()
        } else {
            val auth = authGateway.authState.value
            if (auth.isSignedIn && !auth.uid.isNullOrBlank()) {
                attachUserGamesListener(auth.uid)
            } else {
                _syncState.value = SyncState.OFFLINE
                _lastSyncError.value = null
            }
        }
    }

    suspend fun detachAllListenersOnSignOut() {
        withContext(NonCancellable) {
            detachUserListeners()
        }
    }

    private fun detachActiveHydrationListeners() {
        activeMembersRegistration?.remove()
        activeMembersRegistration = null
        activeTeamsRegistration?.remove()
        activeTeamsRegistration = null
        activeMissionsRegistration?.remove()
        activeMissionsRegistration = null
        activeRewardsRegistration?.remove()
        activeRewardsRegistration = null
        trackedActiveGameId = null
        latestActiveDto = null
        latestActiveMembers = emptyList()
        latestActiveTeams = emptyList()
        latestActiveMissions = emptyList()
        latestActiveRewards = emptyList()
    }

    private fun detachUserListeners() {
        userGamesRegistration?.remove()
        userGamesRegistration = null
        detachActiveHydrationListeners()
        lastObservedTeamsByGame.clear()
        lastObservedMissionsByGame.clear()
        lastObservedRewardsByGame.clear()
        lastObservedGameStatusById.clear()
        _activeGame.value = null
        _lobbyGame.value = null
        _pastGames.value = emptyList()
    }

    fun retrySync() {
        val auth = authGateway.authState.value
        if (auth.isSignedIn && !auth.uid.isNullOrBlank()) {
            _lastSyncError.value = null
            attachUserGamesListener(auth.uid)
        } else {
            _lastSyncError.value = "Googleアカウントでサインインしてください。"
            _syncState.value = SyncState.SYNC_ERROR
        }
    }

    private var userGamesFetchGeneration: Long = 0L

    private fun attachUserGamesListener(uid: String) {
        userGamesRegistration?.remove()
        detachActiveHydrationListeners()
        listenerAttachedAtMillis = System.currentTimeMillis()
        val generation = ++userGamesFetchGeneration
        _syncState.value = SyncState.SYNCING
        _lastSyncError.value = null

        val path = "games"
        userGamesRegistration = db.collection(path)
            .whereArrayContains("memberUids", uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    handleFirestoreError(error, OperationType.LIST, path)
                    _syncState.value = SyncState.SYNC_ERROR
                    _lastSyncError.value = toJapaneseFirestoreErrorMessage(error, "ゲーム一覧の同期に失敗しました。")
                    return@addSnapshotListener
                }
                val docs = snapshot?.documents.orEmpty()
                val rawDtos = docs.mapNotNull { doc ->
                    doc.toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                val sessions = rawDtos.map { dto ->
                    dto.toDomainSession(
                        currentUserUid = uid,
                        members = emptyList(),
                        teams = emptyList(),
                    )
                }.sortedByDescending { it.startTimeMillis }

                _lobbyGame.value = sessions.firstOrNull { it.status == GameStatus.WAITING }

                val activeDto = rawDtos.firstOrNull {
                    RemoteGameStatus.fromRaw(it.status).domainStatus == GameStatus.ACTIVE
                }
                if (activeDto != null) {
                    ensureActiveGameHydrationListeners(activeDto, uid)
                } else {
                    detachActiveHydrationListeners()
                    _activeGame.value = null
                }

                rawDtos.forEach { dto ->
                    val domainStatus = RemoteGameStatus.fromRaw(dto.status).domainStatus
                    val prevStatus = lastObservedGameStatusById[dto.id]
                    if (prevStatus == GameStatus.ACTIVE &&
                        (domainStatus == GameStatus.FINISHED || domainStatus == GameStatus.ABORTED)
                    ) {
                        val endedSession = dto.toDomainSession(
                            currentUserUid = uid,
                            members = if (dto.id == trackedActiveGameId) latestActiveMembers else emptyList(),
                            teams = if (dto.id == trackedActiveGameId) latestActiveTeams else emptyList(),
                            teamMissions = if (dto.id == trackedActiveGameId) latestActiveMissions else emptyList(),
                            rewards = if (dto.id == trackedActiveGameId) latestActiveRewards else emptyList(),
                        )
                        dispatchGameEndedNotification(endedSession)
                    }
                    lastObservedGameStatusById[dto.id] = domainStatus
                }

                val initialPast = sessions.filter {
                    it.status == GameStatus.FINISHED || it.status == GameStatus.ABORTED
                }
                _pastGames.value = initialPast
                _syncState.value = SyncState.ONLINE
                _lastSyncError.value = null

                val pastDtos = rawDtos.filter { dto ->
                    val domainStatus = RemoteGameStatus.fromRaw(dto.status).domainStatus
                    domainStatus == GameStatus.FINISHED || domainStatus == GameStatus.ABORTED
                }
                if (pastDtos.isNotEmpty()) {
                    repoScope.launch {
                        val hydratedPast = pastDtos.map { dto ->
                            runCatching {
                                val gameRef = db.collection("games").document(dto.id)
                                val members = gameRef.collection("members").get().await().documents
                                    .mapNotNull { it.toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                                val teams = gameRef.collection("teams").get().await().documents
                                    .mapNotNull { it.toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                                val missions = gameRef.collection("teamMissions").get().await().documents
                                    .mapNotNull { it.toObject(TeamMissionDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                                val rewards = gameRef.collection("rewards").get().await().documents
                                    .mapNotNull { it.toObject(TeamRewardDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                                dto.toDomainSession(
                                    currentUserUid = uid,
                                    members = members,
                                    teams = teams,
                                    teamMissions = missions,
                                    rewards = rewards,
                                )
                            }.getOrElse {
                                dto.toDomainSession(currentUserUid = uid, members = emptyList(), teams = emptyList())
                            }
                        }.sortedByDescending { it.startTimeMillis }
                        if (isRepositoryEnabled &&
                            authGateway.authState.value.uid == uid &&
                            userGamesFetchGeneration == generation
                        ) {
                            _pastGames.value = hydratedPast
                        }
                    }
                }
            }
    }

    private fun ensureActiveGameHydrationListeners(activeDto: GameDto, uid: String) {
        val gameId = activeDto.id
        latestActiveDto = activeDto
        if (trackedActiveGameId == gameId) {
            emitHydratedActiveGame(uid)
            return
        }
        detachActiveHydrationListeners()
        trackedActiveGameId = gameId
        latestActiveDto = activeDto
        emitHydratedActiveGame(uid)

        val gameRef = db.collection("games").document(gameId)
        activeMembersRegistration = gameRef.collection("members")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    handleFirestoreError(error, OperationType.LIST, "games/$gameId/members")
                    return@addSnapshotListener
                }
                latestActiveMembers = snap?.documents.orEmpty().mapNotNull { doc ->
                    doc.toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                emitHydratedActiveGame(uid)
            }

        activeTeamsRegistration = gameRef.collection("teams")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    handleFirestoreError(error, OperationType.LIST, "games/$gameId/teams")
                    return@addSnapshotListener
                }
                latestActiveTeams = snap?.documents.orEmpty().mapNotNull { doc ->
                    doc.toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                emitHydratedActiveGame(uid)
            }

        activeMissionsRegistration = gameRef.collection("teamMissions")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    handleFirestoreError(error, OperationType.LIST, "games/$gameId/teamMissions")
                    return@addSnapshotListener
                }
                latestActiveMissions = snap?.documents.orEmpty().mapNotNull { doc ->
                    doc.toObject(TeamMissionDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                emitHydratedActiveGame(uid)
            }

        activeRewardsRegistration = gameRef.collection("rewards")
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    handleFirestoreError(error, OperationType.LIST, "games/$gameId/rewards")
                    return@addSnapshotListener
                }
                latestActiveRewards = snap?.documents.orEmpty().mapNotNull { doc ->
                    doc.toObject(TeamRewardDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                emitHydratedActiveGame(uid)
            }
    }

    private fun emitHydratedActiveGame(uid: String) {
        val dto = latestActiveDto ?: return
        val session = dto.toDomainSession(
            currentUserUid = uid,
            members = latestActiveMembers,
            teams = latestActiveTeams,
            teamMissions = latestActiveMissions,
            rewards = latestActiveRewards,
        )
        _activeGame.value = session
        dispatchRealtimeNotifications(session)
    }

    private fun dispatchRealtimeNotifications(session: GameSession) {
        val me = session.currentUser ?: return
        val prefs = notificationPrefsProvider()
        val prevTeams = lastObservedTeamsByGame[session.id].orEmpty()
        val currentTeamsById = session.teams.associateBy { it.teamId }

        if (session.status == GameStatus.ACTIVE) {
            // 1) 逃走者：自チームに未処理の確保依頼がある場合は通知（復帰時も未通知のものを確実に通知）
            session.pendingCaptureRequestForCurrentUserTeam?.let { pendingTeam ->
                val reqTs = pendingTeam.captureRequestedAtMillis ?: 0L
                val event = GameEvent(
                    id = "cap_req_${session.id}_${pendingTeam.teamId}_$reqTs",
                    gameId = session.id,
                    type = GameEventType.CAPTURE_REQUESTED,
                    title = "確保確認（${pendingTeam.teamName}）",
                    description = "${pendingTeam.captureRequestedByPlayerName ?: "鬼"} から確保確認が届いています。",
                    timestampMillis = reqTs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    actorPlayerId = pendingTeam.captureRequestedByPlayerId,
                    targetTeamId = pendingTeam.teamId,
                )
                notificationHelper.notifyGameEvent(event, prefs, isUrgentCapture = true)
            }

            // 2) 鬼：対象チームが確保を拒否したリアルタイム通知
            if (me.role == PlayerRole.ONI) {
                session.runnerTeams.filter { it.isCaptureRequestRejected }.forEach { rejectedTeam ->
                    val rejAt = rejectedTeam.captureRejectedAtMillis ?: 0L
                    val prevTeam = prevTeams[rejectedTeam.teamId]
                    val transitionedFromPending = prevTeam?.captureRequestStatus == CaptureRequestStatus.PENDING
                    val isFresh = rejAt >= listenerAttachedAtMillis - 10_000L
                    if (transitionedFromPending || isFresh) {
                        val event = GameEvent(
                            id = "cap_rej_${session.id}_${rejectedTeam.teamId}_$rejAt",
                            gameId = session.id,
                            type = GameEventType.CAPTURE_REJECTED,
                            title = "${rejectedTeam.teamName}が確保を拒否",
                            description = "${rejectedTeam.captureRejectedByPlayerName ?: "逃走者"} が確保依頼を拒否しました。",
                            timestampMillis = rejAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                            actorPlayerId = rejectedTeam.captureRejectedByPlayerId,
                            targetTeamId = rejectedTeam.teamId,
                        )
                        notificationHelper.notifyGameEvent(event, prefs, isUrgentCapture = false)
                    }
                }
            }
        }

        // 3) チーム確保確定のリアルタイム通知
        session.runnerTeams.filter { it.isCaptured }.forEach { capturedTeam ->
            val prevTeam = prevTeams[capturedTeam.teamId]
            val capAt = capturedTeam.capturedAtMillis ?: 0L
            val newlyCaptured = prevTeam != null && !prevTeam.isCaptured
            val isFresh = capAt >= listenerAttachedAtMillis - 10_000L
            if (newlyCaptured || isFresh) {
                val event = GameEvent(
                    id = "cap_conf_${session.id}_${capturedTeam.teamId}_$capAt",
                    gameId = session.id,
                    type = GameEventType.PLAYER_CAPTURED,
                    title = "${capturedTeam.teamName}の確保が確定",
                    description = "${capturedTeam.teamName} が確保されました。",
                    timestampMillis = capAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    targetTeamId = capturedTeam.teamId,
                    capturedMemberIds = capturedTeam.memberIds,
                )
                val capturedMembers = session.participants.filter { it.id in capturedTeam.memberIds }
                notificationHelper.notifyTeamCapture(event, capturedMembers, session.participants, prefs)
            }
        }

        // 4) ミッション発行・達成・報酬のリアルタイム通知
        val allMissions = (session.activeMissions + session.completedMissions)
        val currentMissionsById = allMissions.associateBy { it.id }
        val prevMissions = lastObservedMissionsByGame[session.id]
        val currentRewardsById = session.earnedRewards.associateBy { it.id }
        val prevRewards = lastObservedRewardsByGame[session.id]

        if (session.status == GameStatus.ACTIVE) {
            allMissions.forEach { mission ->
                val prev = prevMissions?.get(mission.id)
                val isOwnTeam = me.teamId != null && mission.teamId == me.teamId
                val isNewlyIssued = mission.status == MissionStatus.ACTIVE &&
                    ((prevMissions != null && prev == null) ||
                        (prevMissions == null && mission.issuedAtMillis >= listenerAttachedAtMillis - 10_000L))
                if (isNewlyIssued && isOwnTeam) {
                    val event = GameEvent(
                        id = "mis_iss_${session.id}_${mission.id}",
                        gameId = session.id,
                        type = GameEventType.MISSION_ISSUED,
                        title = "新ミッション：${mission.title}",
                        description = "${mission.teamName ?: "逃走者チーム"} 宛のミッション（目標: ${mission.targetStationName}）",
                        timestampMillis = mission.issuedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        targetTeamId = mission.teamId,
                    )
                    notificationHelper.notifyGameEvent(event, prefs, isUrgentCapture = false)
                }

                val compAt = mission.completedAtMillis ?: 0L
                val newlyCompleted = mission.status == MissionStatus.COMPLETED && (
                    (prev != null && prev.status != MissionStatus.COMPLETED) ||
                        (prev == null && prevMissions != null) ||
                        (prevMissions == null && compAt >= listenerAttachedAtMillis - 10_000L)
                    )
                if (newlyCompleted) {
                    val event = GameEvent(
                        id = "mis_cmp_${session.id}_${mission.id}",
                        gameId = session.id,
                        type = GameEventType.MISSION_COMPLETED,
                        title = "ミッション達成：${mission.title}",
                        description = "${mission.teamName ?: "逃走者チーム"}（${mission.completedByPlayerName ?: "逃走者"}）が達成しました。",
                        timestampMillis = compAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        actorPlayerId = mission.completedByPlayerId,
                        targetTeamId = mission.teamId,
                    )
                    notificationHelper.notifyGameEvent(event, prefs, isUrgentCapture = false)
                }
            }

            session.earnedRewards.forEach { reward ->
                val prev = prevRewards?.get(reward.id)
                val isOwnTeam = me.teamId != null && reward.teamId == me.teamId
                val newlyUsed = reward.lastUsedAtMillis != null &&
                    (prev == null || prev.remainingUses > reward.remainingUses) &&
                    ((prevRewards != null) || reward.lastUsedAtMillis >= listenerAttachedAtMillis - 10_000L)
                if (newlyUsed && isOwnTeam) {
                    val event = GameEvent(
                        id = "rew_use_${session.id}_${reward.id}_${reward.remainingUses}",
                        gameId = session.id,
                        type = GameEventType.REWARD_USED,
                        title = "報酬発動：${reward.title}",
                        description = "${reward.lastUsedByPlayerName ?: "メンバー"} が ${reward.teamName ?: "チーム"} の報酬を使用しました。",
                        timestampMillis = reward.lastUsedAtMillis ?: System.currentTimeMillis(),
                        actorPlayerId = reward.lastUsedByPlayerId,
                        targetTeamId = reward.teamId,
                    )
                    notificationHelper.notifyGameEvent(event, prefs, isUrgentCapture = false)
                }
            }
        }

        // 5) ゲーム終了・引き分け遷移のリアルタイム通知
        val prevStatus = lastObservedGameStatusById[session.id]
        if (prevStatus == GameStatus.ACTIVE &&
            (session.status == GameStatus.FINISHED || session.status == GameStatus.ABORTED)
        ) {
            dispatchGameEndedNotification(session)
        }

        lastObservedTeamsByGame[session.id] = currentTeamsById
        lastObservedMissionsByGame[session.id] = currentMissionsById
        lastObservedRewardsByGame[session.id] = currentRewardsById
        lastObservedGameStatusById[session.id] = session.status
    }

    private fun dispatchGameEndedNotification(session: GameSession) {
        val eventType = if (session.status == GameStatus.ABORTED) {
            GameEventType.GAME_ABORTED
        } else {
            GameEventType.GAME_ENDED
        }
        val endTs = session.actualEndTimeMillis ?: System.currentTimeMillis()
        val event = GameEvent(
            id = "game_end_${session.id}_${session.status.name}",
            gameId = session.id,
            type = eventType,
            title = session.victoryMessage(),
            description = "${session.title} が終了しました。",
            timestampMillis = endTs,
        )
        notificationHelper.notifyGameEvent(event, notificationPrefsProvider(), isUrgentCapture = true)
    }

    override suspend fun refreshActiveGameOnResume() {
        val uid = authGateway.authState.value.uid
        if (!isRepositoryEnabled || uid.isNullOrBlank()) return
        val targetGameId = _activeGame.value?.id ?: trackedActiveGameId ?: return
        runCatching {
            val session = fetchGameSessionOnce(targetGameId, uid, preferServer = true).getOrNull() ?: return@runCatching
            if (session.status == GameStatus.ACTIVE) {
                _activeGame.value = session
            } else {
                _activeGame.value = null
            }
            dispatchRealtimeNotifications(session)
        }
    }

    override fun observeGameById(gameId: String): Flow<GameSession?> {
        val uid = authGateway.authState.value.uid
        if (uid.isNullOrBlank() || gameId.isBlank()) {
            return flowOf(null)
        }

        val gameFlow = callbackFlow<GameDto?> {
            val path = "games/$gameId"
            val reg = db.collection("games").document(gameId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.GET, path)
                        close(error)
                        return@addSnapshotListener
                    }
                    if (snapshot == null || !snapshot.exists()) {
                        trySend(null)
                    } else {
                        trySend(snapshot.toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
                    }
                }
            awaitClose { reg.remove() }
        }

        val membersFlow = callbackFlow<List<GameMemberDto>> {
            val path = "games/$gameId/members"
            val reg = db.collection("games").document(gameId).collection("members")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, path)
                        close(error)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents.orEmpty().mapNotNull { doc ->
                        doc.toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }

        val teamsFlow = callbackFlow<List<GameTeamDto>> {
            val path = "games/$gameId/teams"
            val reg = db.collection("games").document(gameId).collection("teams")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, path)
                        close(error)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents.orEmpty().mapNotNull { doc ->
                        doc.toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }

        val missionsFlow = callbackFlow<List<TeamMissionDto>> {
            val path = "games/$gameId/teamMissions"
            val reg = db.collection("games").document(gameId).collection("teamMissions")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, path)
                        trySend(emptyList())
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents.orEmpty().mapNotNull { doc ->
                        doc.toObject(TeamMissionDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }

        val rewardsFlow = callbackFlow<List<TeamRewardDto>> {
            val path = "games/$gameId/rewards"
            val reg = db.collection("games").document(gameId).collection("rewards")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, path)
                        trySend(emptyList())
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents.orEmpty().mapNotNull { doc ->
                        doc.toObject(TeamRewardDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }

        return combine(gameFlow, membersFlow, teamsFlow, missionsFlow, rewardsFlow) { gameDto, members, teams, missions, rewards ->
            gameDto?.toDomainSession(
                currentUserUid = uid,
                members = members,
                teams = teams,
                teamMissions = missions,
                rewards = rewards,
            )?.also {
                dispatchRealtimeNotifications(it)
            }
        }.flatMapLatest { baseSession ->
            if (baseSession == null) {
                return@flatMapLatest flowOf(null)
            }
            val me = baseSession.currentUser
            val myTeamId = me?.teamId

            val publishedSnapshotsFlow: Flow<List<PublishedLocationSnapshot>> =
                if (baseSession.status != GameStatus.ACTIVE) {
                    flowOf(emptyList())
                } else {
                    val targetUids = if (me?.role == PlayerRole.ONI) {
                        val participantsById = baseSession.participants.associateBy { it.id }
                        baseSession.activeRunnerTeams
                            .flatMap { it.memberIds }
                            .distinct()
                            .filter { rUid ->
                                val runner = participantsById[rUid]
                                runner != null &&
                                    runner.role == PlayerRole.RUNNER &&
                                    !runner.isCaptured &&
                                    runner.gpsConsentGranted &&
                                    (runner.gpsConsentUpdatedAtMillis == null ||
                                        (runner.lastLocationPublishedAtMillis != null &&
                                            runner.lastLocationPublishedAtMillis >= runner.gpsConsentUpdatedAtMillis))
                            }
                    } else if (me?.role == PlayerRole.RUNNER && !me.isCaptured) {
                        listOf(uid)
                    } else {
                        emptyList()
                    }
                    if (targetUids.isEmpty()) {
                        flowOf(emptyList())
                    } else {
                        val docFlows = targetUids.map { rUid ->
                            callbackFlow<PublishedLocationSnapshot?> {
                                val reg = db.collection("games").document(gameId)
                                    .collection("publishedLocations").document(rUid)
                                    .addSnapshotListener { doc, error ->
                                        if (error != null) {
                                            trySend(null)
                                            return@addSnapshotListener
                                        }
                                        val snap = doc?.takeIf { it.exists() }
                                            ?.toObject(PublishedLocationDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                                            ?.toDomainSnapshot()
                                        trySend(snap)
                                    }
                                awaitClose { reg.remove() }
                            }
                        }
                        combine(docFlows) { snaps ->
                            snaps.filterNotNull().sortedWith(
                                compareByDescending<PublishedLocationSnapshot> { it.publishedAtMillis }
                                    .thenByDescending { it.capturedAtMillis }
                            )
                        }
                    }
                }

            val teamLiveFlow: Flow<Map<String, TeamLiveLocationDto>> =
                if (baseSession.status == GameStatus.ACTIVE &&
                    me?.role == PlayerRole.RUNNER &&
                    !myTeamId.isNullOrBlank()
                ) {
                    observeTeamLiveLocations(gameId, myTeamId)
                } else {
                    flowOf(emptyMap())
                }

            val nowMs = System.currentTimeMillis()
            val revealUntilMs = baseSession.effectiveOniRevealedUntilMillis(myTeamId)
            val canReadOniLocations = baseSession.status == GameStatus.ACTIVE && (
                me?.role == PlayerRole.ONI ||
                    (me?.role == PlayerRole.RUNNER &&
                        myTeamId != null &&
                        !(baseSession.teams.firstOrNull { it.teamId == myTeamId }?.isCaptured ?: true) &&
                        revealUntilMs != null &&
                        revealUntilMs > nowMs)
                )
            val oniLiveFlow: Flow<Map<String, TeamLiveLocationDto>> =
                if (canReadOniLocations) {
                    observeOniLiveLocations(gameId)
                } else {
                    flowOf(emptyMap())
                }

            combine(publishedSnapshotsFlow, teamLiveFlow, oniLiveFlow) { rawSnapshots, liveByUid, oniLiveByUid ->
                val withRawSnaps = baseSession.copy(publishedSnapshots = rawSnapshots)
                val visibleSnaps = if (me?.role == PlayerRole.ONI) {
                    filterVisiblePublishedSnapshotsForOni(withRawSnaps)
                } else {
                    rawSnapshots
                }
                val withSnaps = withRawSnaps.copy(publishedSnapshots = visibleSnaps)
                val refreshedNextPublish = computeNextPublishAtMillis(withSnaps, uid)
                val revealStillValid = me?.role == PlayerRole.ONI ||
                    ((withSnaps.effectiveOniRevealedUntilMillis(myTeamId) ?: 0L) > System.currentTimeMillis())

                val updatedParticipants = withSnaps.participants.map { p ->
                    val teamLive = if (myTeamId != null && p.teamId == myTeamId) liveByUid[p.id] else null
                    val oniLive = if (revealStillValid && p.role == PlayerRole.ONI) oniLiveByUid[p.id] else null
                    val live = teamLive ?: oniLive
                    if (live != null &&
                        live.recordedAtMillis > 0L &&
                        live.latitude in -85.0..85.0 &&
                        live.longitude in -180.0..180.0 &&
                        !(live.latitude == 0.0 && live.longitude == 0.0)
                    ) {
                        val (mx, my) = locationRepository.latLngToNormalizedMap(live.latitude, live.longitude)
                        p.copy(
                            latitude = live.latitude,
                            longitude = live.longitude,
                            mapX = mx,
                            mapY = my,
                            currentStationName = TokyoTransitCatalog.nearestAreaLabel(live.latitude, live.longitude),
                        )
                    } else p
                }
                withSnaps.copy(
                    participants = updatedParticipants,
                    nextPublishAtMillis = refreshedNextPublish,
                )
            }
        }.catch { error ->
            val firestoreEx = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (error is CancellationException && firestoreEx == null) {
                throw error
            }
            _syncState.value = SyncState.SYNC_ERROR
            _lastSyncError.value = toJapaneseFirestoreErrorMessage(
                firestoreEx ?: error,
                "ゲーム状態の同期に失敗しました。",
            )
            emit(null)
        }
    }

    private fun observeTeamLiveLocations(
        gameId: String,
        teamId: String,
    ): Flow<Map<String, TeamLiveLocationDto>> = callbackFlow {
        val path = "games/$gameId/teamLiveLocations"
        val reg = db.collection("games").document(gameId).collection("teamLiveLocations")
            .whereEqualTo("teamId", teamId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    handleFirestoreError(error, OperationType.LIST, path)
                    trySend(emptyMap())
                    return@addSnapshotListener
                }
                val byUid = snapshot?.documents.orEmpty()
                    .mapNotNull { it.toObject(TeamLiveLocationDto::class.java) }
                    .associateBy { it.uid.ifBlank { it.id } }
                trySend(byUid)
            }
        awaitClose { reg.remove() }
    }

    private fun observeOniLiveLocations(
        gameId: String,
    ): Flow<Map<String, TeamLiveLocationDto>> = callbackFlow {
        val path = "games/$gameId/oniLocations"
        val reg = db.collection("games").document(gameId).collection("oniLocations")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    // 探知時間切れに伴う PERMISSION_DENIED 等は安全に空マップでフォールバック
                    trySend(emptyMap())
                    return@addSnapshotListener
                }
                val byUid = snapshot?.documents.orEmpty()
                    .mapNotNull { it.toObject(TeamLiveLocationDto::class.java) }
                    .associateBy { it.uid.ifBlank { it.id } }
                trySend(byUid)
            }
        awaitClose { reg.remove() }
    }

    override fun observeRouteLogsForGame(gameId: String): Flow<List<GpsLogPoint>> {
        val roomFlow = locationRepository.observeLogsForGame(gameId)
        return observeGameById(gameId).flatMapLatest { session ->
            val uid = authGateway.authState.value.uid
            if (uid.isNullOrBlank() || session == null) {
                return@flatMapLatest roomFlow
            }
            val isEnded = session.status == GameStatus.FINISHED || session.status == GameStatus.ABORTED
            val remoteFlow = callbackFlow<List<GpsLogPoint>> {
                val path = "games/$gameId/gpsLogs"
                val query = if (isEnded) {
                    db.collection("games").document(gameId).collection("gpsLogs")
                        .whereEqualTo("gpsConsentGranted", true)
                } else {
                    db.collection("games").document(gameId).collection("gpsLogs")
                        .whereEqualTo("uid", uid)
                }
                val reg = query.addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        handleFirestoreError(error, OperationType.LIST, path)
                        trySend(emptyList())
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents.orEmpty()
                        .mapNotNull { it.toObject(GpsLogDto::class.java)?.toDomainPoint() }
                        .filter { it.recordedAtMillis > 0L }
                    trySend(list)
                }
                awaitClose { reg.remove() }
            }

            combine(roomFlow, remoteFlow) { localLogs, remoteLogs ->
                val merged = LinkedHashMap<String, GpsLogPoint>()
                localLogs.forEach { local ->
                    val normalizedUid = if (local.playerId == "local_player_self") uid else local.playerId
                    val normalized = local.copy(playerId = normalizedUid)
                    merged[normalized.logId] = normalized
                }
                remoteLogs.forEach { remote ->
                    val existing = merged[remote.logId]
                    if (existing == null || existing.isSynced) {
                        merged[remote.logId] = remote
                    }
                }
                merged.values
                    .filter { point -> !isEnded || point.gpsConsentGranted }
                    .sortedBy { it.recordedAtMillis }
            }
        }
    }

    override suspend fun createGame(draft: CreateGameDraft, hostName: String): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val scheduleCheck = validateGameSchedule(draft.startTimeMillis, draft.endTimeMillis)
        if (!scheduleCheck.isValid) {
            return Result.failure(IllegalArgumentException(scheduleCheck.summaryError ?: "開始・終了日時が不正です。"))
        }
        val startMillis = draft.startTimeMillis!!
        val endMillis = draft.endTimeMillis!!

        val prefs = preferencesDataStore.settingsFlow.first()
        val safeHostName = hostName.trim().ifBlank { prefs.user.playerName }.ifBlank { "ホスト" }.take(40)
        val safePhoto = prefs.user.avatarUri?.takeIf { it.isNotBlank() && it.length <= 500 }

        val safeOniCount = draft.oniCount.coerceIn(1, 50)
        val safeRunnerCount = draft.runnerCount.coerceIn(1, 50)
        val safeMaxPlayers = (safeOniCount + safeRunnerCount).coerceIn(MIN_PLAYERS, MAX_PLAYERS)
        val safeAutoOniTeams = draft.autoOniTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT)
        val safeAutoRunnerTeams = draft.autoRunnerTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT)
        val safeRoleMode = if (draft.teamFormationMode == TeamFormationMode.MANUAL) {
            RoleAssignmentMode.MANUAL
        } else {
            RoleAssignmentMode.RANDOM
        }
        val gameId = "game_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val startStation = TokyoTransitCatalog.yamanoteAndCoreStations.first()

        _syncState.value = SyncState.SYNCING
        repeat(5) { attempt ->
            val joinCode = Random.nextInt(100000, 1000000).toString()
            try {
                val codeRef = db.collection("joinCodes").document(joinCode)
                val existingCode = codeRef.get().await()
                if (existingCode.exists()) {
                    if (attempt == 4) {
                        return Result.failure(IllegalStateException("参加コードの採番に失敗しました。再度お試しください。"))
                    }
                    return@repeat
                }

                val gameRef = db.collection("games").document(gameId)
                val memberRef = gameRef.collection("members").document(uid)

                val gameMap = mapOf(
                    "gameName" to draft.title.trim().ifBlank { "都内リアル鬼ごっこ" }.take(80),
                    "joinCode" to joinCode,
                    "status" to RemoteGameStatus.LOBBY.name,
                    "areaLabel" to draft.areaLabel.trim().ifBlank { "東京都区部（JR・メトロ全域）" }.take(100),
                    "createdByUid" to uid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "startAt" to Timestamp(Date(startMillis)),
                    "endAt" to Timestamp(Date(endMillis)),
                    "maxPlayers" to safeMaxPlayers,
                    "oniCount" to safeOniCount,
                    "runnerCount" to safeRunnerCount,
                    "roleAssignmentMode" to safeRoleMode.name,
                    "teamFormationMode" to draft.teamFormationMode.name,
                    "autoOniTeamCount" to safeAutoOniTeams,
                    "autoRunnerTeamCount" to safeAutoRunnerTeams,
                    "memberCount" to 1,
                    "memberUids" to listOf(uid),
                    "missionTemplates" to buildMissionTemplatesForDraft(draft),
                    "rules" to draft.rules.toFirestoreMap(),
                )

                val memberMap = GameMemberDto(
                    uid = uid,
                    displayName = safeHostName,
                    profileImage = safePhoto,
                    role = PlayerRole.ONI.name,
                    teamId = null, // 参加時は未所属から開始し、待機画面で編成する
                    isReady = false,
                    isHost = true,
                    gpsConsentGranted = prefs.privacy.consentInGameLocationSnapshot,
                    currentStationName = startStation.nameJa,
                    mapX = startStation.mapX.toDouble(),
                    mapY = startStation.mapY.toDouble(),
                    latitude = startStation.latitude,
                    longitude = startStation.longitude,
                    routeColorHex = memberColors.first(),
                ).toCreateMap()

                val joinCodeMap = mapOf(
                    "gameId" to gameId,
                    "hostUid" to uid,
                    "status" to RemoteGameStatus.LOBBY.name,
                    "maxPlayers" to safeMaxPlayers,
                    "memberCount" to 1,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )

                val batch = db.batch()
                batch.set(gameRef, gameMap)
                batch.set(memberRef, memberMap)
                batch.set(codeRef, joinCodeMap)
                batch.commit().await()

                val session = fetchGameSessionOnce(gameId, uid).getOrThrow()
                _syncState.value = SyncState.ONLINE
                _lastSyncError.value = null
                return Result.success(session)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFirestoreException) {
                if ((e.code == FirebaseFirestoreException.Code.ALREADY_EXISTS ||
                        e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) && attempt < 4
                ) {
                    val codeExists = runCatching { db.collection("joinCodes").document(joinCode).get().await().exists() }
                        .getOrDefault(false)
                    if (codeExists) return@repeat
                }
                handleFirestoreError(e, OperationType.CREATE, "games/$gameId")
                _syncState.value = SyncState.SYNC_ERROR
                val msg = toJapaneseFirestoreErrorMessage(e, "オンラインゲームの作成に失敗しました。")
                _lastSyncError.value = msg
                return Result.failure(IllegalStateException(msg, e))
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.CREATE, "games/$gameId")
                _syncState.value = SyncState.SYNC_ERROR
                val msg = toJapaneseFirestoreErrorMessage(e, "オンラインゲームの作成に失敗しました。")
                _lastSyncError.value = msg
                return Result.failure(IllegalStateException(msg, e))
            }
        }
        return Result.failure(IllegalStateException("参加コードの生成に失敗しました。もう一度お試しください。"))
    }

    override suspend fun joinGameByCode(code: String, playerName: String): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val cleaned = code.trim()
        if (cleaned.length != 6 || !cleaned.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("6桁の数字コードを入力してください。"))
        }

        _syncState.value = SyncState.SYNCING
        val codePath = "joinCodes/$cleaned"
        return try {
            val codeSnap = db.collection("joinCodes").document(cleaned).get().await()
            if (!codeSnap.exists()) {
                _syncState.value = SyncState.ONLINE
                return Result.failure(NoSuchElementException("コード「$cleaned」に一致する待機中ゲームが見つかりません。"))
            }
            val codeDto = codeSnap.toObject(JoinCodeDto::class.java)
                ?: return Result.failure(IllegalStateException("参加コード情報の読み取りに失敗しました。"))
            val gameId = codeDto.gameId
            if (codeDto.status !in listOf(RemoteGameStatus.LOBBY.name, RemoteGameStatus.READY.name)) {
                _syncState.value = SyncState.ONLINE
                return Result.failure(IllegalStateException("このゲームはすでに開始済み、または終了しています。"))
            }

            // すでに参加済みであれば重複登録せず既存ロビーへ復帰する
            val existingMemberRef = db.collection("games").document(gameId).collection("members").document(uid)
            val existingMemberSnap = existingMemberRef.get().await()
            if (existingMemberSnap.exists()) {
                val existingSession = fetchGameSessionOnce(gameId, uid).getOrThrow()
                _syncState.value = SyncState.ONLINE
                return Result.success(existingSession)
            }

            if (codeDto.memberCount >= codeDto.maxPlayers) {
                _syncState.value = SyncState.ONLINE
                return Result.failure(IllegalStateException("この待機ルームは満員（定員 ${codeDto.maxPlayers}名）です。"))
            }

            val prefs = preferencesDataStore.settingsFlow.first()
            val safeName = playerName.trim().ifBlank { prefs.user.playerName }.ifBlank { "プレイヤー" }.take(40)
            val safePhoto = prefs.user.avatarUri?.takeIf { it.isNotBlank() && it.length <= 500 }
            val color = memberColors[(codeDto.memberCount) % memberColors.size]
            val station = TokyoTransitCatalog.yamanoteAndCoreStations[
                (codeDto.memberCount + 1) % TokyoTransitCatalog.yamanoteAndCoreStations.size
            ]

            val gameRef = db.collection("games").document(gameId)
            val batch = db.batch()
            batch.update(
                gameRef,
                mapOf(
                    "memberUids" to FieldValue.arrayUnion(uid),
                    "memberCount" to FieldValue.increment(1),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.set(
                existingMemberRef,
                GameMemberDto(
                    uid = uid,
                    displayName = safeName,
                    profileImage = safePhoto,
                    role = PlayerRole.RUNNER.name,
                    teamId = null, // 参加直後は未所属。待機室で手動編成またはランダム編成で割り当てる
                    isReady = false,
                    isHost = false,
                    gpsConsentGranted = prefs.privacy.consentInGameLocationSnapshot,
                    currentStationName = station.nameJa,
                    mapX = station.mapX.toDouble(),
                    mapY = station.mapY.toDouble(),
                    latitude = station.latitude,
                    longitude = station.longitude,
                    routeColorHex = color,
                ).toCreateMap(),
            )
            batch.update(
                db.collection("joinCodes").document(cleaned),
                mapOf(
                    "memberCount" to FieldValue.increment(1),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.commit().await()

            val session = fetchGameSessionOnce(gameId, uid).getOrThrow()
            _syncState.value = SyncState.ONLINE
            _lastSyncError.value = null
            Result.success(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, codePath)
            _syncState.value = SyncState.SYNC_ERROR
            val msg = toJapaneseFirestoreErrorMessage(e, "待機ルームへの参加に失敗しました。")
            _lastSyncError.value = msg
            Result.failure(IllegalStateException(msg, e))
        }
    }

    override suspend fun toggleReadyInLobby(gameId: String): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val path = "games/$gameId/members/$uid"
        return try {
            val memberRef = db.document(path)
            val snap = memberRef.get().await()
            val currentReady = snap.getBoolean("isReady") == true
            memberRef.update(
                mapOf(
                    "isReady" to !currentReady,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "準備状態の更新に失敗しました"), e))
        }
    }

    override suspend fun saveManualTeam(
        gameId: String,
        teamId: String?,
        teamName: String,
        role: PlayerRole,
        memberIds: List<String>,
    ): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        return try {
            val (gameRef, memberDocs, teamDocs) = loadHostEditableLobby(gameId, uid).getOrElse {
                return Result.failure(it)
            }
            val participants = memberDocs.map { it.toDomainParticipant() }
            val existingTeams = teamDocs.mapNotNull { it.toObject(GameTeamDto::class.java)?.toDomainTeam(gameId) }

            val (updatedParticipants, updatedTeams) = upsertManualTeam(
                participants = participants,
                existingTeams = existingTeams,
                teamId = teamId,
                teamName = teamName,
                role = role,
                memberIds = memberIds,
                gameId = gameId,
                resetReadyOnChange = true,
            ).getOrElse { return Result.failure(it) }

            persistTeamsAndMemberRoles(gameRef, updatedParticipants, updatedTeams, teamDocs)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "games/$gameId/teams")
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "チームの保存に失敗しました"), e))
        }
    }

    override suspend fun deleteTeam(gameId: String, teamId: String): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        return try {
            val (gameRef, memberDocs, teamDocs) = loadHostEditableLobby(gameId, uid).getOrElse {
                return Result.failure(it)
            }
            val participants = memberDocs.map { it.toDomainParticipant() }
            val existingTeams = teamDocs.mapNotNull { it.toObject(GameTeamDto::class.java)?.toDomainTeam(gameId) }

            val (updatedParticipants, updatedTeams) = deleteManualTeam(
                participants = participants,
                existingTeams = existingTeams,
                teamId = teamId,
                resetReadyOnChange = true,
            )

            persistTeamsAndMemberRoles(gameRef, updatedParticipants, updatedTeams, teamDocs)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "games/$gameId/teams/$teamId")
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "チームの削除に失敗しました"), e))
        }
    }

    override suspend fun movePlayerToTeam(
        gameId: String,
        playerId: String,
        targetTeamId: String?,
    ): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        return try {
            val (gameRef, memberDocs, teamDocs) = loadHostEditableLobby(gameId, uid).getOrElse {
                return Result.failure(it)
            }
            val participants = memberDocs.map { it.toDomainParticipant() }
            val existingTeams = teamDocs.mapNotNull { it.toObject(GameTeamDto::class.java)?.toDomainTeam(gameId) }

            val (updatedParticipants, updatedTeams) = movePlayerBetweenTeams(
                participants = participants,
                existingTeams = existingTeams,
                playerId = playerId,
                targetTeamId = targetTeamId,
                resetReadyOnChange = true,
            )

            persistTeamsAndMemberRoles(gameRef, updatedParticipants, updatedTeams, teamDocs)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "games/$gameId/teams")
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "チーム移動に失敗しました"), e))
        }
    }

    override suspend fun assignPlayerRoleAndTeam(
        gameId: String,
        playerId: String,
        role: PlayerRole,
        targetTeamId: String,
        targetTeamName: String,
    ): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        return try {
            val (gameRef, memberDocs, teamDocs) = loadHostEditableLobby(gameId, uid).getOrElse {
                return Result.failure(it)
            }
            val participants = memberDocs.map { it.toDomainParticipant() }
            val existingTeams = teamDocs.mapNotNull { it.toObject(GameTeamDto::class.java)?.toDomainTeam(gameId) }

            val (updatedParticipants, updatedTeams) = assignPlayerToRoleOrTeam(
                participants = participants,
                existingTeams = existingTeams,
                playerId = playerId,
                role = role,
                targetTeamId = targetTeamId,
                targetTeamName = targetTeamName,
                gameId = gameId,
                resetReadyOnChange = true,
            )

            persistTeamsAndMemberRoles(gameRef, updatedParticipants, updatedTeams, teamDocs)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "games/$gameId/teams")
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "役割・チームの割り当てに失敗しました"), e))
        }
    }

    override suspend fun randomizeTeams(
        gameId: String,
        oniTeamCount: Int,
        runnerTeamCount: Int,
    ): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        return try {
            val (gameRef, memberDocs, teamDocs) = loadHostEditableLobby(gameId, uid).getOrElse {
                return Result.failure(it)
            }
            val participants = memberDocs.map { it.toDomainParticipant() }

            val (updatedParticipants, updatedTeams) = buildRandomTeamsBalanced(
                participants = participants,
                oniTeamCount = oniTeamCount,
                runnerTeamCount = runnerTeamCount,
                gameId = gameId,
                resetReadyOnChange = true,
            ).getOrElse { return Result.failure(it) }

            gameRef.update(
                mapOf(
                    "teamFormationMode" to TeamFormationMode.AUTO.name,
                    "roleAssignmentMode" to RoleAssignmentMode.RANDOM.name,
                    "autoOniTeamCount" to oniTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
                    "autoRunnerTeamCount" to runnerTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()

            persistTeamsAndMemberRoles(gameRef, updatedParticipants, updatedTeams, teamDocs)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "games/$gameId/teams")
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "ランダム編成に失敗しました"), e))
        }
    }

    override suspend fun updateTeamFormationMode(
        gameId: String,
        mode: TeamFormationMode,
        autoOniTeamCount: Int,
        autoRunnerTeamCount: Int,
    ): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val path = "games/$gameId"
        return try {
            val gameSnap = db.document(path).get().await()
            val gameDto = gameSnap.toObject(GameDto::class.java)
                ?: return Result.failure(IllegalStateException("待機ルームが見つかりません"))
            if (gameDto.createdByUid != uid) {
                return Result.failure(IllegalStateException("編成方式の変更はホストのみ行えます。"))
            }
            if (gameDto.status !in listOf(RemoteGameStatus.LOBBY.name, RemoteGameStatus.READY.name)) {
                return Result.failure(IllegalStateException("ゲーム開始後は編成方式を変更できません。"))
            }
            val roleMode = if (mode == TeamFormationMode.MANUAL) RoleAssignmentMode.MANUAL else RoleAssignmentMode.RANDOM
            db.document(path).update(
                mapOf(
                    "teamFormationMode" to mode.name,
                    "roleAssignmentMode" to roleMode.name,
                    "autoOniTeamCount" to autoOniTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
                    "autoRunnerTeamCount" to autoRunnerTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "編成方式の更新に失敗しました"), e))
        }
    }

    private data class HostEditableLobbyData(
        val gameRef: com.google.firebase.firestore.DocumentReference,
        val members: List<GameMemberDto>,
        val teamDocs: List<DocumentSnapshot>,
    )

    private suspend fun loadHostEditableLobby(gameId: String, uid: String): Result<HostEditableLobbyData> {
        val gameRef = db.collection("games").document(gameId)
        val gameDto = gameRef.get().await().toObject(GameDto::class.java)
            ?: return Result.failure(IllegalStateException("待機ルームが見つかりません"))
        if (gameDto.createdByUid != uid) {
            return Result.failure(IllegalStateException("チーム編成の変更はホストのみ行えます。"))
        }
        if (gameDto.status !in listOf(RemoteGameStatus.LOBBY.name, RemoteGameStatus.READY.name)) {
            return Result.failure(IllegalStateException("ゲーム開始後はチーム編成を変更できません。"))
        }
        val memberDocs = gameRef.collection("members").get().await().documents
            .mapNotNull { it.toObject(GameMemberDto::class.java) }
        val teamDocs = gameRef.collection("teams").get().await().documents
        return Result.success(HostEditableLobbyData(gameRef, memberDocs, teamDocs))
    }

    private suspend fun persistTeamsAndMemberRoles(
        gameRef: com.google.firebase.firestore.DocumentReference,
        assignedParticipants: List<PlayerParticipant>,
        teams: List<GameTeam>,
        preloadedTeamDocs: List<DocumentSnapshot>,
    ) {
        val batch = db.batch()
        val gameId = gameRef.id

        assignedParticipants.forEach { p ->
            val memberRef = gameRef.collection("members").document(p.id)
            val updateMap = mapOf<String, Any>(
                "role" to p.role.name,
                "teamId" to (p.teamId ?: FieldValue.delete()),
                "isReady" to p.isReady,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            batch.update(memberRef, updateMap)
        }

        val desiredTeamIds = teams.map { it.teamId }.toSet()
        preloadedTeamDocs.forEach { doc ->
            if (doc.id !in desiredTeamIds) {
                batch.delete(doc.reference)
            }
        }
        teams.forEach { t ->
            batch.set(
                gameRef.collection("teams").document(t.teamId),
                GameTeamDto(
                    teamId = t.teamId,
                    gameId = gameId,
                    teamName = t.teamName,
                    role = t.role.name,
                    memberUids = t.memberIds,
                    status = if (t.isCaptured) "CAPTURED" else "ACTIVE",
                ).toCreateMap(),
            )
        }
        batch.update(
            gameRef,
            mapOf(
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.commit().await()
    }

    override suspend fun updateLobbyRules(gameId: String, rules: GameRuleConfig): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val path = "games/$gameId"
        return try {
            val gameSnap = db.document(path).get().await()
            val gameDto = gameSnap.toObject(GameDto::class.java)
                ?: return Result.failure(IllegalStateException("待機ルームが見つかりません"))
            if (gameDto.createdByUid != uid) {
                return Result.failure(IllegalStateException("ルール変更はホストのみ操作できます。"))
            }
            if (gameDto.status !in listOf(RemoteGameStatus.LOBBY.name, RemoteGameStatus.READY.name)) {
                return Result.failure(IllegalStateException("ゲーム開始後はルールを変更できません。"))
            }
            db.document(path).update(
                mapOf(
                    "rules" to rules.toFirestoreMap(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "ルールの更新に失敗しました"), e))
        }
    }

    override suspend fun updateLobbySettings(
        gameId: String,
        title: String,
        areaLabel: String,
        startTimeMillis: Long,
        endTimeMillis: Long,
        oniCount: Int,
        runnerCount: Int,
        maxPlayers: Int,
        teamFormationMode: TeamFormationMode,
        autoOniTeamCount: Int,
        autoRunnerTeamCount: Int,
        roleAssignmentMode: RoleAssignmentMode,
        rules: GameRuleConfig,
        missionTemplates: List<MissionItem>?,
    ): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val scheduleCheck = validateGameSchedule(startTimeMillis, endTimeMillis)
        if (!scheduleCheck.isValid) {
            return Result.failure(IllegalArgumentException(scheduleCheck.summaryError ?: "開始・終了日時が不正です。"))
        }

        val path = "games/$gameId"
        return try {
            val gameSnap = db.document(path).get().await()
            val gameDto = gameSnap.toObject(GameDto::class.java)
                ?: return Result.failure(IllegalStateException("待機ルームが見つかりません"))
            if (gameDto.createdByUid != uid) {
                return Result.failure(IllegalStateException("設定変更はホストのみ操作できます。"))
            }
            if (gameDto.status !in listOf(RemoteGameStatus.LOBBY.name, RemoteGameStatus.READY.name)) {
                return Result.failure(IllegalStateException("ゲーム開始後は設定を変更できません。"))
            }

            val safeOni = oniCount.coerceIn(1, 50)
            val safeRunner = runnerCount.coerceIn(1, 50)
            val safeMax = (safeOni + safeRunner).coerceIn(maxOf(MIN_PLAYERS, gameDto.memberCount), MAX_PLAYERS)
            val safeAutoOni = autoOniTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT)
            val safeAutoRunner = autoRunnerTeamCount.coerceIn(MIN_TEAM_COUNT, MAX_TEAM_COUNT)

            val updateMap = buildMap<String, Any> {
                put("gameName", title.trim().ifBlank { gameDto.gameName }.take(80))
                put("areaLabel", areaLabel.trim().ifBlank { gameDto.areaLabel }.take(100))
                put("startAt", Timestamp(Date(startTimeMillis)))
                put("endAt", Timestamp(Date(endTimeMillis)))
                put("maxPlayers", safeMax)
                put("oniCount", safeOni)
                put("runnerCount", safeRunner)
                put("teamFormationMode", teamFormationMode.name)
                put("autoOniTeamCount", safeAutoOni)
                put("autoRunnerTeamCount", safeAutoRunner)
                put("roleAssignmentMode", roleAssignmentMode.name)
                put("rules", rules.toFirestoreMap())
                put("updatedAt", FieldValue.serverTimestamp())
                if (missionTemplates != null) {
                    put(
                        "missionTemplates",
                        missionTemplates
                            .distinctBy { it.templateId.ifBlank { it.id } }
                            .take(30)
                            .map { it.toFirestoreTemplateMap() },
                    )
                }
            }

            val batch = db.batch()
            batch.update(db.document(path), updateMap)
            batch.update(
                db.collection("joinCodes").document(gameDto.joinCode),
                mapOf(
                    "maxPlayers" to safeMax,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.commit().await()

            val updated = fetchGameSessionOnce(gameId, uid).getOrThrow()
            Result.success(updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "待機ルーム設定の更新に失敗しました"), e))
        }
    }

    override suspend fun dissolveLobby(gameId: String): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val path = "games/$gameId"
        return try {
            val gameDto = db.document(path).get().await().toObject(GameDto::class.java)
                ?: return Result.failure(IllegalStateException("待機ルームが見つかりません"))
            if (gameDto.createdByUid != uid) {
                return Result.failure(IllegalStateException("待機ルームの解散はホストのみ行えます。"))
            }
            if (gameDto.status !in listOf(RemoteGameStatus.LOBBY.name, RemoteGameStatus.READY.name)) {
                return Result.failure(IllegalStateException("すでに開始または終了しているゲームは解散できません。"))
            }

            val batch = db.batch()
            batch.update(
                db.document(path),
                mapOf(
                    "status" to RemoteGameStatus.CANCELLED.name,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.update(
                db.collection("joinCodes").document(gameDto.joinCode),
                mapOf(
                    "status" to RemoteGameStatus.CANCELLED.name,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "ルームの解散に失敗しました"), e))
        }
    }

    override suspend fun leaveLobby(gameId: String): Result<Unit> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val path = "games/$gameId"
        return try {
            val gameRef = db.document(path)
            val gameDto = gameRef.get().await().toObject(GameDto::class.java)
                ?: return Result.failure(IllegalStateException("待機ルームが見つかりません"))
            if (gameDto.createdByUid == uid) {
                return Result.failure(IllegalStateException("ホストは「離脱」ではなく「ルームを解散」を選択してください。"))
            }
            if (gameDto.status !in listOf(RemoteGameStatus.LOBBY.name, RemoteGameStatus.READY.name)) {
                return Result.failure(IllegalStateException("ゲーム開始後は待機ルームから離脱できません。"))
            }

            val memberRef = gameRef.collection("members").document(uid)
            val memberDto = memberRef.get().await().toObject(GameMemberDto::class.java)
            val teamDocs = gameRef.collection("teams").get().await().documents
                .mapNotNull { it.toObject(GameTeamDto::class.java) }

            val batch = db.batch()
            teamDocs.filter { uid in it.memberUids }.forEach { team ->
                val tid = team.teamId.ifBlank { team.id }
                val remaining = team.memberUids.filterNot { it == uid }
                if (remaining.isEmpty()) {
                    batch.delete(gameRef.collection("teams").document(tid))
                } else {
                    batch.update(
                        gameRef.collection("teams").document(tid),
                        mapOf(
                            "memberUids" to FieldValue.arrayRemove(uid),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }
            }
            if (memberDto != null) {
                batch.delete(memberRef)
            }
            batch.update(
                gameRef,
                mapOf(
                    "memberUids" to FieldValue.arrayRemove(uid),
                    "memberCount" to FieldValue.increment(-1),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.update(
                db.collection("joinCodes").document(gameDto.joinCode),
                mapOf(
                    "memberCount" to FieldValue.increment(-1),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "待機ルームからの離脱に失敗しました"), e))
        }
    }

    override suspend fun startGameFromLobby(gameId: String): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val path = "games/$gameId"
        return try {
            val gameRef = db.document(path)
            val gameDto = gameRef.get().await().toObject(GameDto::class.java)
                ?: return Result.failure(IllegalStateException("待機ゲームが見つかりません。"))
            if (gameDto.createdByUid != uid) {
                return Result.failure(IllegalStateException("ゲーム開始操作はホストのみ実行できます。"))
            }
            if (gameDto.status !in listOf(RemoteGameStatus.LOBBY.name, RemoteGameStatus.READY.name)) {
                return Result.failure(IllegalStateException("このゲームはすでに開始済み、または終了しています（二重開始を防止）。"))
            }

            val memberDocs = gameRef.collection("members").get().await().documents
                .mapNotNull { it.toObject(GameMemberDto::class.java) }
            val teamDocs = gameRef.collection("teams").get().await().documents
                .mapNotNull { it.toObject(GameTeamDto::class.java)?.toDomainTeam(gameId) }

            val rawParticipants = memberDocs.map { it.toDomainParticipant() }
            val (cleanParticipants, cleanTeams) = reconcileTeamsPreservingAssignments(rawParticipants, teamDocs)

            val teamCheck = validateTeamFormation(cleanParticipants, cleanTeams)
            if (!teamCheck.isValid) {
                return Result.failure(IllegalStateException(teamCheck.issues.first()))
            }

            val sessionForDates = gameDto.toDomainSession(uid, memberDocs, emptyList())
            val scheduleCheck = validateGameSchedule(sessionForDates.startTimeMillis, sessionForDates.endTimeMillis)
            if (!scheduleCheck.isValid) {
                return Result.failure(IllegalStateException(scheduleCheck.summaryError ?: "開始・終了日時の設定を確認してください。"))
            }

            val notReady = memberDocs.filter { !it.isReady }
            if (notReady.isNotEmpty()) {
                val names = notReady.joinToString("・") { it.displayName }
                return Result.failure(IllegalStateException("全員の準備完了（Ready）が必要です。未準備: $names"))
            }

            val batch = db.batch()
            batch.update(
                gameRef,
                mapOf(
                    "status" to RemoteGameStatus.RUNNING.name,
                    "actualStartedAt" to FieldValue.serverTimestamp(),
                    "oniCount" to cleanParticipants.count { it.role == PlayerRole.ONI },
                    "runnerCount" to cleanParticipants.count { it.role == PlayerRole.RUNNER },
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.update(
                db.collection("joinCodes").document(gameDto.joinCode),
                mapOf(
                    "status" to RemoteGameStatus.RUNNING.name,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )

            if (sessionForDates.rules.missionRule.missionsEnabled) {
                val templatePool = sessionForDates.missionTemplates.ifEmpty {
                    TokyoTransitCatalog.defaultMissionPool()
                }
                val missionRule = sessionForDates.rules.missionRule
                val nowMs = System.currentTimeMillis()
                val deadlineMs = nowMs + missionRule.issueIntervalMinutes.coerceAtLeast(1) * 60_000L
                teamDocs.filter { it.role == PlayerRole.RUNNER && it.memberIds.isNotEmpty() && !it.isCaptured }
                    .forEach { team ->
                        val tpl = selectNextMissionTemplate(
                            pool = templatePool,
                            alreadyIssuedForTeam = emptyList(),
                            issuedCount = 0,
                            selectionMethod = missionRule.selectionMethod,
                            rewardDrawMode = missionRule.rewardDrawMode,
                        )
                        val missionDocId = "tm_${team.teamId}_0"
                        batch.set(
                            gameRef.collection("teamMissions").document(missionDocId),
                            buildTeamMissionCreateMap(
                                missionDocId = missionDocId,
                                gameId = gameId,
                                teamId = team.teamId,
                                teamName = team.teamName,
                                template = tpl,
                                deadlineMs = deadlineMs,
                            ),
                        )
                        batch.update(
                            gameRef.collection("teams").document(team.teamId),
                            mapOf(
                                "issuedMissionCount" to 1,
                                "updatedAt" to FieldValue.serverTimestamp(),
                            ),
                        )
                    }
            }

            batch.commit().await()

            val activeSession = fetchGameSessionOnce(gameId, uid).getOrThrow()
            Result.success(activeSession)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "ゲーム開始処理に失敗しました"), e))
        }
    }

    override suspend fun abortGame(gameId: String): Result<GameSession> {
        return transitionRunningGameEnd(gameId, RemoteGameStatus.CANCELLED)
    }

    override suspend fun finishGameByTimeout(gameId: String): Result<GameSession> {
        return transitionRunningGameEnd(gameId, RemoteGameStatus.TIME_OVER)
    }

    private suspend fun transitionRunningGameEnd(gameId: String, target: RemoteGameStatus): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        val path = "games/$gameId"
        return try {
            val gameRef = db.document(path)
            val teamRefs = gameRef.collection("teams").get().await().documents.map { it.reference }

            db.runTransaction { transaction ->
                val gameDto = transaction.get(gameRef)
                    .toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲームが見つかりません")
                val teamDtos = teamRefs.mapNotNull { ref ->
                    transaction.get(ref).toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }

                // すでに他端末により CAPTURED / TIME_OVER / CANCELLED に遷移済みなら二重確定しない
                if (gameDto.status != RemoteGameStatus.RUNNING.name) {
                    return@runTransaction false
                }
                if (target == RemoteGameStatus.CANCELLED && gameDto.createdByUid != uid) {
                    throw IllegalStateException("ゲームの中止はホストのみ実行できます。")
                }
                if (target == RemoteGameStatus.TIME_OVER && uid !in gameDto.memberUids) {
                    throw IllegalStateException("ゲーム参加者のみタイムアップ処理を実行できます。")
                }

                val (winnerSide, winIds, winNames) = when (target) {
                    RemoteGameStatus.CANCELLED -> Triple(WinnerSide.ABORTED, emptyList(), emptyList())
                    RemoteGameStatus.TIME_OVER -> {
                        val runnerTeams = teamDtos.filter {
                            parseRoleRaw(it.role) == PlayerRole.RUNNER && it.memberUids.isNotEmpty()
                        }
                        val survivingRunnerTeams = runnerTeams.filter { it.status != "CAPTURED" }
                        when {
                            survivingRunnerTeams.isNotEmpty() -> Triple(
                                WinnerSide.RUNNER,
                                survivingRunnerTeams.map { it.teamId.ifBlank { it.id } },
                                survivingRunnerTeams.map { it.teamName.ifBlank { "逃走者チーム" } },
                            )
                            runnerTeams.isNotEmpty() -> Triple(WinnerSide.ONI, emptyList(), emptyList())
                            else -> Triple(WinnerSide.ABORTED, emptyList(), emptyList())
                        }
                    }
                    else -> Triple(WinnerSide.ABORTED, emptyList(), emptyList())
                }

                transaction.update(
                    gameRef,
                    mapOf(
                        "status" to target.name,
                        "winnerSide" to winnerSide.name,
                        "winningTeamIds" to winIds,
                        "winningTeamNames" to winNames,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                transaction.update(
                    db.collection("joinCodes").document(gameDto.joinCode),
                    mapOf(
                        "status" to target.name,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                true
            }.await()

            val updated = fetchGameSessionOnce(gameId, uid).getOrThrow()
            Result.success(updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "終了処理に失敗しました"), e))
        }
    }

    private val publishMutex = kotlinx.coroutines.sync.Mutex()

    override suspend fun reportMissionComplete(
        gameId: String,
        missionId: String,
        proofPhotoUri: String?,
    ): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        if (_simulatedOffline.value) {
            return Result.failure(IllegalStateException("オフライン状態：ミッション達成はオンライン復帰後に確定してください。"))
        }
        val path = "games/$gameId/teamMissions/$missionId"
        return try {
            val gameRef = db.collection("games").document(gameId)
            val callerMemberRef = gameRef.collection("members").document(uid)
            val missionRef = gameRef.collection("teamMissions").document(missionId)

            db.runTransaction { transaction ->
                val gameDto = transaction.get(gameRef)
                    .toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲームが見つかりません。")
                val callerMemberDto = transaction.get(callerMemberRef)
                    .toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲーム参加者情報が見つかりません。")
                val missionDto = transaction.get(missionRef)
                    .toObject(TeamMissionDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("指定されたミッションが見つかりません。")

                if (gameDto.status != RemoteGameStatus.RUNNING.name) {
                    throw IllegalStateException("ゲーム終了後はミッション達成を報告できません。")
                }
                val missionRule = gameDto.toDomainRules().missionRule
                if (!missionRule.missionsEnabled) {
                    throw IllegalStateException("このゲームではミッション機能が無効です。")
                }
                if (parseRoleRaw(callerMemberDto.role) != PlayerRole.RUNNER) {
                    throw IllegalStateException("ミッション達成報告は逃走者チームのみ実行できます。")
                }

                val teamId = missionDto.teamId.ifBlank {
                    throw IllegalStateException("対象チーム情報が見つかりません。")
                }
                val teamRef = gameRef.collection("teams").document(teamId)
                val teamDto = transaction.get(teamRef)
                    .toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("対象チームが見つかりません。")

                if (parseRoleRaw(teamDto.role) != PlayerRole.RUNNER || teamDto.status == "CAPTURED") {
                    throw IllegalStateException("確保済みのチームはミッション達成を報告できません。")
                }
                if (uid !in teamDto.memberUids) {
                    throw IllegalStateException("自チームのミッションのみ達成報告できます。")
                }

                val parsedMissionStatus = parseMissionStatusRaw(missionDto.status)
                if (parsedMissionStatus == MissionStatus.COMPLETED) {
                    if (missionDto.completedByUid == uid) {
                        return@runTransaction false
                    }
                    throw IllegalStateException("このミッションは既に ${missionDto.completedByName ?: "チームメンバー"} が達成済みです。")
                }
                if (parsedMissionStatus != MissionStatus.ACTIVE) {
                    throw IllegalStateException("このミッションは期限切れ等のため報告できません。")
                }

                val rewardId = "rew_$missionId"
                val rewardRef = gameRef.collection("rewards").document(rewardId)
                val rewardAlreadyExists = if (missionRule.rewardsEnabled) {
                    transaction.get(rewardRef).exists()
                } else {
                    false
                }

                val missionUpdate = buildMap<String, Any> {
                    put("status", MissionStatus.COMPLETED.name)
                    put("completedByUid", uid)
                    put("completedByName", callerMemberDto.displayName.ifBlank { "逃走者" }.take(40))
                    put("completedAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                    proofPhotoUri?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        put("proofPhotoUri", it.take(500))
                    }
                    if (missionRule.rewardsEnabled) {
                        put("rewardId", rewardId)
                    }
                }
                transaction.update(missionRef, missionUpdate)

                if (missionRule.rewardsEnabled && !rewardAlreadyExists) {
                    val rewardType = parseRewardTypeRaw(missionDto.rewardType)
                    val rewardTitle = missionDto.customRewardLabel?.trim()?.takeIf { it.isNotEmpty() }
                        ?: rewardType.titleJa
                    transaction.set(
                        rewardRef,
                        mapOf(
                            "rewardId" to rewardId,
                            "gameId" to gameId,
                            "teamId" to teamId,
                            "teamName" to teamDto.teamName.ifBlank { missionDto.teamName }.ifBlank { "逃走者チーム" }.take(60),
                            "sourceMissionDocId" to missionId,
                            "sourceMissionTitle" to missionDto.title.ifBlank { "ミッション" }.take(80),
                            "type" to rewardType.name,
                            "title" to rewardTitle.take(80),
                            "description" to rewardType.descriptionJa.take(300),
                            "remainingUses" to rewardType.defaultUses,
                            "maxUses" to rewardType.defaultUses,
                            "status" to RewardStatus.AVAILABLE.name,
                            "grantedAt" to FieldValue.serverTimestamp(),
                            "grantedByUid" to uid,
                            "effectConsumed" to false,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }
                true
            }.await()

            val updated = fetchGameSessionOnce(gameId, uid).getOrThrow()
            Result.success(updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "ミッション達成の同期に失敗しました"), e))
        }
    }

    override suspend fun issueNextMission(gameId: String): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        if (_simulatedOffline.value) {
            return Result.failure(IllegalStateException("オフライン状態：ミッション受領はオンライン復帰後に実行してください。"))
        }
        val path = "games/$gameId/teamMissions"
        return try {
            val gameRef = db.collection("games").document(gameId)
            val callerSnap = gameRef.collection("members").document(uid).get().await()
            val preCaller = callerSnap.toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalStateException("ゲーム参加者情報が見つかりません。"))
            if (parseRoleRaw(preCaller.role) != PlayerRole.RUNNER) {
                return Result.failure(IllegalStateException("ミッション受領は逃走者チームのみ実行できます。"))
            }
            val teamId = preCaller.teamId?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("所属チームが見つかりません。"))

            val existingTeamMissions = gameRef.collection("teamMissions")
                .whereEqualTo("teamId", teamId)
                .get()
                .await()
                .documents
                .mapNotNull { it.toObject(TeamMissionDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                .map { it.toDomainMission() }

            val activeMissionRefs = existingTeamMissions
                .filter { it.status == MissionStatus.ACTIVE }
                .map { gameRef.collection("teamMissions").document(it.id) }

            db.runTransaction { transaction ->
                val gameDto = transaction.get(gameRef)
                    .toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲームが見つかりません。")
                val callerDto = transaction.get(gameRef.collection("members").document(uid))
                    .toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲーム参加者情報が見つかりません。")
                val teamRef = gameRef.collection("teams").document(teamId)
                val teamDto = transaction.get(teamRef)
                    .toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("対象チームが見つかりません。")

                if (gameDto.status != RemoteGameStatus.RUNNING.name) {
                    throw IllegalStateException("ゲーム終了後は新しいミッションを受領できません。")
                }
                val missionRule = gameDto.toDomainRules().missionRule
                if (!missionRule.missionsEnabled) {
                    throw IllegalStateException("このゲームではミッション機能が無効です。")
                }
                if (parseRoleRaw(callerDto.role) != PlayerRole.RUNNER ||
                    parseRoleRaw(teamDto.role) != PlayerRole.RUNNER ||
                    teamDto.status == "CAPTURED" ||
                    uid !in teamDto.memberUids
                ) {
                    throw IllegalStateException("生存中の逃走者チームメンバーのみ次のミッションを受領できます。")
                }

                val liveActiveCount = activeMissionRefs.count { ref ->
                    val dto = transaction.get(ref)
                        .toObject(TeamMissionDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    dto != null && parseMissionStatusRaw(dto.status) == MissionStatus.ACTIVE
                }
                val maxConcurrent = missionRule.maxConcurrentMissions.coerceAtLeast(1)
                if (liveActiveCount >= maxConcurrent) {
                    throw IllegalStateException("同時進行ミッション上限（${maxConcurrent}件）に達しています。進行中のミッションを達成してから次を受領してください。")
                }

                val nextSeq = teamDto.issuedMissionCount.coerceAtLeast(0)
                val missionDocId = "tm_${teamId}_$nextSeq"
                val newMissionRef = gameRef.collection("teamMissions").document(missionDocId)
                if (transaction.get(newMissionRef).exists()) {
                    return@runTransaction false
                }

                val templatePool = gameDto.missionTemplates.mapIndexed { idx, dto -> dto.toDomainTemplate(idx) }
                    .ifEmpty { TokyoTransitCatalog.defaultMissionPool() }
                val selectedTemplate = selectNextMissionTemplate(
                    pool = templatePool,
                    alreadyIssuedForTeam = existingTeamMissions,
                    issuedCount = nextSeq,
                    selectionMethod = missionRule.selectionMethod,
                    rewardDrawMode = missionRule.rewardDrawMode,
                )
                val nowMs = System.currentTimeMillis()
                val deadlineMs = nowMs + missionRule.issueIntervalMinutes.coerceAtLeast(1) * 60_000L

                transaction.set(
                    newMissionRef,
                    buildTeamMissionCreateMap(
                        missionDocId = missionDocId,
                        gameId = gameId,
                        teamId = teamId,
                        teamName = teamDto.teamName.ifBlank { "逃走者チーム" },
                        template = selectedTemplate,
                        deadlineMs = deadlineMs,
                    ),
                )
                transaction.update(
                    teamRef,
                    mapOf(
                        "issuedMissionCount" to (nextSeq + 1),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                true
            }.await()

            val updated = fetchGameSessionOnce(gameId, uid).getOrThrow()
            Result.success(updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "次のミッション受領に失敗しました"), e))
        }
    }

    override suspend fun useReward(gameId: String, rewardId: String): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        if (_simulatedOffline.value) {
            return Result.failure(IllegalStateException("オフライン状態：報酬使用はオンライン復帰後に確定してください。"))
        }
        val path = "games/$gameId/rewards/$rewardId"
        return try {
            val gameRef = db.collection("games").document(gameId)
            val callerMemberRef = gameRef.collection("members").document(uid)
            val rewardRef = gameRef.collection("rewards").document(rewardId)

            db.runTransaction { transaction ->
                val gameDto = transaction.get(gameRef)
                    .toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲームが見つかりません。")
                val callerMemberDto = transaction.get(callerMemberRef)
                    .toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲーム参加者情報が見つかりません。")
                val rewardDto = transaction.get(rewardRef)
                    .toObject(TeamRewardDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("指定された報酬が見つかりません。")

                if (gameDto.status != RemoteGameStatus.RUNNING.name) {
                    throw IllegalStateException("ゲーム終了後は報酬を使用できません。")
                }
                if (parseRoleRaw(callerMemberDto.role) != PlayerRole.RUNNER) {
                    throw IllegalStateException("報酬の使用は逃走者チームのみ実行できます。")
                }

                val teamId = rewardDto.teamId.ifBlank {
                    throw IllegalStateException("対象チーム情報が見つかりません。")
                }
                val teamRef = gameRef.collection("teams").document(teamId)
                val teamDto = transaction.get(teamRef)
                    .toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("対象チームが見つかりません。")

                if (parseRoleRaw(teamDto.role) != PlayerRole.RUNNER || teamDto.status == "CAPTURED") {
                    throw IllegalStateException("確保済みのチームは報酬を使用できません。")
                }
                if (uid !in teamDto.memberUids) {
                    throw IllegalStateException("自チームに付与された報酬のみ使用できます。")
                }
                if (rewardDto.remainingUses <= 0) {
                    throw IllegalStateException("この報酬はすでに使用済みです（二重使用はできません）。")
                }

                val rewardType = parseRewardTypeRaw(rewardDto.type)
                val nowMs = System.currentTimeMillis()
                val rules = gameDto.toDomainRules()
                val intervalMs = rules.locationRule.publishIntervalMinutes.coerceAtLeast(1) * 60_000L
                val lastPubMs = callerMemberDto.lastLocationPublishedAt?.toDate()?.time
                    ?: gameDto.actualStartedAt?.toDate()?.time
                    ?: gameDto.startAt?.toDate()?.time
                    ?: nowMs
                val normalNext = maxOf(lastPubMs + intervalMs, nowMs)

                val effectUntilMs: Long? = when (rewardType) {
                    RewardType.SKIP_NEXT_LOCATION_PUBLISH -> normalNext + intervalMs
                    RewardType.DELAY_NEXT_PUBLISH_10M -> normalNext + 10 * 60_000L
                    RewardType.GRACE_PERIOD_15M -> nowMs + 15 * 60_000L
                    RewardType.REVEAL_ONI_LOCATION_ONCE -> nowMs + 3 * 60_000L
                    RewardType.LIFT_TRANSIT_LIMIT_ONCE -> null
                }

                val newRemaining = rewardDto.remainingUses - 1
                val newStatus = when {
                    newRemaining > 0 -> RewardStatus.AVAILABLE.name
                    effectUntilMs != null -> RewardStatus.ACTIVE_EFFECT.name
                    else -> RewardStatus.EXHAUSTED.name
                }

                val rewardUpdates = buildMap<String, Any?> {
                    put("remainingUses", newRemaining)
                    put("status", newStatus)
                    put("lastUsedByUid", uid)
                    put("lastUsedByName", callerMemberDto.displayName.ifBlank { "逃走者" }.take(40))
                    put("lastUsedAt", FieldValue.serverTimestamp())
                    put("effectUntil", effectUntilMs?.let { Timestamp(Date(it)) })
                    put("effectConsumed", effectUntilMs == null)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                transaction.update(rewardRef, rewardUpdates)

                if (rewardType == RewardType.REVEAL_ONI_LOCATION_ONCE && effectUntilMs != null) {
                    transaction.update(
                        teamRef,
                        mapOf(
                            "oniRevealUntil" to Timestamp(Date(effectUntilMs)),
                            "lastEffectRewardId" to rewardId,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }
                true
            }.await()

            val updated = fetchGameSessionOnce(gameId, uid).getOrThrow()
            Result.success(updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "報酬の使用に失敗しました"), e))
        }
    }

    override suspend fun requestCaptureTeam(gameId: String, teamId: String): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        if (_simulatedOffline.value) {
            return Result.failure(IllegalStateException("オフライン状態：重要な操作はサーバー応答まで確定しません。"))
        }
        val path = "games/$gameId/teams/$teamId"
        return try {
            val gameRef = db.collection("games").document(gameId)
            val callerMemberRef = gameRef.collection("members").document(uid)
            val teamRef = gameRef.collection("teams").document(teamId)

            db.runTransaction { transaction ->
                val gameDto = transaction.get(gameRef)
                    .toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲームが見つかりません。")
                val callerMemberDto = transaction.get(callerMemberRef)
                    .toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲーム参加者情報が見つかりません。")
                val teamDto = transaction.get(teamRef)
                    .toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("指定されたチームが見つかりません。")

                if (gameDto.status != RemoteGameStatus.RUNNING.name) {
                    throw IllegalStateException("進行中のゲームのみ確保確認を送信できます。")
                }
                if (parseRoleRaw(callerMemberDto.role) != PlayerRole.ONI) {
                    throw IllegalStateException("確保確認の送信は鬼のみ実行できます。")
                }
                if (parseRoleRaw(teamDto.role) != PlayerRole.RUNNER || teamDto.status == "CAPTURED") {
                    throw IllegalStateException("有効な未確保の逃走者チームではありません。")
                }
                val reqStatus = CaptureRequestStatus.fromRaw(teamDto.captureRequestStatus)
                if (reqStatus == CaptureRequestStatus.PENDING) {
                    throw IllegalStateException("${teamDto.teamName} には既に確保確認を送信済みです（確認待ち）。")
                }

                transaction.update(
                    teamRef,
                    mapOf(
                        "captureRequestStatus" to CaptureRequestStatus.PENDING.name,
                        "captureRequestedByUid" to uid,
                        "captureRequestedByName" to callerMemberDto.displayName.ifBlank { "鬼" }.take(40),
                        "captureRequestedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }.await()

            val updatedSession = fetchGameSessionOnce(gameId, uid).getOrThrow()
            Result.success(updatedSession)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "確保確認の送信に失敗しました"), e))
        }
    }

    override suspend fun confirmCaptureTeam(gameId: String, teamId: String?): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        if (_simulatedOffline.value) {
            return Result.failure(IllegalStateException("オフライン状態：重要な操作はサーバー応答まで確定しません。"))
        }
        val gameRef = db.collection("games").document(gameId)
        return try {
            val allTeamRefs = gameRef.collection("teams").get().await().documents.map { it.reference }

            db.runTransaction { transaction ->
                val gameDto = transaction.get(gameRef)
                    .toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲームが見つかりません。")
                val callerMemberDto = transaction.get(gameRef.collection("members").document(uid))
                    .toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲーム参加者情報が見つかりません。")

                val teamDtosById = allTeamRefs.associate { ref ->
                    ref.id to transaction.get(ref)
                        .toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }

                val targetTeamId = teamId ?: callerMemberDto.teamId
                    ?: throw IllegalStateException("対象チームが指定されていません。")
                val eventId = "ev_cap_$targetTeamId"
                val eventRef = gameRef.collection("captureEvents").document(eventId)
                val eventExists = transaction.get(eventRef).exists()

                val targetTeamRef = allTeamRefs.firstOrNull { it.id == targetTeamId }
                    ?: gameRef.collection("teams").document(targetTeamId)
                val teamDto = teamDtosById[targetTeamId]
                    ?: throw IllegalStateException("指定されたチームが見つかりません。")

                if (parseRoleRaw(callerMemberDto.role) != PlayerRole.RUNNER) {
                    throw IllegalStateException("確保の承認は対象の逃走者チームの操作でのみ行えます。")
                }
                if (uid !in teamDto.memberUids) {
                    throw IllegalStateException("自チーム宛の確保確認のみ承認できます。")
                }
                if (parseRoleRaw(teamDto.role) != PlayerRole.RUNNER) {
                    throw IllegalStateException("有効な逃走者チームではありません。")
                }
                // 通信再送等による同一ユーザーの二重承認はべき等に成功扱い、他メンバー承認済み・終了済みは拒否
                if (teamDto.status == "CAPTURED" || eventExists) {
                    if (teamDto.capturedConfirmedByUid == uid) {
                        return@runTransaction false
                    }
                    throw IllegalStateException("${teamDto.teamName} は既に確保済みです。")
                }
                if (gameDto.status != RemoteGameStatus.RUNNING.name) {
                    throw IllegalStateException("進行中のゲームのみ確保確認を承認できます。")
                }
                val reqStatus = CaptureRequestStatus.fromRaw(teamDto.captureRequestStatus)
                if (reqStatus == CaptureRequestStatus.REJECTED) {
                    throw IllegalStateException("この確保依頼はすでに拒否されています。")
                }
                if (reqStatus != CaptureRequestStatus.PENDING) {
                    throw IllegalStateException("鬼からの確保確認メッセージがまだ届いていません。")
                }

                val otherRunnerTeamsRemaining = teamDtosById.values
                    .filterNotNull()
                    .filter {
                        parseRoleRaw(it.role) == PlayerRole.RUNNER &&
                            it.teamId.ifBlank { it.id } != targetTeamId &&
                            it.status == "ACTIVE" &&
                            it.memberUids.isNotEmpty()
                    }
                val allRunnerTeamsCaptured = otherRunnerTeamsRemaining.isEmpty()

                transaction.update(
                    targetTeamRef,
                    mapOf(
                        "status" to "CAPTURED",
                        "captureRequestStatus" to CaptureRequestStatus.CONFIRMED.name,
                        "capturedConfirmedByUid" to uid,
                        "capturedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                transaction.set(
                    eventRef,
                    mapOf(
                        "eventId" to eventId,
                        "gameId" to gameId,
                        "teamId" to targetTeamId,
                        "capturedMemberUids" to teamDto.memberUids,
                        "capturedAt" to FieldValue.serverTimestamp(),
                        "capturedByUid" to (teamDto.captureRequestedByUid?.takeIf { it.isNotBlank() } ?: uid),
                        "confirmedByUid" to uid,
                    ),
                )
                if (allRunnerTeamsCaptured) {
                    transaction.update(
                        gameRef,
                        mapOf(
                            "status" to RemoteGameStatus.CAPTURED.name,
                            "winnerSide" to WinnerSide.ONI.name,
                            "winningTeamIds" to emptyList<String>(),
                            "winningTeamNames" to emptyList<String>(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                    transaction.update(
                        db.collection("joinCodes").document(gameDto.joinCode),
                        mapOf(
                            "status" to RemoteGameStatus.CAPTURED.name,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }
                true
            }.await()

            val updatedSession = fetchGameSessionOnce(gameId, uid).getOrThrow()
            Result.success(updatedSession)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "games/$gameId/teams/${teamId ?: "unknown"}")
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "チーム確保の確定に失敗しました"), e))
        }
    }

    override suspend fun rejectCaptureTeam(gameId: String, teamId: String?): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        if (_simulatedOffline.value) {
            return Result.failure(IllegalStateException("オフライン状態：重要な操作はサーバー応答まで確定しません。"))
        }
        val gameRef = db.collection("games").document(gameId)
        return try {
            db.runTransaction { transaction ->
                val gameDto = transaction.get(gameRef)
                    .toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲームが見つかりません。")
                val callerMemberDto = transaction.get(gameRef.collection("members").document(uid))
                    .toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("ゲーム参加者情報が見つかりません。")

                val targetTeamId = teamId ?: callerMemberDto.teamId
                    ?: throw IllegalStateException("対象チームが指定されていません。")
                val targetTeamRef = gameRef.collection("teams").document(targetTeamId)
                val teamDto = transaction.get(targetTeamRef)
                    .toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw IllegalStateException("指定されたチームが見つかりません。")

                if (parseRoleRaw(callerMemberDto.role) != PlayerRole.RUNNER) {
                    throw IllegalStateException("確保の拒否は対象の逃走者チームの操作でのみ行えます。")
                }
                if (uid !in teamDto.memberUids) {
                    throw IllegalStateException("自チーム宛の確保確認のみ拒否できます。")
                }
                if (parseRoleRaw(teamDto.role) != PlayerRole.RUNNER) {
                    throw IllegalStateException("有効な逃走者チームではありません。")
                }
                if (teamDto.status == "CAPTURED") {
                    throw IllegalStateException("${teamDto.teamName} は既に確保済みです。")
                }
                if (gameDto.status != RemoteGameStatus.RUNNING.name) {
                    throw IllegalStateException("進行中のゲームのみ確保確認を拒否できます。")
                }
                val reqStatus = CaptureRequestStatus.fromRaw(teamDto.captureRequestStatus)
                if (reqStatus == CaptureRequestStatus.REJECTED) {
                    if (teamDto.captureRejectedByUid == uid) {
                        return@runTransaction false
                    }
                    throw IllegalStateException("この確保依頼はすでに他メンバーによって拒否されています。")
                }
                if (reqStatus != CaptureRequestStatus.PENDING) {
                    throw IllegalStateException("現在、未処理の確保依頼はありません。")
                }

                transaction.update(
                    targetTeamRef,
                    mapOf(
                        "captureRequestStatus" to CaptureRequestStatus.REJECTED.name,
                        "captureRejectedByUid" to uid,
                        "captureRejectedByName" to callerMemberDto.displayName.ifBlank { "逃走者" }.take(40),
                        "captureRejectedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                true
            }.await()

            val updatedSession = fetchGameSessionOnce(gameId, uid).getOrThrow()
            Result.success(updatedSession)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "games/$gameId/teams/${teamId ?: "unknown"}")
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "確保依頼の拒否に失敗しました"), e))
        }
    }

    override suspend fun publishLocationSnapshotNow(gameId: String): Result<GameSession> {
        return publishLocationSnapshotIfDue(gameId, lastOnlineRecoveredAtMillis = 0L)
    }

    suspend fun publishLocationSnapshotIfDue(gameId: String, lastOnlineRecoveredAtMillis: Long): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        if (_simulatedOffline.value) {
            return Result.failure(IllegalStateException("オフライン状態のため位置スナップショットを公開できません。"))
        }
        return publishMutex.withLock {
            val path = "games/$gameId/publishedLocations/$uid"
            try {
                val session = fetchGameSessionOnce(gameId, uid).getOrThrow()
                val latestLocal = locationRepository.getLatestRecordedPoint(gameId, uid)
                    ?: locationRepository.getLatestRecordedPoint(gameId, "local_player_self")
                val now = System.currentTimeMillis()
                val eligibility = evaluatePublishEligibility(
                    session = session,
                    uid = uid,
                    latestPoint = latestLocal,
                    isOnline = !_simulatedOffline.value,
                    simulatedOffline = _simulatedOffline.value,
                    nowMillis = now,
                    lastOnlineRecoveredAtMillis = lastOnlineRecoveredAtMillis,
                )
                if (!eligibility.shouldPublish) {
                    return@withLock Result.failure(IllegalStateException(eligibility.reason ?: "位置公開の条件を満たしていません。"))
                }

                val validPoint = latestLocal!!
                val me = session.currentUser!!
                val myTeam = me.teamId?.let { tid -> session.teams.firstOrNull { it.teamId == tid } }
                val teamId = myTeam?.teamId ?: me.teamId ?: "runner_$uid"
                val teamName = myTeam?.teamName ?: me.name
                val nearLabel = if (session.isGracePeriodActiveForTeam(teamId, now)) {
                    "東京都区部（エリア表示のみ）"
                } else {
                    TokyoTransitCatalog.nearestAreaLabel(validPoint.latitude, validPoint.longitude)
                }

                val payload = mapOf(
                    "gameId" to gameId,
                    "teamId" to teamId,
                    "teamName" to teamName,
                    "uid" to uid,
                    "displayName" to me.name,
                    "nearStationName" to nearLabel,
                    "latitude" to validPoint.latitude,
                    "longitude" to validPoint.longitude,
                    "accuracyMeters" to validPoint.accuracyMeters.toDouble(),
                    "fixRecordedAt" to Timestamp(Date(validPoint.recordedAtMillis)),
                    "publishedAt" to FieldValue.serverTimestamp(),
                    "isDelayedFallback" to eligibility.isDelayedFallback,
                )

                val gameRef = db.collection("games").document(gameId)
                val pubRef = gameRef.collection("publishedLocations").document(uid)
                val memberRef = gameRef.collection("members").document(uid)
                val batch = db.batch()
                batch.set(pubRef, payload)
                batch.update(
                    memberRef,
                    mapOf(
                        "lastLocationPublishedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                batch.commit().await()

                val updated = fetchGameSessionOnce(gameId, uid).getOrThrow()
                Result.success(updated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.WRITE, path)
                Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "位置情報スナップショットの公開に失敗しました"), e))
            }
        }
    }

    override suspend fun updateLocationConsent(consentGranted: Boolean): Result<Unit> {
        val uid = authGateway.authState.value.uid
        if (uid.isNullOrBlank()) {
            return Result.success(Unit)
        }
        return try {
            val activeSnap = db.collection("games")
                .whereArrayContains("memberUids", uid)
                .whereIn("status", listOf(RemoteGameStatus.LOBBY.name, RemoteGameStatus.READY.name, RemoteGameStatus.RUNNING.name))
                .get()
                .await()
            if (activeSnap.isEmpty) {
                return Result.success(Unit)
            }
            val batch = db.batch()
            activeSnap.documents.forEach { gameDoc ->
                val memberRef = gameDoc.reference.collection("members").document(uid)
                batch.update(
                    memberRef,
                    mapOf(
                        "gpsConsentGranted" to consentGranted,
                        "gpsConsentUpdatedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "games/*/members/$uid")
            Result.failure(IllegalStateException(toJapaneseFirestoreErrorMessage(e, "位置公開同意の更新に失敗しました"), e))
        }
    }

    suspend fun syncTeamLiveLocation(point: GpsLogPoint) {
        val uid = authGateway.authState.value.uid ?: return
        if (_simulatedOffline.value) return
        if (point.role != PlayerRole.RUNNER || point.teamId.isNullOrBlank() || point.gameId.isBlank()) return
        if (point.latitude !in -85.0..85.0 || point.longitude !in -180.0..180.0 ||
            (point.latitude == 0.0 && point.longitude == 0.0)
        ) {
            return
        }
        val path = "games/${point.gameId}/teamLiveLocations/$uid"
        try {
            val payload = mapOf(
                "uid" to uid,
                "gameId" to point.gameId,
                "displayName" to point.playerName.ifBlank { "逃走者" }.take(40),
                "teamId" to point.teamId,
                "role" to PlayerRole.RUNNER.name,
                "latitude" to point.latitude,
                "longitude" to point.longitude,
                "accuracyMeters" to point.accuracyMeters.toDouble(),
                "recordedAtMillis" to point.recordedAtMillis,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            db.document(path).set(payload, SetOptions.merge()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
        }
    }

    suspend fun syncOniLiveLocation(point: GpsLogPoint) {
        val uid = authGateway.authState.value.uid ?: return
        if (_simulatedOffline.value) return
        if (point.role != PlayerRole.ONI || point.teamId.isNullOrBlank() || point.gameId.isBlank()) return
        if (point.latitude !in -85.0..85.0 || point.longitude !in -180.0..180.0 ||
            (point.latitude == 0.0 && point.longitude == 0.0)
        ) {
            return
        }
        val path = "games/${point.gameId}/oniLocations/$uid"
        try {
            val payload = mapOf(
                "uid" to uid,
                "gameId" to point.gameId,
                "displayName" to point.playerName.ifBlank { "鬼" }.take(40),
                "teamId" to point.teamId,
                "role" to PlayerRole.ONI.name,
                "latitude" to point.latitude,
                "longitude" to point.longitude,
                "accuracyMeters" to point.accuracyMeters.toDouble(),
                "recordedAtMillis" to point.recordedAtMillis,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            db.document(path).set(payload, SetOptions.merge()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
        }
    }

    override suspend fun switchDemoPerspectiveRole(gameId: String): Result<GameSession> =
        Result.failure(IllegalStateException("オンラインモードではプレイヤー役割のテスト切替は無効です。"))

    override fun setSimulatedOffline(offline: Boolean) {
        _simulatedOffline.value = offline
    }

    override suspend fun deleteAllLocalHistory(): Result<Unit> {
        locationRepository.clearAllLocalLogs()
        return Result.success(Unit)
    }

    override fun getSampleLobbyCodes(): List<Pair<String, String>> = emptyList()

    override fun resumeDemoActiveGame(): GameSession? = _activeGame.value

    // CloudFunctionsGameAuthority stubs (Phase 3 seam)
    override suspend fun requestStartGame(gameId: String): Result<GameSession> = startGameFromLobby(gameId)
    override suspend fun requestConfirmTeamCapture(gameId: String, catcherId: String, teamId: String): Result<Unit> =
        Result.failure(IllegalStateException("Cloud Functions 未実装（捕獲確定サーバー判定は未導入）"))
    override suspend fun requestMissionCompletion(gameId: String, missionId: String, playerId: String): Result<Unit> =
        Result.failure(IllegalStateException("Cloud Functions 未実装（ミッション判定は未導入）"))
    override suspend fun requestUseReward(gameId: String, rewardId: String, playerId: String): Result<Unit> =
        Result.failure(IllegalStateException("Cloud Functions 未実装（報酬判定は未導入）"))
    override suspend fun requestEndGame(gameId: String, winnerSide: WinnerSide): Result<Unit> =
        Result.failure(IllegalStateException("Cloud Functions 未実装（終了判定は未導入）"))

    override suspend fun uploadUnsyncedLogs(logs: List<GpsLogPoint>): Result<List<Long>> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
        if (_simulatedOffline.value) {
            return Result.failure(IllegalStateException("オフライン状態のためGPSログを同期できません。"))
        }
        val validLogs = logs.filter { point ->
            point.gameId.isNotBlank() &&
                point.logId.isNotBlank() &&
                point.latitude in -85.0..85.0 &&
                point.longitude in -180.0..180.0 &&
                !(point.latitude == 0.0 && point.longitude == 0.0)
        }
        if (validLogs.isEmpty()) {
            return Result.success(emptyList())
        }

        val uploadedRoomIds = mutableListOf<Long>()
        return try {
            validLogs.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { point ->
                    val ref = db.collection("games")
                        .document(point.gameId)
                        .collection("gpsLogs")
                        .document(point.logId)
                    batch.set(ref, point.toFirestoreMap(uid), SetOptions.merge())
                }
                batch.commit().await()
                uploadedRoomIds.addAll(chunk.map { it.id })
            }
            _syncState.value = SyncState.ONLINE
            _lastSyncError.value = null
            Result.success(uploadedRoomIds)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "games/*/gpsLogs")
            _syncState.value = SyncState.SYNC_ERROR
            val msg = toJapaneseFirestoreErrorMessage(e, "GPSログのFirestore同期に失敗しました。")
            _lastSyncError.value = msg
            Result.failure(IllegalStateException(msg, e))
        }
    }

    private fun requireAuthenticatedUid(): Result<String> {
        val uid = authGateway.authState.value.uid
        return if (uid.isNullOrBlank()) {
            Result.failure(IllegalStateException("オンライン操作を行うにはGoogleアカウントでサインインしてください。"))
        } else {
            Result.success(uid)
        }
    }

    private suspend fun fetchGameSessionOnce(
        gameId: String,
        currentUid: String,
        preferServer: Boolean = false,
    ): Result<GameSession> {
        val gameRef = db.collection("games").document(gameId)
        val source = if (preferServer) {
            com.google.firebase.firestore.Source.SERVER
        } else {
            com.google.firebase.firestore.Source.DEFAULT
        }
        val gameSnap = runCatching { gameRef.get(source).await() }.getOrElse { gameRef.get().await() }
        val gameDto = gameSnap.toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?: return Result.failure(IllegalStateException("ゲームデータが見つかりません。"))
        val memberSnap = runCatching { gameRef.collection("members").get(source).await() }
            .getOrElse { gameRef.collection("members").get().await() }
        val memberDocs = memberSnap.documents
            .mapNotNull { it.toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        val teamSnap = runCatching { gameRef.collection("teams").get(source).await() }
            .getOrElse { gameRef.collection("teams").get().await() }
        val teamDocs = teamSnap.documents
            .mapNotNull { it.toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        val missionSnap = runCatching { gameRef.collection("teamMissions").get(source).await() }
            .getOrElse { gameRef.collection("teamMissions").get().await() }
        val missionDocs = missionSnap.documents
            .mapNotNull { it.toObject(TeamMissionDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        val rewardSnap = runCatching { gameRef.collection("rewards").get(source).await() }
            .getOrElse { gameRef.collection("rewards").get().await() }
        val rewardDocs = rewardSnap.documents
            .mapNotNull { it.toObject(TeamRewardDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }

        val baseSession = gameDto.toDomainSession(
            currentUserUid = currentUid,
            members = memberDocs,
            teams = teamDocs,
            teamMissions = missionDocs,
            rewards = rewardDocs,
        )
        val me = baseSession.currentUser
        val targetUids = if (baseSession.status != GameStatus.ACTIVE) {
            emptyList()
        } else if (me?.role == PlayerRole.ONI) {
            val participantsById = baseSession.participants.associateBy { it.id }
            baseSession.activeRunnerTeams
                .flatMap { it.memberIds }
                .distinct()
                .filter { rUid ->
                    val runner = participantsById[rUid]
                    runner != null &&
                        runner.role == PlayerRole.RUNNER &&
                        !runner.isCaptured &&
                        runner.gpsConsentGranted &&
                        (runner.gpsConsentUpdatedAtMillis == null ||
                            (runner.lastLocationPublishedAtMillis != null &&
                                runner.lastLocationPublishedAtMillis >= runner.gpsConsentUpdatedAtMillis))
                }
        } else if (me?.role == PlayerRole.RUNNER && !me.isCaptured) {
            listOf(currentUid)
        } else {
            emptyList()
        }

        val snapshotDocs = mutableListOf<PublishedLocationSnapshot>()
        for (rUid in targetUids) {
            val docSnap = runCatching {
                gameRef.collection("publishedLocations").document(rUid)
                    .get(com.google.firebase.firestore.Source.SERVER).await()
            }.getOrNull() ?: runCatching {
                gameRef.collection("publishedLocations").document(rUid).get().await()
            }.getOrNull()
            if (docSnap != null && docSnap.exists()) {
                docSnap.toObject(PublishedLocationDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?.toDomainSnapshot()
                    ?.let { snapshotDocs.add(it) }
            }
        }

        val nowMs = System.currentTimeMillis()
        val myTeamId = me?.teamId
        val revealActive = baseSession.status == GameStatus.ACTIVE && (
            me?.role == PlayerRole.ONI ||
                (me?.role == PlayerRole.RUNNER &&
                    myTeamId != null &&
                    !(baseSession.teams.firstOrNull { it.teamId == myTeamId }?.isCaptured ?: true) &&
                    (baseSession.effectiveOniRevealedUntilMillis(myTeamId) ?: 0L) > nowMs)
            )
        val oniLocationsByUid = if (revealActive) {
            runCatching {
                gameRef.collection("oniLocations").get(source).await().documents
                    .mapNotNull { it.toObject(TeamLiveLocationDto::class.java) }
                    .associateBy { it.uid.ifBlank { it.id } }
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        val updatedParticipants = if (oniLocationsByUid.isEmpty()) {
            baseSession.participants
        } else {
            baseSession.participants.map { p ->
                val live = if (p.role == PlayerRole.ONI) oniLocationsByUid[p.id] else null
                if (live != null &&
                    live.recordedAtMillis > 0L &&
                    live.latitude in -85.0..85.0 &&
                    live.longitude in -180.0..180.0 &&
                    !(live.latitude == 0.0 && live.longitude == 0.0)
                ) {
                    val (mx, my) = locationRepository.latLngToNormalizedMap(live.latitude, live.longitude)
                    p.copy(
                        latitude = live.latitude,
                        longitude = live.longitude,
                        mapX = mx,
                        mapY = my,
                        currentStationName = TokyoTransitCatalog.nearestAreaLabel(live.latitude, live.longitude),
                    )
                } else p
            }
        }

        val withRaw = baseSession.copy(
            participants = updatedParticipants,
            publishedSnapshots = snapshotDocs,
        )
        val visibleSnapshots = if (me?.role == PlayerRole.ONI) {
            filterVisiblePublishedSnapshotsForOni(withRaw)
        } else {
            snapshotDocs.sortedWith(
                compareByDescending<PublishedLocationSnapshot> { it.publishedAtMillis }
                    .thenByDescending { it.capturedAtMillis }
            )
        }
        val merged = withRaw.copy(publishedSnapshots = visibleSnapshots)
        val refreshedNextPublish = computeNextPublishAtMillis(merged, currentUid)
        return Result.success(merged.copy(nextPublishAtMillis = refreshedNextPublish))
    }

    private fun buildMissionTemplatesForDraft(draft: CreateGameDraft): List<Map<String, Any>> {
        val standardPool = TokyoTransitCatalog.defaultMissionPool()
            .filter { it.id in draft.selectedStandardMissionIds }
        val combined = (standardPool + draft.customMissions)
            .distinctBy { it.templateId.ifBlank { it.id } }
            .take(30)
        return combined.map { it.toFirestoreTemplateMap() }
    }

    private fun selectNextMissionTemplate(
        pool: List<MissionItem>,
        alreadyIssuedForTeam: List<MissionItem>,
        issuedCount: Int,
        selectionMethod: MissionSelectionMethod,
        rewardDrawMode: RewardDrawMode,
    ): MissionItem {
        val safePool = pool.ifEmpty { TokyoTransitCatalog.defaultMissionPool() }
        val cycleIndex = alreadyIssuedForTeam.size / safePool.size
        val usedInCurrentCycle = alreadyIssuedForTeam
            .drop(cycleIndex * safePool.size)
            .map { it.templateId.ifBlank { it.id } }
            .toSet()
        val unusedInCycle = safePool.filter { it.templateId.ifBlank { it.id } !in usedInCurrentCycle }
            .ifEmpty { safePool }

        val chosen = when (selectionMethod) {
            MissionSelectionMethod.ORDERED_LIST -> safePool[issuedCount % safePool.size]
            MissionSelectionMethod.NON_REPEATING_CYCLE -> unusedInCycle.first()
            MissionSelectionMethod.RANDOM_POOL -> unusedInCycle.random()
        }
        val resolvedRewardType = if (rewardDrawMode == RewardDrawMode.RANDOM_POOL) {
            RewardType.entries.random()
        } else {
            chosen.rewardType
        }
        return chosen.copy(rewardType = resolvedRewardType)
    }

    private fun buildTeamMissionCreateMap(
        missionDocId: String,
        gameId: String,
        teamId: String,
        teamName: String,
        template: MissionItem,
        deadlineMs: Long,
    ): Map<String, Any> = buildMap {
        put("missionDocId", missionDocId)
        put(
            "templateId",
            template.templateId.ifBlank { template.id }
                .replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
                .ifBlank { "tpl" }
                .take(120),
        )
        put("gameId", gameId)
        put("teamId", teamId)
        put("teamName", teamName.ifBlank { "逃走者チーム" }.take(60))
        put("title", template.title.ifBlank { "ミッション" }.take(80))
        put("description", template.description.take(300))
        put("type", template.type.name)
        put("targetStationName", template.targetStationName.ifBlank { "東京" }.take(60))
        put("targetMapX", template.targetMapX.toDouble().coerceIn(0.0, 1.0))
        put("targetMapY", template.targetMapY.toDouble().coerceIn(0.0, 1.0))
        put("rewardType", template.rewardType.name)
        template.customRewardLabel?.trim()?.takeIf { it.isNotEmpty() }?.let {
            put("customRewardLabel", it.take(80))
        }
        put("isCustom", template.isCustom)
        put("status", MissionStatus.ACTIVE.name)
        put("issuedAt", FieldValue.serverTimestamp())
        put("deadlineAt", Timestamp(Date(deadlineMs)))
        put("updatedAt", FieldValue.serverTimestamp())
    }
}
