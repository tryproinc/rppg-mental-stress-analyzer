package com.example.hrv.core

import kotlin.math.sqrt

/**
 * カメラHR推定の窓間安定度(VitalsFusion実機検証: 7/17+7/28の51セッションを交差検証)。
 *
 * `RppgResult.snrDb` は|誤差|との相関が日をまたぐと符号ごと反転する(壊れている: -0.01/-0.58)一方、
 * **12秒窓・2秒ステップでHRを繰り返し算出し、そのばらつき(母標準偏差)を取ると両日で符号一致・
 * 相関+0.56/+0.72(合算+0.64)** を示した。「窓ごとに答えが飛ぶ」不安定さを検出する指標であり、
 * [PulseSnr相当の`RppgResult.pulseSnr`]の「そもそも信号が無い」検出とは独立に効く
 * (どちらか片方だけでは実測で取りこぼしがあった)。
 *
 * 注意: これはHR値そのものを変えない「信頼度ゲート」。アルゴリズムの変更ではないため、
 * 既存のHR/HRV算出結果に影響を与えずに安全に追加できる。
 */
data class HrStabilityResult(
    /** 窓間HRの母標準偏差(bpm)。null = 窓を確保できず算出不能(短時間の計測等)。 */
    val stdBpm: Double? = null,
    val windowHrsBpm: List<Double> = emptyList(),
)

object HrStabilityAnalyzer {
    private const val WINDOW_SEC = 12.0
    private const val STEP_SEC = 2.0
    private const val MIN_WINDOWS = 3
    private const val MIN_RAW_FRAMES_PER_WINDOW = 60

    /**
     * 再測定を促す閾値(bpm)。7/17→7/28方向の交差検証で採用率60%・MAE 10.4→5.3bpmを得た値。
     * データが増えたら見直すこと(較正研究メモリ`project_rppg_calibration_research.md`参照)。
     */
    const val DEFAULT_THRESHOLD_BPM = 10.0

    /**
     * [signal]はHR算出に使ったものと同じ区間(安静フェーズtrim済み)を渡すこと。
     * 各行 = [tSec, r, g, b, roiValid, ...]([RppgProcessor.compute]と同じ形式)。
     */
    fun compute(signal: List<DoubleArray>): HrStabilityResult {
        val valid = signal.filter { it.size > 4 && it[4] != 0.0 }
        if (valid.isEmpty()) return HrStabilityResult()

        val t0 = valid.first()[0]
        val tLast = valid.last()[0]
        val hrs = mutableListOf<Double>()
        var s = t0
        while (s + WINDOW_SEC <= tLast) {
            val windowEnd = s + WINDOW_SEC
            val seg = valid.filter { it[0] >= s && it[0] < windowEnd }
            if (seg.size >= MIN_RAW_FRAMES_PER_WINDOW) {
                val r = RppgProcessor.compute(seg, mode = "hr")
                if (r.valid && r.hrBpm > 0.0) hrs.add(r.hrBpm)
            }
            s += STEP_SEC
        }

        val std = if (hrs.size >= MIN_WINDOWS) {
            val mean = hrs.average()
            sqrt(hrs.sumOf { (it - mean) * (it - mean) } / hrs.size)
        } else {
            null
        }
        return HrStabilityResult(std, hrs)
    }
}
