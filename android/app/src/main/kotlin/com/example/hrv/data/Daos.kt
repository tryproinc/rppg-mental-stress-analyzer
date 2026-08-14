package com.example.hrv.data

import androidx.room.*

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles WHERE driverId = :id LIMIT 1")
    suspend fun findById(id: String): ProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ProfileEntity)

    /** 履歴画面のドライバー選択用(直近更新順)。 */
    @Query("SELECT * FROM profiles ORDER BY updatedAt DESC")
    suspend fun getAll(): List<ProfileEntity>

    /** 「全削除」時にプロフィール自体も消す(空の履歴のドライバーIDが選択肢に残り続けないように)。 */
    @Query("DELETE FROM profiles WHERE driverId = :driverId")
    suspend fun deleteById(driverId: String)
}

@Dao
interface SessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: SessionEntity)

    /** calibration.py の get_history と同等: startedAt昇順で全件返す */
    @Query("""
        SELECT startedAt, rmssdMs, lfHf, hrBpm, label
        FROM sessions
        WHERE driverId = :driverId
        ORDER BY startedAt ASC
    """)
    suspend fun getHistory(driverId: String): List<HistoryRow>

    @Query("""
        SELECT * FROM sessions
        WHERE driverId = :driverId
        ORDER BY startedAt DESC
        LIMIT :limit
    """)
    suspend fun getRecent(driverId: String, limit: Int = 50): List<SessionEntity>

    /** 履歴画面での1件削除。ID番号・生体由来の測定値を保存し続ける以上、
     * ユーザー(運用者)が個別に削除できる手段が必須のため用意する。 */
    @Query("DELETE FROM sessions WHERE sessionId = :sessionId")
    suspend fun deleteById(sessionId: String)

    /** 履歴画面での「このドライバーの記録を全削除」用。 */
    @Query("DELETE FROM sessions WHERE driverId = :driverId")
    suspend fun deleteAllForDriver(driverId: String)
}

/** calibration.py の history dict に対応する最小限フィールド */
data class HistoryRow(
    val startedAt: String,
    val rmssdMs: Double,
    val lfHf: Double,
    val hrBpm: Double,
    val label: String,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "started_at" to startedAt,
        "rmssd_ms"   to rmssdMs,
        "lf_hf"      to lfHf,
        "hr_bpm"     to hrBpm,
        "label"      to label,
    )
}
