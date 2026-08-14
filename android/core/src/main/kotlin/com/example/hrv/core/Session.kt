package com.example.hrv.core

/** Python版 session.py の計測フロー部分を移植（永続化はappモジュール側）。 */

data class MeasurementConfig(
    val mode: String,          // "simple" / "normal"
    val durationSec: Double,
    val isGuest: Boolean,
    val driverId: String? = null,
    val driverName: String = "",
    val autoExtend: Boolean = true,
    val autoExtendSec: Int = Config.AUTO_EXTEND_SEC_DEFAULT,
    // 測定開始前にホーム画面で入力するVAS自己評価(0-10、初期値5)。事後解析用の付帯情報で
    // あり、測定アルゴリズム自体には一切使わない(結果に混ぜ込まないための意図的な分離)。
    val energyVas: Int = 5,
    val stressVas: Int = 5,
    val alertnessVas: Int = 5,
) {
    val restPhaseSec: Double get() = when (mode) {
        "simple" -> Config.REST_PHASE_SEC_SIMPLE
        else     -> Config.REST_PHASE_SEC_NORMAL
    }
}

data class MeasurementRecord(
    val sessionId: String,
    val driverId: String,
    val isGuest: Boolean,
    val mode: String,
    val usedSec: Double,
    val hrBpm: Double,
    val rmssdMs: Double,
    val sdnnMs: Double,
    val pnn50Pct: Double,
    val lfHf: Double,
    val snrDb: Double,
    val fpsEffective: Double,
    val beatCount: Int,
    val rmssdZ: Double,
    val lfHfZ: Double,
    val hrZ: Double,
    val resultScore: Double,
    val resultLevel: Int,
    val resultLabel: String,
    val reliabilityScore: Double,
    val reliabilityLevel: Int,
    val reliabilityLabel: String,
    val pitchJitterDeg: Double,
    val yawJitterDeg: Double,
    val rollJitterDeg: Double,
    val pitchDriftDeg: Double,
    val yawDriftDeg: Double,
    val rollDriftDeg: Double,
    val stabilityScore: Double,
    val stabilityLevel: Int,
    val stabilityLabel: String,
    /** [RppgResult.pulseSnr]参照。0.0 = 算出不能。 */
    val pulseSnr: Double,
    /** [HrStabilityAnalyzer]の窓間HRばらつき(bpm)。-1.0 = 算出不能(短時間計測等)。 */
    val hrStdBpm: Double,
    val calLevel: Int,
    val calLabel: String,
    val label: String,
    val notes: String,
    /** 測定前のVAS自己評価(0-10)。[MeasurementConfig]参照。 */
    val energyVas: Int,
    val stressVas: Int,
    val alertnessVas: Int,
)

/** signal/pose_signalを受け取り解析済みのMeasurementRecordを返す（DB保存はしない）。 */
fun runMeasurement(
    signal: List<DoubleArray>,
    cfg: MeasurementConfig,
    poseSignal: List<DoubleArray>? = null,
    history: List<Map<String, Any?>> = emptyList(),
    sessionId: String = java.util.UUID.randomUUID().toString().replace("-", ""),
): MeasurementRecord {
    val analyzedSignal = trimRestPhase(signal, cfg.restPhaseSec)
    val reading = CameraRppgSource(analyzedSignal).compute(mode = "hrv")

    val headMotion = if (poseSignal != null)
        HeadMotionAnalyzer.compute(trimRestPhase(poseSignal, cfg.restPhaseSec))
    else HeadMotionResult()

    val driverId = if (cfg.isGuest) "guest_${sessionId.take(12)}" else cfg.driverId!!
    val label = if (cfg.isGuest) "guest" else "normal"

    val (baseline, calStatus) = effectiveBaseline(cfg.isGuest, history)
    val zscores = computeZscores(reading, baseline)
    val rScore  = resultScore(zscores.rmssdZ, zscores.lfHfZ)
    val targetSec = maxOf(cfg.durationSec - cfg.restPhaseSec, Config.RPPG_MIN_SEC)
    val stabForRel = if (headMotion.valid) headMotion.stabilityScore else null
    // 窓間HRばらつき(win_std): reading(=単発compute)とは別に、analyzedSignal全体を
    // 12秒窓でスライドさせて再算出する。HR値そのものには影響しない信頼度ゲート専用の指標。
    val hrStability = HrStabilityAnalyzer.compute(analyzedSignal)
    val relScore = reliabilityScore(reading, mode = "hrv",
        minRequiredSec = targetSec, stabilityScore = stabForRel,
        hrStdBpm = hrStability.stdBpm)

    return MeasurementRecord(
        sessionId = sessionId, driverId = driverId, isGuest = cfg.isGuest,
        mode = cfg.mode, usedSec = reading.usedSec, hrBpm = reading.hrBpm,
        rmssdMs = reading.hrvRmssdMs, sdnnMs = reading.hrvSdnnMs,
        pnn50Pct = reading.hrvPnn50Pct, lfHf = reading.lfHf,
        snrDb = reading.snrDb, fpsEffective = reading.fpsEffective, beatCount = reading.beatCount,
        rmssdZ = zscores.rmssdZ, lfHfZ = zscores.lfHfZ, hrZ = zscores.hrZ,
        resultScore = rScore.score, resultLevel = rScore.level, resultLabel = rScore.label,
        reliabilityScore = relScore.score, reliabilityLevel = relScore.level,
        reliabilityLabel = relScore.label,
        pitchJitterDeg = headMotion.pitchJitterDeg, yawJitterDeg = headMotion.yawJitterDeg,
        rollJitterDeg = headMotion.rollJitterDeg, pitchDriftDeg = headMotion.pitchDriftDeg,
        yawDriftDeg = headMotion.yawDriftDeg, rollDriftDeg = headMotion.rollDriftDeg,
        stabilityScore = headMotion.stabilityScore, stabilityLevel = headMotion.stabilityLevel,
        stabilityLabel = headMotion.stabilityLabel,
        pulseSnr = reading.pulseSnr, hrStdBpm = hrStability.stdBpm ?: -1.0,
        calLevel = calStatus.level, calLabel = calStatus.label,
        label = label, notes = reading.message,
        energyVas = cfg.energyVas, stressVas = cfg.stressVas, alertnessVas = cfg.alertnessVas,
    )
}

/** signal先頭からrestPhaseSec秒を除外する（タイムスタンプ基準）。 */
fun trimRestPhase(signal: List<DoubleArray>, restPhaseSec: Double): List<DoubleArray> {
    if (signal.isEmpty()) return emptyList()
    val t0 = signal.minOf { it[0] }
    val cutoff = t0 + restPhaseSec
    return signal.filter { it[0] >= cutoff }
}
