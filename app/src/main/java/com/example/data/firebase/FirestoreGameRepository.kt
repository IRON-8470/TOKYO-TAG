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
import com.example.domain.model.GameRuleConfig
import com.example.domain.model.GameSession
import com.example.domain.model.GameStatus
import com.example.domain.model.GameTeam
import com.example.domain.model.GpsLogPoint
import com.example.domain.model.MAX_PLAYERS
import com.example.domain.model.MAX_TEAM_COUNT
import com.example.domain.model.MIN_PLAYERS
import com.example.domain.model.MIN_TEAM_COUNT
import com.example.domain.model.PlayerParticipant
import com.example.domain.model.PlayerRole
import com.example.domain.model.PublishedLocationSnapshot
import com.example.domain.model.RemoteGameStatus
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
            setupNotes = "Firebase Auth / Cloud Firestore 接続済み（第3段階：GPS記録・同期・位置情報公開・経路共有）。Cloud Functionsは未導入です。",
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

    private fun detachUserListeners() {
        userGamesRegistration?.remove()
        userGamesRegistration = null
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
                _activeGame.value = sessions.firstOrNull { it.status == GameStatus.ACTIVE }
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
                                dto.toDomainSession(currentUserUid = uid, members = members, teams = teams)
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

        return combine(gameFlow, membersFlow, teamsFlow) { gameDto, members, teams ->
            gameDto?.toDomainSession(currentUserUid = uid, members = members, teams = teams)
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

            combine(publishedSnapshotsFlow, teamLiveFlow) { rawSnapshots, liveByUid ->
                val withRawSnaps = baseSession.copy(publishedSnapshots = rawSnapshots)
                val visibleSnaps = if (me?.role == PlayerRole.ONI) {
                    filterVisiblePublishedSnapshotsForOni(withRawSnaps)
                } else {
                    rawSnapshots
                }
                val withSnaps = withRawSnaps.copy(publishedSnapshots = visibleSnaps)
                val refreshedNextPublish = computeNextPublishAtMillis(withSnaps, uid)
                val updatedParticipants = if (liveByUid.isEmpty() || myTeamId.isNullOrBlank()) {
                    withSnaps.participants
                } else {
                    withSnaps.participants.map { p ->
                        val live = liveByUid[p.id]
                        if (p.teamId == myTeamId &&
                            live != null &&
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

            val batch = db.batch()
            batch.update(
                db.document(path),
                mapOf(
                    "gameName" to title.trim().ifBlank { gameDto.gameName }.take(80),
                    "areaLabel" to areaLabel.trim().ifBlank { gameDto.areaLabel }.take(100),
                    "startAt" to Timestamp(Date(startTimeMillis)),
                    "endAt" to Timestamp(Date(endTimeMillis)),
                    "maxPlayers" to safeMax,
                    "oniCount" to safeOni,
                    "runnerCount" to safeRunner,
                    "teamFormationMode" to teamFormationMode.name,
                    "autoOniTeamCount" to safeAutoOni,
                    "autoRunnerTeamCount" to safeAutoRunner,
                    "roleAssignmentMode" to roleAssignmentMode.name,
                    "rules" to rules.toFirestoreMap(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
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

    override suspend fun reportMissionComplete(gameId: String, missionId: String, proofPhotoUri: String?): Result<GameSession> =
        Result.failure(IllegalStateException("オンラインモードではミッション達成のサーバー確定は現在未対応です。"))

    override suspend fun issueNextMission(gameId: String): Result<GameSession> =
        Result.failure(IllegalStateException("オンラインモードではミッション発行は現在未対応です。"))

    override suspend fun useReward(gameId: String, rewardId: String): Result<GameSession> =
        Result.failure(IllegalStateException("オンラインモードでは報酬使用のサーバー確定は現在未対応です。"))

    override suspend fun requestCaptureTeam(gameId: String, teamId: String): Result<GameSession> {
        val uid = requireAuthenticatedUid().getOrElse { return Result.failure(it) }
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
                if (CaptureRequestStatus.fromRaw(teamDto.captureRequestStatus) == CaptureRequestStatus.PENDING) {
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
                    throw IllegalStateException("確保の確定は対象の逃走者チームの操作でのみ行えます。")
                }
                if (uid !in teamDto.memberUids) {
                    throw IllegalStateException("自チーム宛の確保確認のみ確定できます。")
                }
                if (parseRoleRaw(teamDto.role) != PlayerRole.RUNNER) {
                    throw IllegalStateException("有効な逃走者チームではありません。")
                }
                // 通信再送等による同一ユーザーの二重確認はべき等に成功扱い、他メンバー確定済み・終了済みは拒否
                if (teamDto.status == "CAPTURED" || eventExists) {
                    if (teamDto.capturedConfirmedByUid == uid) {
                        return@runTransaction false
                    }
                    throw IllegalStateException("${teamDto.teamName} は既に確保済みです。")
                }
                if (gameDto.status != RemoteGameStatus.RUNNING.name) {
                    throw IllegalStateException("進行中のゲームのみ確保確認を承認できます。")
                }
                if (CaptureRequestStatus.fromRaw(teamDto.captureRequestStatus) != CaptureRequestStatus.PENDING) {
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
                val nearLabel = TokyoTransitCatalog.nearestAreaLabel(validPoint.latitude, validPoint.longitude)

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

    private suspend fun fetchGameSessionOnce(gameId: String, currentUid: String): Result<GameSession> {
        val gameRef = db.collection("games").document(gameId)
        val gameSnap = gameRef.get().await()
        val gameDto = gameSnap.toObject(GameDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?: return Result.failure(IllegalStateException("ゲームデータが見つかりません。"))
        val memberDocs = gameRef.collection("members").get().await().documents
            .mapNotNull { it.toObject(GameMemberDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
        val teamDocs = gameRef.collection("teams").get().await().documents
            .mapNotNull { it.toObject(GameTeamDto::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }

        val baseSession = gameDto.toDomainSession(
            currentUserUid = currentUid,
            members = memberDocs,
            teams = teamDocs,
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
        val withRaw = baseSession.copy(publishedSnapshots = snapshotDocs)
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
}
