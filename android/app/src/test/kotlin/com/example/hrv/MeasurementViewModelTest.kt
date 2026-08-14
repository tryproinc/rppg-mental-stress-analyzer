package com.example.hrv

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.hrv.core.MeasurementConfig
import com.example.hrv.data.AppDatabase
import com.example.hrv.data.SessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.PI
import kotlin.math.sin

/**
 * MeasurementViewModel.analyze()のRobolectricテスト。ゲストモードは履歴に保存しない、
 * 通常測定は保存するという分岐(SessionRepository.saveSession呼び出しの有無)を検証する。
 * rPPGアルゴリズム自体の精度はcoreモジュールのGoldenVectorTest等が担当するため、ここでは
 * 合成信号を通して「解析が完走しDone状態になり、ゲスト判定に応じて正しく保存/非保存が
 * 分かれるか」というViewModelの配線を確認する。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MeasurementViewModelTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.deleteDatabase("hrv_stress_monitor.db")
        AppDatabase.resetForTest()
        AppDatabase.createSynchronousForTest(app)
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        AppDatabase.resetForTest()
    }

    /** [com.example.hrv.core.RppgProcessor]が解析できる程度の合成信号(20fps・20秒)。 */
    private fun syntheticSignal(): List<DoubleArray> {
        val fps = 20.0
        val n = (20.0 * fps).toInt()
        var phase = 0.0
        var tPrev = 0.0
        return (0 until n).map { i ->
            val t = i / fps
            val dt = t - tPrev
            tPrev = t
            phase += 2.0 * PI * (72.0 / 60.0) * dt
            val g = 100.0 - 2.0 * sin(phase)
            doubleArrayOf(t, 150.0, g, 120.0, 1.0)
        }
    }

    /** analyze()はviewModelScope.launch内でDispatchers.Default/IOへ実際にホップするため、
     * 仮想時間ではなく現実の完了待ちが必要(タイムアウト付きポーリング)。 */
    private fun awaitDone(vm: MeasurementViewModel, timeoutMs: Long = 5000L): MeasureState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val s = vm.state.value
            if (s is MeasureState.Done || s is MeasureState.Error) return s
            Thread.sleep(20)
        }
        return vm.state.value
    }

    @Test fun ゲスト測定は履歴に保存されない() {
        val vm = MeasurementViewModel(app)
        vm.setConfig(MeasurementConfig(mode = "simple", durationSec = 20.0, isGuest = true))
        vm.analyze(syntheticSignal(), emptyList())

        val finalState = awaitDone(vm)
        assertTrue("解析が完了するはず(実際: $finalState)", finalState is MeasureState.Done)

        val profiles = runBlocking { SessionRepository(AppDatabase.get(app)).getAllProfiles() }
        assertTrue("ゲスト測定はプロフィール・履歴を残さないはず", profiles.isEmpty())
    }

    @Test fun 通常測定は履歴に保存される() {
        val vm = MeasurementViewModel(app)
        vm.setConfig(
            MeasurementConfig(mode = "simple", durationSec = 20.0, isGuest = false, driverId = "2001"),
        )
        vm.analyze(syntheticSignal(), emptyList())

        val finalState = awaitDone(vm)
        assertTrue("解析が完了するはず(実際: $finalState)", finalState is MeasureState.Done)

        val repo = SessionRepository(AppDatabase.get(app))
        val profiles = runBlocking { repo.getAllProfiles() }
        assertEquals(1, profiles.size)
        assertEquals("2001", profiles.first().driverId)

        val sessions = runBlocking { repo.getRecentSessions("2001") }
        assertEquals(1, sessions.size)
    }
}
