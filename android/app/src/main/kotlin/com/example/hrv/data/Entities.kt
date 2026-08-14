package com.example.hrv.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey val driverId: String,
    val name: String = "",
    val createdAt: String,
    val updatedAt: String,
)

@Entity(
    tableName = "sessions",
    indices = [Index(value = ["driverId", "startedAt"])],
)
data class SessionEntity(
    @PrimaryKey val sessionId: String,
    val driverId: String,
    val isGuest: Int,
    val mode: String,
    val rppgMode: String,
    val startedAt: String,
    val endedAt: String,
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
    @ColumnInfo(defaultValue = "0") val pitchJitterDeg: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val yawJitterDeg: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val rollJitterDeg: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val pitchDriftDeg: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val yawDriftDeg: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val rollDriftDeg: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val stabilityScore: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val stabilityLevel: Int = 0,
    @ColumnInfo(defaultValue = "") val stabilityLabel: String = "",
    /** [com.example.hrv.core.RppgResult.pulseSnr]参照。0.0 = 算出不能。 */
    @ColumnInfo(defaultValue = "0") val pulseSnr: Double = 0.0,
    /** 窓間HRばらつき(bpm)。-1.0 = 算出不能。 */
    @ColumnInfo(defaultValue = "-1") val hrStdBpm: Double = -1.0,
    val calLevel: Int,
    val calLabel: String,
    val label: String,
    val notes: String = "",
    /**
     * 測定前のVAS自己評価(0-10)。[com.example.hrv.core.MeasurementConfig]参照。
     * -1 = このカラム追加(DB v4)より前に保存された記録で未記録(実際に3を選んだ記録との
     * 区別のため、既定値の3ではなく-1をマイグレーションの初期値にしている)。
     */
    @ColumnInfo(defaultValue = "-1") val energyVas: Int = -1,
    @ColumnInfo(defaultValue = "-1") val stressVas: Int = -1,
    @ColumnInfo(defaultValue = "-1") val alertnessVas: Int = -1,
)
