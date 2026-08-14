package com.example.hrv.core

import kotlin.math.*

/** Python版 head_motion.py の移植。 */

private const val JITTER_DEG_GOOD = 0.5
private const val JITTER_DEG_BAD  = 10.0
private const val DRIFT_DEG_GOOD  = 0.3
private const val DRIFT_DEG_BAD   = 8.0

val STABILITY_LABELS = arrayOf("不安定", "やや不安定", "普通", "やや安定", "安定")
private val LEVEL_THRESHOLDS_HM = doubleArrayOf(20.0, 40.0, 60.0, 80.0)

data class HeadMotionResult(
    val valid: Boolean = false,
    val pitchJitterDeg: Double = 0.0,
    val yawJitterDeg: Double = 0.0,
    val rollJitterDeg: Double = 0.0,
    val pitchDriftDeg: Double = 0.0,
    val yawDriftDeg: Double = 0.0,
    val rollDriftDeg: Double = 0.0,
    val stabilityScore: Double = 0.0,
    val stabilityLevel: Int = 0,
    val stabilityLabel: String = "",
    val usedSec: Double = 0.0,
    val nSamples: Int = 0,
    val message: String = "",
)

object HeadMotionAnalyzer {

    /**
     * pose_signal: List<DoubleArray>
     *   各行 = [timestamp, nose_x, nose_y, pitch, yaw, roll, (pose_valid 1.0/0.0)]
     */
    fun compute(signal: List<DoubleArray>): HeadMotionResult {
        val (ts, ang) = extract(signal)
        if (ts.size < 4) return HeadMotionResult(message = "頭部姿勢のサンプルが不足しています。")

        val usedSec = ts.last() - ts.first()
        if (usedSec < Config.HEAD_MOTION_MIN_SEC)
            return HeadMotionResult(usedSec = usedSec,
                message = "計測時間が不足しています（%.1f秒）。".format(usedSec))

        // このPnPモデルは軸によって「正面」が0°付近か180°付近かが異なる(モデル座標系の
        // +Z軸をカメラに正対させるには軸によって real な180°回転が必要になるため。
        // VitalsFusion実機検証でyaw/rollの一方が180°近辺で安定することを確認済み)。
        // どちらが該当するかを決め打ちすると別の軸を壊しかねないため、各軸ごとに実測の
        // 円周平均を求めてそこからの偏差に畳む(circular mean。wrapが起きない通常のケースでは
        // 定数シフトにしかならずstd()/trendDrift()の結果は変わらないので安全)。
        val pitch = foldToCircularMean(DoubleArray(ang.size) { ang[it][0] })
        val yaw   = foldToCircularMean(DoubleArray(ang.size) { ang[it][1] })
        val roll  = foldToCircularMean(DoubleArray(ang.size) { ang[it][2] })

        val pj = pitch.std(); val yj = yaw.std(); val rj = roll.std()
        val pd = trendDrift(pitch); val yd = trendDrift(yaw); val rd = trendDrift(roll)

        // pitchはこの6点solvePnPモデル(ノーズ先端・顎・目尻・口角がほぼ同一平面)では
        // 平面退化により静止した被写体でもSDが100°を超えるほど数値的に不安定
        // (VitalsFusion実機検証で確認済み、foldToNeutral後も収束しない)。
        // スコアにはyaw/rollのみを使い、pitchは参考値として結果に残すだけにする。
        val jitterScore = (scoreFromDeg(yj, JITTER_DEG_GOOD, JITTER_DEG_BAD) +
                scoreFromDeg(rj, JITTER_DEG_GOOD, JITTER_DEG_BAD)) / 2.0
        val driftScore  = (scoreFromDeg(yd, DRIFT_DEG_GOOD, DRIFT_DEG_BAD) +
                scoreFromDeg(rd, DRIFT_DEG_GOOD, DRIFT_DEG_BAD)) / 2.0

        val score = min(jitterScore, driftScore)
        val roundedScore = (score * 10.0).toLong() / 10.0
        val level = levelIndex(score)

        return HeadMotionResult(
            valid = true,
            pitchJitterDeg = pj, yawJitterDeg = yj, rollJitterDeg = rj,
            pitchDriftDeg  = pd, yawDriftDeg  = yd, rollDriftDeg  = rd,
            stabilityScore = roundedScore, stabilityLevel = level,
            stabilityLabel = STABILITY_LABELS[level],
            usedSec = usedSec, nSamples = ts.size,
        )
    }

