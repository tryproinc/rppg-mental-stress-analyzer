package com.example.hrv.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/**
 * pulseSnr / HrStabilityAnalyzer の方向性検証(golden vectorの数値パリティとは別軸)。
 * Python参照との一致ではなく、「良い信号で高く/悪い信号で低くなる」という指標としての
 * 妥当性そのものを合成信号で確認する。信号生成はCHROMがr/g/bの線形結合であることを
 * 利用し、g チャンネルだけを既知周波数で振動させる単純な構成(2026-08のゼロベース検証で
 * 使った既知周波数注入と同じ考え方)。
 */
class ConfidenceMetricsTest {

    private fun syntheticSignal(
        durationSec: Double,
        fps: Double = 30.0,
        noiseAmp: Double = 1.0,
        seed: Long = 42L,
        hrBpmAt: (Double) -> Double,
    ): List<DoubleArray> {
        val n = (durationSec * fps).toInt()
        val rnd = Random(seed)
        val rows = mutableListOf<DoubleArray>()
        var phase = 0.0
        var tPrev = 0.0
        for (i in 0 until n) {
            val t = i / fps
            val dt = t - tPrev
            tPrev = t
            val hz = hrBpmAt(t) / 60.0
            phase += 2.0 * PI * hz * dt
            val g = 100.0 - 2.0 * sin(phase) + noiseAmp * (rnd.nextDouble() - 0.5)
            val r = 150.0 + noiseAmp * (rnd.nextDouble() - 0.5)
            val b = 120.0 + noiseAmp * (rnd.nextDouble() - 0.5)
            rows.add(doubleArrayOf(t, r, g, b, 1.0))
        }
        return rows
    }

    private fun noiseOnlySignal(durationSec: Double, fps: Double = 30.0, seed: Long = 7L): List<DoubleArray> {
        val n = (durationSec * fps).toInt()
        val rnd = Random(seed)
        return (0 until n).map { i ->
            val t = i / fps
            doubleArrayOf(t, 150.0 + 20.0 * rnd.nextDouble(), 100.0 + 20.0 * rnd.nextDouble(),
                120.0 + 20.0 * rnd.nextDouble(), 1.0)
        }
    }

    // ── pulseSnr ────────────────────────────────────────────────────────

    @Test fun pulseSnrHighForCleanPeriodicSignal() {
        val signal = syntheticSignal(durationSec = 40.0) { 72.0 }
        val result = RppgProcessor.compute(signal, mode = "hr")
        assertTrue("72bpmのクリーンな信号はHRを検出できるはず", result.valid)
        assertTrue(
            "クリーンな信号のpulseSnr(${result.pulseSnr})はDEFAULT_THRESHOLD相当を大きく上回るはず",
            result.pulseSnr > 250.0,
        )
    }

    @Test fun pulseSnrLowForNoiseOnlySignal() {
        val signal = noiseOnlySignal(durationSec = 40.0)
        val result = RppgProcessor.compute(signal, mode = "hr")
        // 周期成分が無いノイズだけの信号ではHR自体が検出できないこともあるが、
        // pulseSnrは(HRのvalid/invalidに関わらず)算出できる限り低いはず。
        assertTrue(
            "周期成分の無い信号のpulseSnr(${result.pulseSnr})は低いはず",
            result.pulseSnr in 0.0..50.0,
        )
    }

    @Test fun pulseSnrHigherForCleanThanNoisySignalAtSameAmplitude() {
        // 同じ振幅の脈波成分に対し、ノイズを強く乗せるほどpulseSnrが下がることを確認する
        // (「妨害の強さ」ではなく「信号対ノイズ床比」を測っている、という設計意図の確認)。
        val clean = syntheticSignal(durationSec = 40.0, noiseAmp = 0.2) { 72.0 }
        val noisy = syntheticSignal(durationSec = 40.0, noiseAmp = 15.0) { 72.0 }
        val cleanResult = RppgProcessor.compute(clean, mode = "hr")
        val noisyResult = RppgProcessor.compute(noisy, mode = "hr")
        assertTrue(cleanResult.pulseSnr > noisyResult.pulseSnr)
    }

    // ── HrStabilityAnalyzer (win_std) ───────────────────────────────────

    @Test fun hrStabilityLowForConstantHr() {
        val signal = syntheticSignal(durationSec = 60.0) { 72.0 }
        val result = HrStabilityAnalyzer.compute(signal)
        assertTrue("窓が確保できるはず", result.stdBpm != null)
        assertTrue(
            "HR一定の信号のstdBpm(${result.stdBpm})は小さいはず",
            (result.stdBpm ?: Double.MAX_VALUE) < 3.0,
        )
    }

    @Test fun hrStabilityHighForStepChangeInHr() {
        val signal = syntheticSignal(durationSec = 60.0, noiseAmp = 0.2) { t -> if (t < 30.0) 65.0 else 105.0 }
        val result = HrStabilityAnalyzer.compute(signal)
        assertTrue("窓が確保できるはず", result.stdBpm != null)
        assertTrue(
            "計測途中でHRが65→105に変化する信号のstdBpm(${result.stdBpm})は" +
                "DEFAULT_THRESHOLD_BPM(${HrStabilityAnalyzer.DEFAULT_THRESHOLD_BPM})を超えるはず",
            (result.stdBpm ?: 0.0) > HrStabilityAnalyzer.DEFAULT_THRESHOLD_BPM,
        )
    }
}
