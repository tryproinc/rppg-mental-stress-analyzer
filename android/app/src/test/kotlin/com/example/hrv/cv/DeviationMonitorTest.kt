package com.example.hrv.cv

import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LiveCaptureManagerから切り出したDeviationMonitorの単体テスト。
 * Android非依存の純粋なロジックなのでRobolectric不要(素のJUnitで検証できる)。
 * 切り出し前と挙動が変わっていないことの確認が主目的。
 */
class DeviationMonitorTest {

    private val goodAssessment = CaptureQuality.assess(
        foreheadG = 100.0, foreheadValid = true,
        leftCheekG = 100.0, leftCheekValid = true,
        rightCheekG = 100.0, rightCheekValid = true,
        pitchDeg = 0.0, yawDeg = 0.0, rollDeg = 0.0, poseValid = true,
        noseX = 0.5, noseY = 0.5,
        thresholds = CaptureQuality.Thresholds.MONITOR,
    )

    // System.currentTimeMillis()は実機では常に大きな値(エポック以降のms)であり、0にはならない。
    // 0を使うと「lastMonitorTickMs未設定(0L)」の内部センチネルと衝突してしまうため、
    // テストでは現実的な非ゼロの基準時刻から始める。
    private val baseMs = 1_700_000_000_000L

    @Test fun 良好な条件が続く限り中断しない() {
        val monitor = DeviationMonitor(abortSustainMs = 3000L, deviationBudgetMs = 4000L)
        var now = baseMs
        repeat(50) {
            now += 100
            val reason = monitor.check(now, faceDetected = true, monitorAssessment = goodAssessment)
            assertNull(reason)
        }
        assertTrue("逸脱していないはず", !monitor.deviatingNow)
    }

    @Test fun 顔検出が連続して失われるとabortSustainMs後に中断する() {
        val monitor = DeviationMonitor(abortSustainMs = 3000L, deviationBudgetMs = 10000L)
        var now = baseMs
        // 最初のtickは基準時刻を作るだけ(dt=0)
        assertNull(monitor.check(now, faceDetected = true, monitorAssessment = goodAssessment))

        var reason: String? = null
        while (now < baseMs + 5000L) {
            now += 100
            reason = monitor.check(now, faceDetected = false, monitorAssessment = goodAssessment)
            if (reason != null) break
        }
        assertNotNull("顔検出喪失がabortSustainMs継続したら中断理由が返るはず", reason)
        assertTrue(reason!!.contains("顔を検出できなくなりました"))
    }

    @Test fun 短い逸脱を繰り返すと累積予算を超えて中断する() {
        // 連続逸脱がabortSustainMsに届かない程度に、逸脱→回復を繰り返すケース
        // (現場で「2.5秒逸脱→一瞬戻る」を繰り返された場合を模擬)。
        val monitor = DeviationMonitor(abortSustainMs = 3000L, deviationBudgetMs = 1000L)
        var now = baseMs
        assertNull(monitor.check(now, faceDetected = true, monitorAssessment = goodAssessment))

        var reason: String? = null
        var toggle = false
        while (now < baseMs + 5000L && reason == null) {
            now += 200
            toggle = !toggle
            reason = monitor.check(now, faceDetected = toggle, monitorAssessment = goodAssessment)
        }
        assertNotNull("累積逸脱時間がdeviationBudgetMsを超えたら中断理由が返るはず", reason)
        assertTrue(reason!!.contains("累積"))
    }

    @Test fun resetで状態がクリアされる() {
        val monitor = DeviationMonitor(abortSustainMs = 3000L, deviationBudgetMs = 500L)
        var now = baseMs
        assertNull(monitor.check(now, faceDetected = true, monitorAssessment = goodAssessment))
        now += 1000
        monitor.check(now, faceDetected = false, monitorAssessment = goodAssessment)
        assertTrue(monitor.deviationTotalMs > 0)

        monitor.reset()
        assertTrue(monitor.deviationTotalMs == 0L)
        assertTrue(!monitor.deviatingNow)
    }
}