    private fun scoreFromDeg(value: Double, good: Double, bad: Double): Double {
        if (bad <= good) return 100.0
        val pct = (bad - abs(value)) / (bad - good)
        return max(0.0, min(100.0, pct * 100.0))
    }

    /**
     * 角度配列を「自身の円周平均」からの偏差(-180°〜+180°)に畳む。
     * ±180°境界をまたいで揺れる角度(例: +179°と-179°が交互に来る)をそのまま
     * 平均・標準偏差・前後半差分に渡すと、実際にはごく僅かな揺れなのに約360°の
     * ジャンプとして計算されノイズが暴走する。円周平均を基準に取ることで、
     * 正面(neutral)が0°付近の軸・180°付近の軸のどちらでも境界の位置を仮定せずに
     * 正しく畳める(通常のwrapが起きないケースでは定数シフトと等価なので
     * std()/trendDrift()の結果は変えない)。
     */
    private fun foldToCircularMean(values: DoubleArray): DoubleArray {
        if (values.isEmpty()) return values
        var sumSin = 0.0
        var sumCos = 0.0
        for (v in values) {
            val r = Math.toRadians(v)
            sumSin += sin(r)
            sumCos += cos(r)
        }
        val meanDeg = Math.toDegrees(atan2(sumSin, sumCos))
        return DoubleArray(values.size) { wrapDeg(values[it] - meanDeg) }
    }

    private fun wrapDeg(deg: Double): Double {
        var d = deg
        while (d > 180.0) d -= 360.0
        while (d < -180.0) d += 360.0
        return d
    }

    private fun trendDrift(values: DoubleArray): Double {
        val n = values.size; val half = n / 2
        if (half < 2) return 0.0
        val backMean = values.drop(half).average()
        val frontMean = values.take(half).average()
        return backMean - frontMean
    }

    private fun levelIndex(score: Double): Int {
        val s = max(0.0, min(100.0, score))
        LEVEL_THRESHOLDS_HM.forEachIndexed { i, thr -> if (s < thr) return i }
        return LEVEL_THRESHOLDS_HM.size
    }

    private fun extract(signal: List<DoubleArray>): Pair<DoubleArray, Array<DoubleArray>> {
        val tsList = mutableListOf<Double>()
        val angList = mutableListOf<DoubleArray>()
        for (row in signal) {
            if (row.size < 6) continue
            val t = row[0]; val pitch = row[3]; val yaw = row[4]; val roll = row[5]
            val poseValid = if (row.size > 6) row[6] != 0.0 else true
            if (!poseValid) continue
            if (!t.isFinite() || !pitch.isFinite() || !yaw.isFinite() || !roll.isFinite()) continue
            tsList.add(t)
            angList.add(doubleArrayOf(pitch, yaw, roll))
        }
        if (tsList.isEmpty()) return Pair(DoubleArray(0), emptyArray())
        val indices = tsList.indices.sortedBy { tsList[it] }
        val ts = DoubleArray(indices.size) { tsList[indices[it]] }
        val ang = Array(indices.size) { angList[indices[it]] }
        val keep = (ts.indices).filter { i -> i == 0 || ts[i] - ts[i - 1] > 1e-6 }
        return Pair(DoubleArray(keep.size) { ts[keep[it]] }, Array(keep.size) { ang[keep[it]] })
    }
}
