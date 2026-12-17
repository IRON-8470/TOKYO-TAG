const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const HOST_UID = "host_alice_uid";
const RUNNER1_UID = "runner_bob_uid";
const RUNNER2_UID = "runner_carol_uid";
const OUTSIDER_UID = "outsider_dave_uid";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validRulesMap() {
  return {
    publishIntervalMinutes: 15,
    publishMethod: "SNAPSHOT_INTERVAL",
    gpsLoggingEnabled: true,
    gpsUpdateIntervalSeconds: 10,
    stationLimitEnabled: true,
    maxConsecutiveStations: 3,
    tempOverrideAllowed: true,
    maxOverrideUses: 1,
    extraTransitRuleNote: "JR・東京メトロ・都営地下鉄のみ利用可",
    extraTransitRuleEnabled: true,
    visualConfirmationRequired: true,
    preventGpsAutoCapture: true,
    teamBatchCapture: true,
    missionsEnabled: true,
    issueIntervalMinutes: 45,
    maxConcurrentMissions: 2,
    selectionMethod: "NON_REPEATING_CYCLE",
    rewardsEnabled: true,
    rewardDrawMode: "FIXED_PER_MISSION",
  };
}

function validGamePayload(gameId, joinCode, hostUid, memberUids, startOffsetMs = 60000, endOffsetMs = 10860000) {
  const nowMs = Date.now();
  const past = new Date(nowMs - 1000);
  return {
    gameName: "都内リアル鬼ごっこ",
    joinCode,
    status: "LOBBY",
    areaLabel: "東京都区部（JR・メトロ全域）",
    createdByUid: hostUid,
    createdAt: past,
    updatedAt: past,
    startAt: new Date(nowMs + startOffsetMs),
    endAt: new Date(nowMs + endOffsetMs),
    maxPlayers: 4,
    oniCount: 0,
    runnerCount: 0,
    roleAssignmentMode: "RANDOM",
    teamFormationMode: "AUTO",
    autoOniTeamCount: 1,
    autoRunnerTeamCount: 1,
    memberCount: memberUids.length,
    memberUids,
    rules: validRulesMap(),
  };
}

function validMemberPayload(uid, displayName, role, isHost, teamId = null) {
  const past = new Date(Date.now() - 1000);
  const payload = {
    uid,
    displayName,
    role,
    isReady: false,
    isHost,
    gpsConsentGranted: true,
    currentStationName: "東京",
    mapX: 0.72,
    mapY: 0.52,
    latitude: 35.6812,
    longitude: 139.7671,
    routeColorHex: 0xFF00BFA5,
    joinedAt: past,
    updatedAt: past,
  };
  if (teamId) {
    payload.teamId = teamId;
  }
  return payload;
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated requests are denied across all collections", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(HOST_UID).get());
  await assertFails(unauth.collection("games").get());
  await assertFails(unauth.collection("joinCodes").doc("482910").get());
});

