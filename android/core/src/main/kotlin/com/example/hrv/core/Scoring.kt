package com.example.hrv.core

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/** Python版 scoring.py の移植。 */

private const val RESULT_Z_SCALE = 15.0
private const val RESULT_RMSSD_WEIGHT = 0.5
private const val RESULT_LF_HF_WEIGHT = 0.5

// pulseSnr(RppgResult参照)を0-1の連続比に写像するアンカー。VitalsFusion実機187セッションの
// 実測中央値(失敗群112 / 成功群506)を丸めた値を使う。境界の250はここでは使わない
// (連続スコア用の緩いアンカーと、下のハードキャップ用の厳密な閾値は役割が異なる)。
private val RELIABILITY_PULSE_SNR_RANGE = Pair(125.0, 500.0)
private const val RELIABILITY_FPS_TARGET = 20.0
private const val RELIABILITY_HRV_BEAT_TARGET = 20
private const val RELIABILITY_STABILITY_WEIGHT = 0.15

/**
 * 「高信頼」と誤判定してはいけない、の安全弁(VitalsFusion実機187セッションで検証)。
 * 窓間HRばらつき(win_std)と脈波S/N(pulseSnr)は独立に効く別々の失敗検出器で、
 * `win_std<=10 かつ pulseSnr>=250` のときだけ「高信頼判定なのに誤差10bpm超」が
 * 0%(0/23件)になる。どちらか一方でも基準を割ったら、下の重み付き連続スコアの値に
 * かかわらずスコア上限を[gateCap]で制限する(「信頼度低」〜「参考値」未満の帯に
 * 必ず落とす。「高信頼」への誤判定を無くすための安全弁)。
 */
const val RELIABILITY_HR_STD_GATE_BPM = HrStabilityAnalyzer.DEFAULT_THRESHOLD_BPM
const val RELIABILITY_PULSE_SNR_GATE = 250.0

/** ゲート超過が軽微な場合のスコア上限(「参考値」未満、「参考値(良)」「良好」には届かない)。 */
private const val RELIABILITY_GATE_CAP_MILD = 39.0

/** ゲート超過が閾値の2倍以上など重度な場合のスコア上限(従来の一律キャップ相当)。 */
private const val RELIABILITY_GATE_CAP_SEVERE = 19.0

/**
 * 閾値超過の程度(0=ちょうど閾値、1以上=閾値の2倍相当以上ずれている)に応じて
 * スコア上限を[RELIABILITY_GATE_CAP_MILD]〜[RELIABILITY_GATE_CAP_SEVERE]の範囲で
 * 連続的に下げる。
 *
 * 旧実装は超過の程度によらず一律19点に落としていたが、「閾値をわずかに超えただけ」の
 * セッションと「大きく外れている」セッションを区別できず、被験者へのフィードバックとして
 * 情報量が少なすぎた。かといって上限を緩めすぎると「高信頼と誤判定しない」という
 * 検証済みの安全弁の意味が無くなるため、**軽微な超過でも上限は39点(「参考値」未満)に
 * 留める**ことで安全弁の性質を維持しつつ、超過量に応じた段階を表現する。
 */
private fun gateCap(excessRatio: Double): Double {
    val t = clip(excessRatio, 0.0, 1.0)
    return RELIABILITY_GATE_CAP_MILD - t * (RELIABILITY_GATE_CAP_MILD - RELIABILITY_GATE_CAP_SEVERE)
}

private val LEVEL_THRESHOLDS = doubleArrayOf(20.0, 40.0, 60.0, 80.0)

val RESULT_LABELS = arrayOf("高ストレス", "やや高ストレス", "普通", "やや安定", "安定")
val RELIABILITY_LABELS = arrayOf("信頼度低", "参考値(低)", "参考値", "参考値(良)", "良好")

data class ScoreResult(val score: Double, val level: Int, val label: String)

private fun clip(v: Double, lo: Double, hi: Double) = max(lo, min(hi, v))

