package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.CaptureRequestStatus
import com.example.domain.model.CreateGameDraft
import com.example.domain.model.GameEventType
import com.example.domain.model.GameStatus
import com.example.domain.model.PlayerRole
import com.example.domain.model.TeamFormationMode
import com.example.domain.model.WinnerSide
import com.example.domain.model.victoryMessage
import com.example.ui.screens.game.ActiveGameScreen
import com.example.ui.screens.game.ActiveGameViewModel
import com.example.ui.theme.TokyoTagTheme
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `read app_name string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("TOKYO TAG", appName)
    }

    @Test
    fun `team capture captures all team members and ends only when all runner teams are captured`() = runTest {
        val app = ApplicationProvider.getApplicationContext<TokyoTagApp>()
        val repo = app.container.demoGameRepository

        val created = repo.createGame(
            draft = CreateGameDraft(
                title = "チーム捕獲テスト",
                maxPlayers = 4,
                teamFormationMode = TeamFormationMode.AUTO,
                autoOniTeamCount = 1,
                autoRunnerTeamCount = 1,
            ),
            hostName = "ホスト鬼",
        ).getOrThrow()
        assertEquals(GameStatus.WAITING, created.status)

        // デモロビーの自動ランダム編成を実行
        repo.randomizeTeams(created.id, oniTeamCount = 1, runnerTeamCount = 1).getOrThrow()

        val started = repo.startGameFromLobby(created.id).getOrThrow()
        assertEquals(GameStatus.ACTIVE, started.status)
        assertEquals(1, started.activeRunnerTeams.size)
        assertTrue(started.activeRunners.isNotEmpty())

        // オフライン時の報酬使用は拒否され、回数は減らない
        val activeDemo = repo.activeGame.value!!
        val reward = activeDemo.earnedRewards.firstOrNull()
        if (reward != null) {
            repo.setSimulatedOffline(true)
            val errRes = repo.useReward(activeDemo.id, reward.id)
            assertTrue(errRes.isFailure)
            assertEquals(reward.remainingUses, repo.activeGame.value?.earnedRewards?.first { it.id == reward.id }?.remainingUses)
            repo.setSimulatedOffline(false)
        }

        // 鬼が確保確認を送信しても即座には確保されない（PENDING 扱い）
        val targetTeam = started.activeRunnerTeams.first()
        val afterRequest = repo.requestCaptureTeam(started.id, targetTeam.teamId).getOrThrow()
        assertEquals(GameStatus.ACTIVE, afterRequest.status)
        assertTrue(afterRequest.teams.first { it.teamId == targetTeam.teamId }.hasPendingCaptureRequest)
        assertTrue(afterRequest.participants.filter { it.role == PlayerRole.RUNNER }.none { it.isCaptured })

        // 逃走者が「確保を拒否する」を押すと REJECTED になり、ゲームは継続し再依頼できる
        val switchedToRunner = repo.switchDemoPerspectiveRole(started.id).getOrThrow()
        assertEquals(PlayerRole.RUNNER, switchedToRunner.currentUser?.role)
        val afterReject = repo.rejectCaptureTeam(started.id, targetTeam.teamId).getOrThrow()
        assertEquals(GameStatus.ACTIVE, afterReject.status)
        val rejectedTeam = afterReject.teams.first { it.teamId == targetTeam.teamId }
        assertEquals(CaptureRequestStatus.REJECTED, rejectedTeam.captureRequestStatus)
        assertFalse(rejectedTeam.isCaptured)
        assertTrue(afterReject.events.any { it.type == GameEventType.CAPTURE_REJECTED })

        // 鬼視点に戻し、拒否後に再依頼できる（二重依頼時は拒否される）
        repo.switchDemoPerspectiveRole(started.id).getOrThrow()
        val afterReRequest = repo.requestCaptureTeam(started.id, targetTeam.teamId).getOrThrow()
        assertTrue(afterReRequest.teams.first { it.teamId == targetTeam.teamId }.hasPendingCaptureRequest)
        val duplicateReq = repo.requestCaptureTeam(started.id, targetTeam.teamId)
        assertTrue(duplicateReq.isFailure)

        // 逃走者側で「確保を承認する」を押して初めて確保成立・ゲーム終了（鬼の勝利）となる
        repo.switchDemoPerspectiveRole(started.id).getOrThrow()
        val afterCapture = repo.confirmCaptureTeam(started.id, targetTeam.teamId).getOrThrow()
        val runnersAfter = afterCapture.participants.filter { it.role == PlayerRole.RUNNER }
        assertTrue(runnersAfter.all { it.isCaptured })
        assertEquals(GameStatus.FINISHED, afterCapture.status)
        assertEquals(WinnerSide.ONI, afterCapture.winnerSide)
        assertEquals("鬼の勝利", afterCapture.victoryMessage())

        // 終了後の確保依頼は拒否される
        assertTrue(repo.requestCaptureTeam(started.id, targetTeam.teamId).isFailure)
    }

    @Test
    fun `multi-team and solo-team timeout declares all surviving runner teams winners including pending requests`() = runTest {
        val app = ApplicationProvider.getApplicationContext<TokyoTagApp>()
        val repo = app.container.demoGameRepository

        val created = repo.createGame(
            draft = CreateGameDraft(
                title = "複数チーム勝敗テスト",
                maxPlayers = 6,
                teamFormationMode = TeamFormationMode.AUTO,
                autoOniTeamCount = 1,
                autoRunnerTeamCount = 3,
            ),
            hostName = "ホスト鬼",
        ).getOrThrow()
        repo.randomizeTeams(created.id, oniTeamCount = 1, runnerTeamCount = 3).getOrThrow()
        val started = repo.startGameFromLobby(created.id).getOrThrow()
        val runnerTeams = started.activeRunnerTeams
        assertTrue(runnerTeams.size >= 2)

        // 1チーム目は申請中のまま（未確保扱い）、残りのチームも生存
        val pendingTeam = runnerTeams.first()
        repo.requestCaptureTeam(started.id, pendingTeam.teamId).getOrThrow()

        val ended = repo.finishGameByTimeout(started.id).getOrThrow()
        assertEquals(GameStatus.FINISHED, ended.status)
        assertEquals(WinnerSide.RUNNER, ended.winnerSide)
        assertEquals(runnerTeams.map { it.teamId }.toSet(), ended.winningTeamIds.toSet())
        runnerTeams.forEach { team ->
            assertTrue(ended.victoryMessage().contains(team.teamName))
        }
    }

    @Test
    fun `ActiveGameScreen shows full-screen modal for pending capture with approve and reject and auto-hiding popup without close button`() {
        val app = ApplicationProvider.getApplicationContext<TokyoTagApp>()
        val repo = app.container.demoGameRepository
        var gameId = ""
        var targetTeamId = ""
        kotlinx.coroutines.runBlocking {
            val created = repo.createGame(
                draft = CreateGameDraft(
                    title = "UIモーダルテスト",
                    maxPlayers = 4,
                    teamFormationMode = TeamFormationMode.AUTO,
                    autoOniTeamCount = 1,
                    autoRunnerTeamCount = 1,
                ),
                hostName = "ホスト鬼",
            ).getOrThrow()
            repo.randomizeTeams(created.id, oniTeamCount = 1, runnerTeamCount = 1).getOrThrow()
            val started = repo.startGameFromLobby(created.id).getOrThrow()
            gameId = started.id
            targetTeamId = started.activeRunnerTeams.first().teamId
        }

        val viewModel = ActiveGameViewModel(
            gameId = gameId,
            gameRepository = repo,
            locationRepository = app.container.locationRepository,
            preferencesDataStore = app.container.preferencesDataStore,
        )

        composeRule.setContent {
            TokyoTagTheme {
                ActiveGameScreen(
                    viewModel = viewModel,
                    onExitToHome = {},
                    onNavigateToResult = {},
                )
            }
        }

        // 鬼視点で「確保」をタップすると前面ポップアップが表示され、閉じるボタンは存在しない
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("oni_capture_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("oni_capture_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("active_feedback_popup").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("対象チームへの確保確認を送信しました").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("閉じる").fetchSemanticsNodes().size)

        // 逃走者視点へ切り替えると全画面モーダルが表示され、承認・拒否ボタンのみ操作可能
        kotlinx.coroutines.runBlocking {
            repo.switchDemoPerspectiveRole(gameId).getOrThrow()
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("capture_confirmation_modal").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("runner_confirm_capture_button").assertIsDisplayed()
        composeRule.onNodeWithTag("runner_reject_capture_button").assertIsDisplayed()

        // 拒否を押すとモーダルが閉じて未確保のままゲーム継続する
        composeRule.onNodeWithTag("runner_reject_capture_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("capture_confirmation_modal").fetchSemanticsNodes().isEmpty()
        }
        assertEquals(
            CaptureRequestStatus.REJECTED,
            repo.activeGame.value?.teams?.first { it.teamId == targetTeamId }?.captureRequestStatus,
        )
    }
}