test("Users collection: owner only read/write and immutable uid/createdAt", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const bobDb = testEnv.authenticatedContext(RUNNER1_UID).firestore();
  const past = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("users").doc(HOST_UID).set({
      uid: HOST_UID,
      displayName: "Alice",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertFails(bobDb.collection("users").doc(HOST_UID).get());
  await assertFails(bobDb.collection("users").doc(HOST_UID).update({ displayName: "Hacked" }));
});

test("Host creates game with startAt/endAt Timestamps; endAt <= startAt is rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const past = new Date(Date.now() - 1000);

  // Valid future schedule succeeds
  const validBatch = aliceDb.batch();
  validBatch.set(
    aliceDb.collection("games").doc("game_ok"),
    validGamePayload("game_ok", "482910", HOST_UID, [HOST_UID], 600000, 11400000)
  );
  validBatch.set(
    aliceDb.collection("games").doc("game_ok").collection("members").doc(HOST_UID),
    validMemberPayload(HOST_UID, "Alice", "ONI", true)
  );
  validBatch.set(aliceDb.collection("joinCodes").doc("482910"), {
    gameId: "game_ok",
    hostUid: HOST_UID,
    status: "LOBBY",
    maxPlayers: 4,
    memberCount: 1,
    createdAt: past,
    updatedAt: past,
  });
  await assertSucceeds(validBatch.commit());

  // Equal startAt and endAt fails
  const eqBatch = aliceDb.batch();
  eqBatch.set(
    aliceDb.collection("games").doc("game_eq"),
    validGamePayload("game_eq", "111222", HOST_UID, [HOST_UID], 600000, 600000)
  );
  eqBatch.set(
    aliceDb.collection("games").doc("game_eq").collection("members").doc(HOST_UID),
    validMemberPayload(HOST_UID, "Alice", "ONI", true)
  );
  eqBatch.set(aliceDb.collection("joinCodes").doc("111222"), {
    gameId: "game_eq",
    hostUid: HOST_UID,
    status: "LOBBY",
    maxPlayers: 4,
    memberCount: 1,
    createdAt: past,
    updatedAt: past,
  });
  await assertFails(eqBatch.commit());

  // endAt earlier than startAt fails
  const invBatch = aliceDb.batch();
  invBatch.set(
    aliceDb.collection("games").doc("game_inv"),
    validGamePayload("game_inv", "222333", HOST_UID, [HOST_UID], 600000, 300000)
  );
  invBatch.set(
    aliceDb.collection("games").doc("game_inv").collection("members").doc(HOST_UID),
    validMemberPayload(HOST_UID, "Alice", "ONI", true)
  );
  invBatch.set(aliceDb.collection("joinCodes").doc("222333"), {
    gameId: "game_inv",
    hostUid: HOST_UID,
    status: "LOBBY",
    maxPlayers: 4,
    memberCount: 1,
    createdAt: past,
    updatedAt: past,
  });
  await assertFails(invBatch.commit());

  // Legacy rule keys/modes (requireConfirmDialog, STATION_PASS_ONLY) are rejected
  const legacyMethodPayload = validGamePayload("game_legacy1", "333444", HOST_UID, [HOST_UID], 600000, 11400000);
  legacyMethodPayload.rules.publishMethod = "STATION_PASS_ONLY";
  const legacyMethodBatch = aliceDb.batch();
  legacyMethodBatch.set(aliceDb.collection("games").doc("game_legacy1"), legacyMethodPayload);
  legacyMethodBatch.set(
    aliceDb.collection("games").doc("game_legacy1").collection("members").doc(HOST_UID),
    validMemberPayload(HOST_UID, "Alice", "ONI", true)
  );
  legacyMethodBatch.set(aliceDb.collection("joinCodes").doc("333444"), {
    gameId: "game_legacy1",
    hostUid: HOST_UID,
    status: "LOBBY",
    maxPlayers: 4,
    memberCount: 1,
    createdAt: past,
    updatedAt: past,
  });
  await assertFails(legacyMethodBatch.commit());

  const legacyDialogPayload = validGamePayload("game_legacy2", "444555", HOST_UID, [HOST_UID], 600000, 11400000);
  legacyDialogPayload.rules.requireConfirmDialog = true;
  const legacyDialogBatch = aliceDb.batch();
  legacyDialogBatch.set(aliceDb.collection("games").doc("game_legacy2"), legacyDialogPayload);
  legacyDialogBatch.set(
    aliceDb.collection("games").doc("game_legacy2").collection("members").doc(HOST_UID),
    validMemberPayload(HOST_UID, "Alice", "ONI", true)
  );
  legacyDialogBatch.set(aliceDb.collection("joinCodes").doc("444555"), {
    gameId: "game_legacy2",
    hostUid: HOST_UID,
    status: "LOBBY",
    maxPlayers: 4,
    memberCount: 1,
    createdAt: past,
    updatedAt: past,
  });
  await assertFails(legacyDialogBatch.commit());
});