private fun levelIndex(score: Double): Int {
    val s = clip(score, 0.0, 100.0)
    LEVEL_THRESHOLDS.forEachIndexed { i, thr -> if (s < thr) return i }
    return LEVEL_THRESHOLDS.size
}

fun resultScore(rmssdZ: Double, lfHfZ: Double): ScoreResult {
    val stressZ = RESULT_RMSSD_WEIGHT * (-rmssdZ) + RESULT_LF_HF_WEIGHT * lfHfZ
    val score = clip(50.0 - stressZ * RESULT_Z_SCALE, 0.0, 100.0)
    val level = levelIndex(score)
    return ScoreResult(score = (score * 10.0).toLong() / 10.0, level = level, label = RESULT_LABELS[level])
}

/**
 * @param hrStdBpm 窓間HRばらつき([HrStabilityAnalyzer.compute]の`stdBpm`)。
 *   null/未算出は「ゲート対象外」として扱う(過去データ・短時間計測との後方互換のため)。
 */
fun reliabilityScore(
    reading: IbiReading,
    mode: String,
    minRequiredSec: Double,
    stabilityScore: Double? = null,
    hrStdBpm: Double? = null,
): ScoreResult {
    val secRatio  = clip(reading.usedSec / max(minRequiredSec, 1e-6), 0.0, 1.0)
    val fpsRatio  = clip(reading.fpsEffective / RELIABILITY_FPS_TARGET, 0.0, 1.0)
    // 既存のsnrDbは実機の日またぎ交差検証で|誤差|との相関の符号が反転する(壊れている)ことが
    // 確認済みのため、連続スコアの入力からは外し、cross-day検証済みのpulseSnrに置き換える。
    val (snrLo, snrHi) = RELIABILITY_PULSE_SNR_RANGE
    val snrRatio  = clip((reading.pulseSnr - snrLo) / (snrHi - snrLo), 0.0, 1.0)

    val baseScore = if (mode == "hrv") {
        val beatRatio = clip(reading.beatCount.toDouble() / RELIABILITY_HRV_BEAT_TARGET, 0.0, 1.0)
        0.25 * secRatio + 0.20 * fpsRatio + 0.35 * snrRatio + 0.20 * beatRatio
    } else {
        0.30 * secRatio + 0.25 * fpsRatio + 0.45 * snrRatio
    }

    var score = if (stabilityScore == null) {
        100.0 * baseScore
    } else {
        val stabRatio = clip(stabilityScore / 100.0, 0.0, 1.0)
        val remaining = 1.0 - RELIABILITY_STABILITY_WEIGHT
        100.0 * (remaining * baseScore + RELIABILITY_STABILITY_WEIGHT * stabRatio)
    }

    // 安全弁: win_std/pulseSnrのどちらかがゲートを割ったら、超過量に応じてスコア上限を
    // 連続的に下げる(「高信頼」の誤判定を無くしつつ、軽微な超過と重度な超過を区別する)。
    // 心拍未検出(!reading.valid)は程度を測りようがないため、従来通り一律19点に落とす。
    val stdExcess = if (hrStdBpm != null && hrStdBpm > RELIABILITY_HR_STD_GATE_BPM) {
        (hrStdBpm - RELIABILITY_HR_STD_GATE_BPM) / RELIABILITY_HR_STD_GATE_BPM
    } else {
        null
    }
    val snrShortfall = if (reading.pulseSnr > 0.0 && reading.pulseSnr < RELIABILITY_PULSE_SNR_GATE) {
        (RELIABILITY_PULSE_SNR_GATE - reading.pulseSnr) / RELIABILITY_PULSE_SNR_GATE
    } else {
        null
    }
    val worstGateExcess = listOfNotNull(stdExcess, snrShortfall).maxOrNull()
    if (!reading.valid) {
        score = min(score, 19.0)
    } else if (worstGateExcess != null) {
        score = min(score, gateCap(worstGateExcess))
    }
    score = clip(score, 0.0, 100.0)
    val level = levelIndex(score)
    return ScoreResult(score = (score * 10.0).toLong() / 10.0, level = level,
        label = RELIABILITY_LABELS[level])
}
