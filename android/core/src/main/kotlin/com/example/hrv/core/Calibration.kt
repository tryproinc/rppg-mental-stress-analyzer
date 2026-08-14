package com.example.hrv.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Python版 calibration.py の移植。 */

data class Baseline(
    val rmssdMeanMs: Double,
    val rmssdStdMs: Double,
    val lfHfMean: Double,
    val lfHfStd: Double,
    val hrMeanBpm: Double,
    val hrStdBpm: Double,
)

val POPULATION_BASELINE = Baseline(
    rmssdMeanMs = Config.POPULATION_RMSSD_MEAN_MS,
    rmssdStdMs  = Config.POPULATION_RMSSD_STD_MS,
    lfHfMean    = Config.POPULATION_LF_HF_MEAN,
    lfHfStd     = Config.POPULATION_LF_HF_STD,
    hrMeanBpm   = Config.POPULATION_HR_MEAN_BPM,
    hrStdBpm    = Config.POPULATION_HR_STD_BPM,
)

data class CalibrationStatus(
    val level: Int,
    val label: String,
    val detail: String,
    val normalHistoryCount: Int,
    val minHistoryForBlend: Int,
)

/** history は Map<String,Any?> のリスト。"label" / "rmssd_ms" / "lf_hf" / "hr_bpm" を使う。 */
fun calibrationStatus(isGuest: Boolean, history: List<Map<String, Any?>>): CalibrationStatus {
    val normalCount = if (isGuest) 0 else history.count { it["label"] == "normal" }
    return when {
        isGuest -> CalibrationStatus(0, "未取得", "ゲスト測定のためCal基準は使用しません",
            normalCount, Config.MIN_HISTORY_FOR_BLEND)
        normalCount == 0 -> CalibrationStatus(1, "セッション内Cal",
            "個人履歴がまだ無いため一般集団基準を使用しています",
            normalCount, Config.MIN_HISTORY_FOR_BLEND)
        normalCount < Config.MIN_HISTORY_FOR_BLEND -> CalibrationStatus(2, "ID履歴蓄積中",
            "ID別履歴を蓄積中です", normalCount, Config.MIN_HISTORY_FOR_BLEND)
        else -> CalibrationStatus(3, "ID別Cal有効",
            "ID別履歴を判定基準に反映しています", normalCount, Config.MIN_HISTORY_FOR_BLEND)
    }
}

fun personalBaselineFromHistory(history: List<Map<String, Any?>>): Baseline? {
    val normals = history.filter { it["label"] == "normal" }
        .takeLast(Config.MAX_HISTORY_FOR_BASELINE)
    if (normals.isEmpty()) return null
    fun doubles(key: String) = DoubleArray(normals.size) {
        (normals[it][key] as? Number)?.toDouble() ?: 0.0
    }
    val rmssd = doubles("rmssd_ms")
    val lfHf  = doubles("lf_hf")
    val hr    = doubles("hr_bpm")
    fun DoubleArray.mean() = average()
    fun DoubleArray.stdPop(): Double {
        val m = mean(); return sqrt(sumOf { (it - m) * (it - m) } / size)
    }
    return Baseline(
        rmssdMeanMs = rmssd.mean(),
        rmssdStdMs  = max(rmssd.stdPop(), Config.PERSONAL_RMSSD_STD_FLOOR_MS),
        lfHfMean    = lfHf.mean(),
        lfHfStd     = max(lfHf.stdPop(), Config.PERSONAL_LF_HF_STD_FLOOR),
        hrMeanBpm   = hr.mean(),
        hrStdBpm    = max(hr.stdPop(), 3.0),
    )
}

fun effectiveBaseline(isGuest: Boolean, history: List<Map<String, Any?>>):
        Pair<Baseline, CalibrationStatus> {
    val status = calibrationStatus(isGuest, history)
    if (status.level <= 1) return Pair(POPULATION_BASELINE, status)
    val personal = personalBaselineFromHistory(history) ?: return Pair(POPULATION_BASELINE, status)
    return Pair(personal, status)
}

private fun zscore(value: Double, mean: Double, std: Double): Double {
    if (std <= 1e-9) return 0.0
    return min(5.0, max(-5.0, (value - mean) / std))
}

data class ZScores(val rmssdZ: Double, val lfHfZ: Double, val hrZ: Double)

fun computeZscores(reading: IbiReading, baseline: Baseline): ZScores = ZScores(
    rmssdZ = zscore(reading.hrvRmssdMs, baseline.rmssdMeanMs, baseline.rmssdStdMs),
    lfHfZ  = zscore(reading.lfHf,       baseline.lfHfMean,    baseline.lfHfStd),
    hrZ    = zscore(reading.hrBpm,       baseline.hrMeanBpm,   baseline.hrStdBpm),
)