test("Free Oni/Runner teams, host isReady reset, and RUNNING lock work properly", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const past = new Date(Date.now() - 1000);
    await db.collection("games").doc("game_teams").set({
      ...validGamePayload("game_teams", "654321", HOST_UID, [HOST_UID, RUNNER1_UID, RUNNER2_UID]),
      oniCount: 1,
      runnerCount: 2,
    });
    await db.collection("games").doc("game_teams").collection("members").doc(HOST_UID)
      .set(validMemberPayload(HOST_UID, "Alice", "ONI", true));
    await db.collection("games").doc("game_teams").collection("members").doc(RUNNER1_UID)
      .set(validMemberPayload(RUNNER1_UID, "Bob", "RUNNER", false));
    await db.collection("games").doc("game_teams").collection("members").doc(RUNNER2_UID)
      .set(validMemberPayload(RUNNER2_UID, "Carol", "RUNNER", false));
    await db.collection("joinCodes").doc("654321").set({
      gameId: "game_teams",
      hostUid: HOST_UID,
      status: "LOBBY",
      maxPlayers: 4,
      memberCount: 3,
      createdAt: past,
      updatedAt: past,
    });
  });

  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const bobDb = testEnv.authenticatedContext(RUNNER1_UID).firestore();
  const now = new Date(Date.now() - 500);

  // Host can create BOTH ONI and RUNNER teams with custom sizes (including 1-person solo)
  await assertSucceeds(
    aliceDb.collection("games").doc("game_teams").collection("teams").doc("team_oni_1").set({
      teamId: "team_oni_1",
      gameId: "game_teams",
      teamName: "鬼チーム1",
      role: "ONI",
      memberUids: [HOST_UID],
      status: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("games").doc("game_teams").collection("teams").doc("team_runner_1").set({
      teamId: "team_runner_1",
      gameId: "game_teams",
      teamName: "逃走者チーム1",
      role: "RUNNER",
      memberUids: [RUNNER1_UID, RUNNER2_UID],
      status: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Non-host cannot create teams
  await assertFails(
    bobDb.collection("games").doc("game_teams").collection("teams").doc("team_hack").set({
      teamId: "team_hack",
      gameId: "game_teams",
      teamName: "不正チーム",
      role: "RUNNER",
      memberUids: [RUNNER1_UID],
      status: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Host can update member role/teamId AND reset isReady in LOBBY
  await assertSucceeds(
    aliceDb.collection("games").doc("game_teams").collection("members").doc(RUNNER1_UID).update({
      role: "RUNNER",
      teamId: "team_runner_1",
      isReady: false,
      updatedAt: now,
    })
  );

  // Host starts game preserving startAt/endAt
  await assertSucceeds(
    aliceDb.collection("games").doc("game_teams").update({
      status: "RUNNING",
      actualStartedAt: now,
      oniCount: 1,
      runnerCount: 2,
      updatedAt: now,
    })
  );

  // Once RUNNING, team edits are locked
  await assertFails(
    aliceDb.collection("games").doc("game_teams").collection("teams").doc("team_runner_1").update({
      teamName: "開始後変更不可",
      updatedAt: new Date(Date.now() - 100),
    })
  );
});

test("Stage 3 GPS logs: own writes succeed while RUNNING; Oni cannot read Runner gpsLogs mid-game; post-game respects gpsConsentGranted", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const past = new Date(Date.now() - 5000);
    await db.collection("games").doc("game_gps").set({
      ...validGamePayload("game_gps", "777888", HOST_UID, [HOST_UID, RUNNER1_UID, RUNNER2_UID]),
      status: "RUNNING",
      actualStartedAt: past,
      oniCount: 1,
      runnerCount: 2,
    });
    await db.collection("games").doc("game_gps").collection("members").doc(HOST_UID)
      .set(validMemberPayload(HOST_UID, "Alice", "ONI", true, "team_oni_1"));
    await db.collection("games").doc("game_gps").collection("members").doc(RUNNER1_UID)
      .set(validMemberPayload(RUNNER1_UID, "Bob", "RUNNER", false, "team_runner_a"));
    await db.collection("games").doc("game_gps").collection("members").doc(RUNNER2_UID)
      .set(validMemberPayload(RUNNER2_UID, "Carol", "RUNNER", false, "team_runner_b"));
    await db.collection("joinCodes").doc("777888").set({
      gameId: "game_gps",
      hostUid: HOST_UID,
      status: "RUNNING",
      maxPlayers: 4,
      memberCount: 3,
      createdAt: past,
      updatedAt: past,
    });
  });

  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const bobDb = testEnv.authenticatedContext(RUNNER1_UID).firestore();
  const carolDb = testEnv.authenticatedContext(RUNNER2_UID).firestore();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID).firestore();
  const nowMs = Date.now() - 1000;
  const recentTs = () => new Date(Date.now() - 500);

  // Runner writes own consented GPS log
  await assertSucceeds(
    bobDb.collection("games").doc("game_gps").collection("gpsLogs").doc("log_bob_1").set({
      logId: "log_bob_1",
      gameId: "game_gps",
      uid: RUNNER1_UID,
      playerName: "Bob",
      teamId: "team_runner_a",
      role: "RUNNER",
      gpsConsentGranted: true,
      latitude: 35.6812,
      longitude: 139.7671,
      accuracyMeters: 12.0,
      recordedAtMillis: nowMs,
      recordedAt: new Date(nowMs),
      syncedAt: recentTs(),
      isWeakSignal: false,
    })
  );

  // Runner2 writes unconsented GPS log
  await assertSucceeds(
    carolDb.collection("games").doc("game_gps").collection("gpsLogs").doc("log_carol_private").set({
      logId: "log_carol_private",
      gameId: "game_gps",
      uid: RUNNER2_UID,
      playerName: "Carol",
      teamId: "team_runner_b",
      role: "RUNNER",
      gpsConsentGranted: false,
      latitude: 35.6896,
      longitude: 139.7006,
      accuracyMeters: 15.0,
      recordedAtMillis: nowMs,
      recordedAt: new Date(nowMs),
      syncedAt: recentTs(),
      isWeakSignal: false,
    })
  );

  // Cross-user write is denied
  await assertFails(
    bobDb.collection("games").doc("game_gps").collection("gpsLogs").doc("log_spoof").set({
      logId: "log_spoof",
      gameId: "game_gps",
      uid: RUNNER2_UID,
      playerName: "Carol",
      role: "RUNNER",
      gpsConsentGranted: true,
      latitude: 35.6812,
      longitude: 139.7671,
      accuracyMeters: 10.0,
      recordedAtMillis: nowMs,
      recordedAt: new Date(nowMs),
      syncedAt: recentTs(),
      isWeakSignal: false,
    })
  );

  // Mid-game: Bob can list his own logs; Alice (ONI) CANNOT read Bob's gpsLogs; Outsider denied
  await assertSucceeds(
    bobDb.collection("games").doc("game_gps").collection("gpsLogs").where("uid", "==", RUNNER1_UID).get()
  );
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("gpsLogs").doc("log_bob_1").get()
  );
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("gpsLogs").where("gpsConsentGranted", "==", true).get()
  );
  await assertFails(
    outsiderDb.collection("games").doc("game_gps").collection("gpsLogs").doc("log_bob_1").get()
  );

  // Seed teams for game_gps (Bob in team_runner_a ACTIVE, Carol in team_runner_b ACTIVE)
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const past = new Date(Date.now() - 20 * 60 * 1000);
    await db.collection("games").doc("game_gps").update({
      actualStartedAt: past,
    });
    await db.collection("games").doc("game_gps").collection("teams").doc("team_oni_1").set({
      teamId: "team_oni_1",
      gameId: "game_gps",
      teamName: "鬼チーム",
      role: "ONI",
      memberUids: [HOST_UID],
      status: "ACTIVE",
      createdAt: past,
      updatedAt: past,
    });
    await db.collection("games").doc("game_gps").collection("teams").doc("team_runner_a").set({
      teamId: "team_runner_a",
      gameId: "game_gps",
      teamName: "逃走者チームA",
      role: "RUNNER",
      memberUids: [RUNNER1_UID],
      status: "ACTIVE",
      createdAt: past,
      updatedAt: past,
    });
    await db.collection("games").doc("game_gps").collection("teams").doc("team_runner_b").set({
      teamId: "team_runner_b",
      gameId: "game_gps",
      teamName: "逃走者チームB",
      role: "RUNNER",
      memberUids: [RUNNER2_UID],
      status: "ACTIVE",
      createdAt: past,
      updatedAt: past,
    });
  });

  // Runner publishes own doc /publishedLocations/{uid} after publishIntervalMinutes (15m) -> succeeds
  await assertSucceeds(
    bobDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).set({
      gameId: "game_gps",
      teamId: "team_runner_a",
      teamName: "逃走者チームA",
      uid: RUNNER1_UID,
      displayName: "Bob",
      nearStationName: "東京駅周辺",
      latitude: 35.6812,
      longitude: 139.7671,
      accuracyMeters: 12.0,
      fixRecordedAt: new Date(nowMs),
      publishedAt: recentTs(),
      isDelayedFallback: false,
    })
  );

  // Rapid consecutive update before 15m interval is DENIED by Security Rules
  await assertFails(
    bobDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).set({
      gameId: "game_gps",
      teamId: "team_runner_a",
      teamName: "逃走者チームA",
      uid: RUNNER1_UID,
      displayName: "Bob",
      nearStationName: "東京駅周辺",
      latitude: 35.6820,
      longitude: 139.7680,
      accuracyMeters: 10.0,
      fixRecordedAt: new Date(nowMs),
      publishedAt: recentTs(),
      isDelayedFallback: false,
    })
  );

  // Runner CANNOT delete doc to bypass interval check
  await assertFails(
    bobDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).delete()
  );

  // Runner CANNOT read another runner's published location; collection-wide list is DENIED for everyone
  await assertFails(
    carolDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).get()
  );
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("publishedLocations").get()
  );

  // Oni CAN get Bob's doc while team_runner_a is ACTIVE and consent is granted
  await assertSucceeds(
    aliceDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).get()
  );

  // Mid-game consent revocation: Bob turns OFF consent -> Oni is IMMEDIATELY blocked from reading Bob's doc
  await assertSucceeds(
    bobDb.collection("games").doc("game_gps").collection("members").doc(RUNNER1_UID).update({
      gpsConsentGranted: false,
      gpsConsentUpdatedAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).get()
  );

  // Re-consent before a new snapshot is published: Oni STILL CANNOT read pre-reconsent snapshot
  await assertSucceeds(
    bobDb.collection("games").doc("game_gps").collection("members").doc(RUNNER1_UID).update({
      gpsConsentGranted: true,
      gpsConsentUpdatedAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).get()
  );

  // Unconsented runner (Carol with gpsConsentGranted = false) CANNOT publish
  await assertSucceeds(
    carolDb.collection("games").doc("game_gps").collection("members").doc(RUNNER2_UID).update({
      gpsConsentGranted: false,
      gpsConsentUpdatedAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(
    carolDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER2_UID).set({
      gameId: "game_gps",
      teamId: "team_runner_b",
      teamName: "逃走者チームB",
      uid: RUNNER2_UID,
      displayName: "Carol",
      nearStationName: "新宿駅周辺",
      latitude: 35.6896,
      longitude: 139.7006,
      accuracyMeters: 10.0,
      fixRecordedAt: new Date(nowMs),
      publishedAt: recentTs(),
      isDelayedFallback: false,
    })
  );

  // Simulate 15m elapsed since Bob's first publish + reconsent, then Bob publishes new snapshot + lastLocationPublishedAt in batch
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const olderTs = new Date(Date.now() - 16 * 60 * 1000);
    await ctx.firestore().collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).update({
      publishedAt: olderTs,
    });
    await ctx.firestore().collection("games").doc("game_gps").collection("members").doc(RUNNER1_UID).update({
      gpsConsentUpdatedAt: new Date(Date.now() - 5 * 60 * 1000),
    });
  });
  const pubBatch = bobDb.batch();
  const postReconsentTs = new Date(Date.now() - 50);
  pubBatch.set(
    bobDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID),
    {
      gameId: "game_gps",
      teamId: "team_runner_a",
      teamName: "逃走者チームA",
      uid: RUNNER1_UID,
      displayName: "Bob",
      nearStationName: "渋谷駅周辺",
      latitude: 35.6580,
      longitude: 139.7016,
      accuracyMeters: 10.0,
      fixRecordedAt: new Date(Date.now() - 1000),
      publishedAt: postReconsentTs,
      isDelayedFallback: false,
    }
  );
  pubBatch.update(
    bobDb.collection("games").doc("game_gps").collection("members").doc(RUNNER1_UID),
    {
      lastLocationPublishedAt: postReconsentTs,
      updatedAt: postReconsentTs,
    }
  );
  await assertSucceeds(pubBatch.commit());
  await assertSucceeds(
    aliceDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).get()
  );

  // Oni CANNOT publish a fake runner doc
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("publishedLocations").doc(HOST_UID).set({
      gameId: "game_gps",
      teamId: "team_oni_1",
      teamName: "鬼",
      uid: HOST_UID,
      displayName: "Alice",
      nearStationName: "東京駅周辺",
      latitude: 35.6812,
      longitude: 139.7671,
      accuracyMeters: 10.0,
      fixRecordedAt: new Date(nowMs),
      publishedAt: recentTs(),
      isDelayedFallback: false,
    })
  );

  // Stale offline GPS fix (> 3 minutes old) is DENIED
  await assertSucceeds(
    carolDb.collection("games").doc("game_gps").collection("members").doc(RUNNER2_UID).update({
      gpsConsentGranted: true,
      gpsConsentUpdatedAt: new Date(Date.now() - 50),
      updatedAt: new Date(Date.now() - 50),
    })
  );
  await assertFails(
    carolDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER2_UID).set({
      gameId: "game_gps",
      teamId: "team_runner_b",
      teamName: "逃走者チームB",
      uid: RUNNER2_UID,
      displayName: "Carol",
      nearStationName: "新宿駅周辺",
      latitude: 35.6896,
      longitude: 139.7006,
      accuracyMeters: 10.0,
      fixRecordedAt: new Date(Date.now() - 10 * 60 * 1000),
      publishedAt: recentTs(),
      isDelayedFallback: false,
    })
  );

  // Delayed subway fallback (isDelayedFallback: true, retained game-scoped older fix) is ALLOWED on schedule
  const fallbackPubTs = new Date(Date.now() - 2000);
  await assertSucceeds(
    carolDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER2_UID).set({
      gameId: "game_gps",
      teamId: "team_runner_b",
      teamName: "逃走者チームB",
      uid: RUNNER2_UID,
      displayName: "Carol",
      nearStationName: "新宿駅周辺",
      latitude: 35.6896,
      longitude: 139.7006,
      accuracyMeters: 18.0,
      fixRecordedAt: new Date(Date.now() - 10 * 60 * 1000),
      publishedAt: fallbackPubTs,
      isDelayedFallback: true,
    })
  );

  // Once Carol exits subway and acquires a fresh fix, she can IMMEDIATELY overwrite the delayed fallback before 15m elapses
  const freshFixTs = new Date(Date.now() - 500);
  const freshPubTs = new Date(Date.now() - 100);
  await assertSucceeds(
    carolDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER2_UID).set({
      gameId: "game_gps",
      teamId: "team_runner_b",
      teamName: "逃走者チームB",
      uid: RUNNER2_UID,
      displayName: "Carol",
      nearStationName: "渋谷駅周辺",
      latitude: 35.6580,
      longitude: 139.7016,
      accuracyMeters: 9.0,
      fixRecordedAt: freshFixTs,
      publishedAt: freshPubTs,
      isDelayedFallback: false,
    })
  );

  // A subsequent immediate update after already returning fresh (isDelayedFallback: false) is still blocked by 15m cooldown
  await assertFails(
    carolDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER2_UID).set({
      gameId: "game_gps",
      teamId: "team_runner_b",
      teamName: "逃走者チームB",
      uid: RUNNER2_UID,
      displayName: "Carol",
      nearStationName: "渋谷駅周辺",
      latitude: 35.6585,
      longitude: 139.7020,
      accuracyMeters: 8.0,
      fixRecordedAt: new Date(Date.now() - 50),
      publishedAt: new Date(Date.now() - 20),
      isDelayedFallback: false,
    })
  );

  // Two-step capture: Oni CANNOT mark team CAPTURED directly, nor finalize capture without runner confirmation
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("teams").doc("team_runner_a").update({
      status: "CAPTURED",
      updatedAt: recentTs(),
    })
  );
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("captureEvents").doc("evt_illegal").set({
      eventId: "evt_illegal",
      gameId: "game_gps",
      teamId: "team_runner_a",
      capturedMemberUids: [RUNNER1_UID],
      capturedAt: recentTs(),
      capturedByUid: HOST_UID,
      confirmedByUid: HOST_UID,
    })
  );
  // Runner CANNOT self-confirm without a PENDING capture request from Oni
  await assertFails(
    bobDb.collection("games").doc("game_gps").collection("teams").doc("team_runner_a").update({
      status: "CAPTURED",
      captureRequestStatus: "CONFIRMED",
      capturedConfirmedByUid: RUNNER1_UID,
      capturedAt: recentTs(),
      updatedAt: recentTs(),
    })
  );

  // Oni sends capture confirmation request (status remains ACTIVE, captureRequestStatus becomes PENDING)
  const reqTs = new Date(Date.now() - 400);
  await assertSucceeds(
    aliceDb.collection("games").doc("game_gps").collection("teams").doc("team_runner_a").update({
      status: "ACTIVE",
      captureRequestStatus: "PENDING",
      captureRequestedByUid: HOST_UID,
      captureRequestedByName: "Alice",
      captureRequestedAt: reqTs,
      updatedAt: reqTs,
    })
  );
  // Duplicate PENDING request is rejected
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("teams").doc("team_runner_a").update({
      status: "ACTIVE",
      captureRequestStatus: "PENDING",
      captureRequestedByUid: HOST_UID,
      captureRequestedByName: "Alice",
      captureRequestedAt: recentTs(),
      updatedAt: recentTs(),
    })
  );
  // While PENDING, team_runner_a is still ACTIVE so Oni can still read Bob's published location
  await assertSucceeds(
    aliceDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).get()
  );

  // Another runner team member (Carol) CANNOT confirm team_runner_a
  await assertFails(
    carolDb.collection("games").doc("game_gps").collection("teams").doc("team_runner_a").update({
      status: "CAPTURED",
      captureRequestStatus: "CONFIRMED",
      capturedConfirmedByUid: RUNNER2_UID,
      capturedAt: recentTs(),
      updatedAt: recentTs(),
    })
  );

  // Target runner (Bob) confirms capture of team_runner_a + writes captureEvents
  const confirmATs = new Date(Date.now() - 250);
  const confirmABatch = bobDb.batch();
  confirmABatch.update(
    bobDb.collection("games").doc("game_gps").collection("teams").doc("team_runner_a"),
    {
      status: "CAPTURED",
      captureRequestStatus: "CONFIRMED",
      capturedConfirmedByUid: RUNNER1_UID,
      capturedAt: confirmATs,
      updatedAt: confirmATs,
    }
  );
  confirmABatch.set(
    bobDb.collection("games").doc("game_gps").collection("captureEvents").doc("evt_team_a"),
    {
      eventId: "evt_team_a",
      gameId: "game_gps",
      teamId: "team_runner_a",
      capturedMemberUids: [RUNNER1_UID],
      capturedAt: confirmATs,
      capturedByUid: HOST_UID,
      confirmedByUid: RUNNER1_UID,
    }
  );
  await assertSucceeds(confirmABatch.commit());

  // Once team_runner_a is CAPTURED, Oni can no longer read Bob's published doc & Bob cannot update teamLiveLocations
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("publishedLocations").doc(RUNNER1_UID).get()
  );
  await assertFails(
    bobDb.collection("games").doc("game_gps").collection("teamLiveLocations").doc(RUNNER1_UID).set({
      uid: RUNNER1_UID,
      gameId: "game_gps",
      displayName: "Bob",
      teamId: "team_runner_a",
      role: "RUNNER",
      latitude: 35.6580,
      longitude: 139.7016,
      accuracyMeters: 10.0,
      recordedAtMillis: Date.now() - 100,
      updatedAt: recentTs(),
    })
  );

  // Team live locations: Alice/Carol denied for Bob's doc
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("teamLiveLocations").doc(RUNNER1_UID).get()
  );
  await assertFails(
    carolDb.collection("games").doc("game_gps").collection("teamLiveLocations").doc(RUNNER1_UID).get()
  );

  // Last active team capture confirmation transitions games & joinCodes to CAPTURED
  await assertSucceeds(
    aliceDb.collection("games").doc("game_gps").collection("teams").doc("team_runner_b").update({
      status: "ACTIVE",
      captureRequestStatus: "PENDING",
      captureRequestedByUid: HOST_UID,
      captureRequestedByName: "Alice",
      captureRequestedAt: new Date(Date.now() - 150),
      updatedAt: new Date(Date.now() - 150),
    })
  );
  const confirmBTs = new Date(Date.now() - 50);
  const confirmBBatch = carolDb.batch();
  confirmBBatch.update(
    carolDb.collection("games").doc("game_gps").collection("teams").doc("team_runner_b"),
    {
      status: "CAPTURED",
      captureRequestStatus: "CONFIRMED",
      capturedConfirmedByUid: RUNNER2_UID,
      capturedAt: confirmBTs,
      updatedAt: confirmBTs,
    }
  );
  confirmBBatch.set(
    carolDb.collection("games").doc("game_gps").collection("captureEvents").doc("evt_team_b"),
    {
      eventId: "evt_team_b",
      gameId: "game_gps",
      teamId: "team_runner_b",
      capturedMemberUids: [RUNNER2_UID],
      capturedAt: confirmBTs,
      capturedByUid: HOST_UID,
      confirmedByUid: RUNNER2_UID,
    }
  );
  confirmBBatch.update(
    carolDb.collection("games").doc("game_gps"),
    {
      status: "CAPTURED",
      winnerSide: "ONI",
      winningTeamIds: [],
      winningTeamNames: [],
      updatedAt: confirmBTs,
    }
  );
  confirmBBatch.update(
    carolDb.collection("joinCodes").doc("777888"),
    {
      status: "CAPTURED",
      updatedAt: confirmBTs,
    }
  );
  await assertSucceeds(confirmBBatch.commit());

  // Post-game (CAPTURED): no further capture requests or confirmations are allowed
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("teams").doc("team_runner_b").update({
      captureRequestStatus: "PENDING",
      captureRequestedByUid: HOST_UID,
      captureRequestedByName: "Alice",
      captureRequestedAt: recentTs(),
      updatedAt: recentTs(),
    })
  );

  // Post-game (CAPTURED): Alice can query consented logs, but STILL cannot read Carol's unconsented log
  await assertSucceeds(
    aliceDb.collection("games").doc("game_gps").collection("gpsLogs").where("gpsConsentGranted", "==", true).get()
  );
  await assertFails(
    aliceDb.collection("games").doc("game_gps").collection("gpsLogs").doc("log_carol_private").get()
  );
});

