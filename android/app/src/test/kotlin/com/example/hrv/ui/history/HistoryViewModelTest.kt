package com.example.hrv.ui.history

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.hrv.core.MeasurementRecord
import com.example.hrv.data.AppDatabase
import com.example.hrv.data.SessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * HistoryViewModel(特に今回追加した削除ロジック)のRobolectricテスト。
 * :appにAndroidViewModel/Room等Android依存コードのテストが1件も無かったため追加した
 * (エミュレータ/実機なしでJVM上検証できる)。
 *
 * RobolectricはJVMクラスローダーをテストメソッド間で使い回すことがあり、AppDatabaseの
 * シングルトンが前のテストのDBを握ったままになる(テスト間汚染)ため、各テストの前に
 * [AppDatabase.resetForTest]でリセットしDBファイルも消してから始める。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HistoryViewModelTest {

    private lateinit var app: Application
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.deleteDatabase("hrv_stress_monitor.db")
        AppDatabase.resetForTest()
        // 同期実行DB + Unconfinedディスパッチャの組み合わせで、Room内部の別スレッド完了待ちに
        // よるフレーキーさを避ける(詳細はAppDatabase.createSynchronousForTestのコメント参照)。
        AppDatabase.createSynchronousForTest(app)
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        AppDatabase.resetForTest()
    }

    /** rPPG解析パイプラインは通さず、DBに直接1件保存する(削除ロジックの検証が目的のため)。 */
    private fun seedSession(driverId: String, hrBpm: Double = 70.0) = runBlocking {
        SessionRepository(AppDatabase.get(app)).saveSession(fakeRecord(driverId, hrBpm))
    }

    private fun fakeRecord(driverId: String, hrBpm: Double) = MeasurementRecord(
        sessionId = UUID.randomUUID().toString(), driverId = driverId, isGuest = false,
        mode = "simple", usedSec = 30.0, hrBpm = hrBpm,
        rmssdMs = 40.0, sdnnMs = 50.0, pnn50Pct = 10.0, lfHf = 1.5,
        snrDb = 5.0, fpsEffective = 20.0, beatCount = 20,
        rmssdZ = 0.0, lfHfZ = 0.0, hrZ = 0.0,
        resultScore = 50.0, resultLevel = 2, resultLabel = "普通",
        reliabilityScore = 60.0, reliabilityLevel = 3, reliabilityLabel = "参考値(良)",
        pitchJitterDeg = 0.0, yawJitterDeg = 0.0, rollJitterDeg = 0.0,
        pitchDriftDeg = 0.0, yawDriftDeg = 0.0, rollDriftDeg = 0.0,
        stabilityScore = 80.0, stabilityLevel = 3, stabilityLabel = "安定",
        pulseSnr = 300.0, hrStdBpm = 5.0,
        calLevel = 0, calLabel = "未取得", label = "normal", notes = "",
        energyVas = 3, stressVas = 3, alertnessVas = 3,
    )

    @Test fun 初期化時に最初のプロフィールの記録が読み込まれる() = runTest(dispatcher) {
        seedSession("1001")
        seedSession("1002")

        val vm = HistoryViewModel(app)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, vm.profiles.value.size)
        assertTrue(vm.selectedDriverId.value != null)
        assertEquals(1, vm.sessions.value.size)
    }

    @Test fun `1件削除すると一覧から消えプロフィールは残る`() = runTest(dispatcher) {
        seedSession("1001")
        seedSession("1001")

        val vm = HistoryViewModel(app)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(2, vm.sessions.value.size)

        val target = vm.sessions.value.first().sessionId
        vm.deleteSession(target)
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, vm.sessions.value.size)
        assertTrue(vm.sessions.value.none { it.sessionId == target })
        // プロフィール自体は他に記録が残っているので消えない
        assertEquals(1, vm.profiles.value.size)
    }

    @Test fun 全削除するとプロフィールごと消え別のドライバーに切り替わる() = runTest(dispatcher) {
        seedSession("1001")
        seedSession("1002")

        val vm = HistoryViewModel(app)
        dispatcher.scheduler.advanceUntilIdle()
        val firstDriver = vm.selectedDriverId.value!!

        vm.deleteAllForSelectedDriver()
        dispatcher.scheduler.advanceUntilIdle()

        // 削除したドライバーはプロフィール一覧からも消える
        assertEquals(1, vm.profiles.value.size)
        assertTrue(vm.profiles.value.none { it.driverId == firstDriver })
        // 残っているドライバーに選択が切り替わり、その記録が表示される
        assertTrue(vm.selectedDriverId.value != null)
        assertTrue(vm.selectedDriverId.value != firstDriver)
        assertEquals(1, vm.sessions.value.size)
    }

    @Test fun 最後の1件を全削除すると履歴が空になる() = runTest(dispatcher) {
        seedSession("1001")

        val vm = HistoryViewModel(app)
        dispatcher.scheduler.advanceUntilIdle()

        vm.deleteAllForSelectedDriver()
        dispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.profiles.value.isEmpty())
        assertTrue(vm.sessions.value.isEmpty())
        assertEquals(null, vm.selectedDriverId.value)
    }
}
