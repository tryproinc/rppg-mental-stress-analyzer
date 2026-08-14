package com.example.hrv.data

import com.example.hrv.core.MeasurementRecord
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

class SessionRepository(private val db: AppDatabase) {

    private val fmt = DateTimeFormatter.ISO_LOCAL_DATE_TIME

    suspend fun saveSession(record: MeasurementRecord) {
        val now = LocalDateTime.now().format(fmt)

        if (!record.isGuest) {
            val existing = db.profileDao().findById(record.driverId)
            if (existing == null) {
                db.profileDao().upsert(
                    ProfileEntity(record.driverId, "", now, now)
                )
            } else {
                db.profileDao().upsert(existing.copy(updatedAt = now))
            }
        }

        db.sessionDao().insert(record.toEntity(now))
    }

    suspend fun getHistory(driverId: String): List<Map<String, Any?>> =
        db.sessionDao().getHistory(driverId).map { it.toMap() }

    suspend fun getRecentSessions(driverId: String, limit: Int = 50): List<SessionEntity> =
        db.sessionDao().getRecent(driverId, limit)

    /** 履歴画面のドライバー選択用。ゲスト測定は保存されないためここには出てこない。 */
    suspend fun getAllProfiles(): List<ProfileEntity> = db.profileDao().getAll()

    /** 測定記録を1件削除する(履歴画面からのユーザー操作)。 */
    suspend fun deleteSession(sessionId: String) = db.sessionDao().deleteById(sessionId)

    /**
     * 指定ドライバーの測定記録をすべて削除し、プロフィール自体も削除する
     * (記録が0件のドライバーIDが選択肢に残り続けないようにするため)。
     */
    suspend fun deleteAllForDriver(driverId: String) {
        db.sessionDao().deleteAllForDriver(driverId)
        db.profileDao().deleteById(driverId)
    }

    private fun MeasurementRecord.toEntity(now: String) = SessionEntity(
        sessionId = sessionId, driverId = driverId, isGuest = if (isGuest) 1 else 0,
        mode = mode, rppgMode = "hrv", startedAt = now, endedAt = now,
        usedSec = usedSec, hrBpm = hrBpm, rmssdMs = rmssdMs, sdnnMs = sdnnMs,
        pnn50Pct = pnn50Pct, lfHf = lfHf, snrDb = snrDb,
        fpsEffective = fpsEffective, beatCount = beatCount,
        rmssdZ = rmssdZ, lfHfZ = lfHfZ, hrZ = hrZ,
        resultScore = resultScore, resultLevel = resultLevel, resultLabel = resultLabel,
        reliabilityScore = reliabilityScore, reliabilityLevel = reliabilityLevel,
        reliabilityLabel = reliabilityLabel,
        pitchJitterDeg = pitchJitterDeg, yawJitterDeg = yawJitterDeg,
        rollJitterDeg = rollJitterDeg, pitchDriftDeg = pitchDriftDeg,
        yawDriftDeg = yawDriftDeg, rollDriftDeg = rollDriftDeg,
        stabilityScore = stabilityScore, stabilityLevel = stabilityLevel,
        stabilityLabel = stabilityLabel,
        pulseSnr = pulseSnr, hrStdBpm = hrStdBpm,
        calLevel = calLevel, calLabel = calLabel, label = label, notes = notes,
        energyVas = energyVas, stressVas = stressVas, alertnessVas = alertnessVas,
    )
}