test("Stage 4 timeout & win/loss rules: non-host TIME_OVER allowed only after endAt; result fields validated; post-end captures denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const now = Date.now();
    const past = new Date(now - 600_000);
    await db.collection("games").doc("game_timeout").set({
      ...validGamePayload("game_timeout", "888999", HOST_UID, [HOST_UID, RUNNER1_UID, RUNNER2_UID], -600_000, 120_000),
      status: "RUNNING",
      actualStartedAt: past,
      oniCount: 1,
      runnerCount: 2,
    });
    await db.collection("games").doc("game_timeout").collection("members").doc(HOST_UID)
      .set(validMemberPayload(HOST_UID, "Alice", "ONI", true, "team_oni"));
    await db.collection("games").doc("game_timeout").collection("members").doc(RUNNER1_UID)
      .set(validMemberPayload(RUNNER1_UID, "Bob", "RUNNER", false, "team_a"));
    await db.collection("games").doc("game_timeout").collection("members").doc(RUNNER2_UID)
      .set(validMemberPayload(RUNNER2_UID, "Carol", "RUNNER", false, "team_b"));
    await db.collection("games").doc("game_timeout").collection("teams").doc("team_oni").set({
      teamId: "team_oni",
      gameId: "game_timeout",
      teamName: "鬼チーム",
      role: "ONI",
      memberUids: [HOST_UID],
      status: "ACTIVE",
      createdAt: past,
      updatedAt: past,
    });
    await db.collection("games").doc("game_timeout").collection("teams").doc("team_a").set({
      teamId: "team_a",
      gameId: "game_timeout",
      teamName: "逃走者チームA",
      role: "RUNNER",
      memberUids: [RUNNER1_UID],
      status: "ACTIVE",
      captureRequestStatus: "NONE",
      createdAt: past,
      updatedAt: past,
    });
    await db.collection("games").doc("game_timeout").collection("teams").doc("team_b").set({
      teamId: "team_b",
      gameId: "game_timeout",
      teamName: "逃走者チームB",
      role: "RUNNER",
      memberUids: [RUNNER2_UID],
      status: "ACTIVE",
      captureRequestStatus: "PENDING",
      captureRequestedByUid: HOST_UID,
      captureRequestedByName: "Alice",
      captureRequestedAt: past,
      createdAt: past,
      updatedAt: past,
    });
    await db.collection("joinCodes").doc("888999").set({
      gameId: "game_timeout",
      hostUid: HOST_UID,
      status: "RUNNING",
      maxPlayers: 4,
      memberCount: 3,
      createdAt: past,
      updatedAt: past,
    });
  });

  const aliceDb = testEnv.authenticatedContext(HOST_UID).firestore();
  const bobDb = testEnv.authenticatedContext(RUNNER1_UID).firestore();
  const carolDb = testEnv.authenticatedContext(RUNNER2_UID).firestore();
  const recentTs = () => new Date(Date.now() - 500);

  // Non-host CANNOT end game as TIME_OVER before endAt
  const earlyTimeoutBatch = bobDb.batch();
  const earlyTs = recentTs();
  earlyTimeoutBatch.update(bobDb.collection("games").doc("game_timeout"), {
    status: "TIME_OVER",
    winnerSide: "RUNNER",
    winningTeamIds: ["team_a", "team_b"],
    winningTeamNames: ["逃走者チームA", "逃走者チームB"],
    updatedAt: earlyTs,
  });
  earlyTimeoutBatch.update(bobDb.collection("joinCodes").doc("888999"), {
    status: "TIME_OVER",
    updatedAt: earlyTs,
  });
  await assertFails(earlyTimeoutBatch.commit());

  // Advance endAt into the past so server time >= endAt
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const now = Date.now();
    await db.collection("games").doc("game_timeout").update({
      startAt: new Date(now - 1_200_000),
      endAt: new Date(now - 5_000),
    });
  });

  // Non-host CANNOT CANCEL game even after endAt
  await assertFails(
    bobDb.collection("games").doc("game_timeout").update({
      status: "CANCELLED",
      winnerSide: "ABORTED",
      winningTeamIds: [],
      winningTeamNames: [],
      updatedAt: recentTs(),
    })
  );

  // Invalid RUNNER victory without surviving team names is DENIED
  await assertFails(
    bobDb.collection("games").doc("game_timeout").update({
      status: "TIME_OVER",
      winnerSide: "RUNNER",
      winningTeamIds: [],
      winningTeamNames: [],
      updatedAt: recentTs(),
    })
  );

  // Non-host member CAN commit TIME_OVER once endAt is reached, preserving PENDING team_b as surviving
  const validTimeoutTs = recentTs();
  const validTimeoutBatch = bobDb.batch();
  validTimeoutBatch.update(bobDb.collection("games").doc("game_timeout"), {
    status: "TIME_OVER",
    winnerSide: "RUNNER",
    winningTeamIds: ["team_a", "team_b"],
    winningTeamNames: ["逃走者チームA", "逃走者チームB"],
    updatedAt: validTimeoutTs,
  });
  validTimeoutBatch.update(bobDb.collection("joinCodes").doc("888999"), {
    status: "TIME_OVER",
    updatedAt: validTimeoutTs,
  });
  await assertSucceeds(validTimeoutBatch.commit());

  // Post-TIME_OVER: Oni cannot send new capture request, and PENDING team_b cannot confirm capture
  await assertFails(
    aliceDb.collection("games").doc("game_timeout").collection("teams").doc("team_a").update({
      captureRequestStatus: "PENDING",
      captureRequestedByUid: HOST_UID,
      captureRequestedByName: "Alice",
      captureRequestedAt: recentTs(),
      updatedAt: recentTs(),
    })
  );
  await assertFails(
    carolDb.collection("games").doc("game_timeout").collection("teams").doc("team_b").update({
      status: "CAPTURED",
      captureRequestStatus: "CONFIRMED",
      capturedConfirmedByUid: RUNNER2_UID,
      capturedAt: recentTs(),
      updatedAt: recentTs(),
    })
  );
});

