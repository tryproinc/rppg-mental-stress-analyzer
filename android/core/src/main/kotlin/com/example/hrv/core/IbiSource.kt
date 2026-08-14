package com.example.hrv.core

/** Python版 ibi_source.py の移植。 */
data class IbiReading(
    val valid: Boolean,
    val source: String,
    val hrBpm: Double,
    val hrvRmssdMs: Double,
    val hrvSdnnMs: Double,
    val hrvPnn50Pct: Double,
    val lfHf: Double,
    val ibiMs: List<Double>,
    val snrDb: Double,
    val usedSec: Double,
    val fpsEffective: Double,
    val beatCount: Int,
    val message: String = "",
    /** [RppgResult.pulseSnr]参照。0.0 = 算出不能。 */
    val pulseSnr: Double = 0.0,
)

interface IbiSource {
    val sourceName: String
    fun compute(mode: String = "hr"): IbiReading
}

class CameraRppgSource(private val signal: List<DoubleArray>) : IbiSource {
    override val sourceName = "camera_rppg"

    override fun compute(mode: String): IbiReading {
        val r = RppgProcessor.compute(signal, mode)
        return IbiReading(
            valid = r.valid, source = sourceName,
            hrBpm = r.hrBpm, hrvRmssdMs = r.hrvRmssdMs,
            hrvSdnnMs = r.hrvSdnnMs, hrvPnn50Pct = r.hrvPnn50Pct,
            lfHf = r.lfHf, ibiMs = r.ibiMs,
            snrDb = r.snrDb, usedSec = r.usedSec,
            fpsEffective = r.fpsEffective, beatCount = r.beatCount,
            message = r.message, pulseSnr = r.pulseSnr,
        )
    }
}
