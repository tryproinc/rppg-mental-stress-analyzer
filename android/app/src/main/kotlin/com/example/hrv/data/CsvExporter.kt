package com.example.hrv.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 履歴一覧をCSVに書き出す(共有・Excel等での確認用)。
 * [HEADER]・[sessionRow]・[csvEscape]は研究送信用の[ResearchExporter]からも再利用する
 * (列定義を2箇所に重複させないため)。
 */
object CsvExporter {
    val HEADER = listOf(
        "sessionId", "driverId", "isGuest", "mode", "rppgMode", "startedAt", "endedAt", "usedSec",
        "hrBpm", "rmssdMs", "sdnnMs", "pnn50Pct", "lfHf", "snrDb", "pulseSnr", "hrStdBpm",
        "fpsEffective", "beatCount",
        "rmssdZ", "lfHfZ", "hrZ", "resultScore", "resultLevel", "resultLabel",
        "reliabilityScore", "reliabilityLevel", "reliabilityLabel",
        "pitchJitterDeg", "yawJitterDeg", "rollJitterDeg", "pitchDriftDeg", "yawDriftDeg", "rollDriftDeg",
        "stabilityScore", "stabilityLevel", "stabilityLabel", "calLevel", "calLabel", "label", "notes",
        // 測定前VAS自己評価(0-10)。-1 = このカラム追加より前の記録で未記録。
        "energyVas", "stressVas", "alertnessVas",
    )

    /**
     * [context.cacheDir]/exports/ に書き出してFileを返す(共有はFileProvider経由で呼び出し側が行う)。
     * 呼ぶたびに新規ファイルを作るだけで削除しないと、エクスポートのたびにcacheDirへ
     * ファイルが積み上がり続ける(共有直後に用済みになる一時ファイルのため保持不要)。
     * 呼び出し時点で残っている古いエクスポートファイルは書き出し前に削除する。
     */
    fun writeSessions(context: Context, sessions: List<SessionEntity>): File {
        val dir = File(context.cacheDir, "exports")
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "history_$stamp.csv")
        file.bufferedWriter().use { w ->
            w.write(HEADER.joinToString(","))
            w.write("\n")
            for (s in sessions) {
                w.write(sessionRow(s).joinToString(","))
                w.write("\n")
            }
        }
        return file
    }

    /** [HEADER]と対応する1セッション分の値。[csvEscape]は文字列項目にのみ適用済み。 */
    fun sessionRow(s: SessionEntity): List<Any?> = listOf(
        s.sessionId, s.driverId, s.isGuest, s.mode, s.rppgMode, s.startedAt, s.endedAt, s.usedSec,
        s.hrBpm, s.rmssdMs, s.sdnnMs, s.pnn50Pct, s.lfHf, s.snrDb, s.pulseSnr, s.hrStdBpm,
        s.fpsEffective, s.beatCount,
        s.rmssdZ, s.lfHfZ, s.hrZ, s.resultScore, s.resultLevel, csvEscape(s.resultLabel),
        s.reliabilityScore, s.reliabilityLevel, csvEscape(s.reliabilityLabel),
        s.pitchJitterDeg, s.yawJitterDeg, s.rollJitterDeg,
        s.pitchDriftDeg, s.yawDriftDeg, s.rollDriftDeg,
        s.stabilityScore, s.stabilityLevel, csvEscape(s.stabilityLabel),
        s.calLevel, csvEscape(s.calLabel), csvEscape(s.label), csvEscape(s.notes),
        s.energyVas, s.stressVas, s.alertnessVas,
    )

    fun csvEscape(value: String): String =
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }
}
