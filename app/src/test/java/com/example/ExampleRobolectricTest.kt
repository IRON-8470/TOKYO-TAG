package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.CreateGameDraft
import com.example.domain.model.GameStatus
import com.example.domain.model.PlayerRole
import com.example.domain.model.TeamFormationMode
import com.example.domain.model.WinnerSide
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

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

        // 対象逃走者チーム側で「確保を確認する」を押して初めて確保成立・ゲーム終了となる
        val switched = repo.switchDemoPerspectiveRole(started.id).getOrThrow()
        assertEquals(PlayerRole.RUNNER, switched.currentUser?.role)
        val afterCapture = repo.confirmCaptureTeam(started.id, targetTeam.teamId).getOrThrow()
        val runnersAfter = afterCapture.participants.filter { it.role == PlayerRole.RUNNER }
        assertTrue(runnersAfter.all { it.isCaptured })
        assertEquals(GameStatus.FINISHED, afterCapture.status)
        assertEquals(WinnerSide.ONI, afterCapture.winnerSide)
    }
}
