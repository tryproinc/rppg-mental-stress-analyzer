package com.example.hrv.data

import android.content.Context
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 研究用にメールで送るためのCSVを、パスワード付きZipに包んで書き出す。
 *
 * **暗号化について**: ユーザーからの明示的な要望により「簡易暗号化」として実装している。
 * パスワードはアプリに固定で埋め込む方式であり([RESEARCH_ZIP_PASSWORD])、APKを解析すれば
 * 誰でも読み取れるため、悪意ある攻撃者からの保護(本来の意味でのセキュリティ)は提供しない。
 * 狙いは「メールの誤送信・誤転送時に、生体由来のデータがプレーンテキストのCSVとしてそのまま
 * 閲覧されるのを防ぐ」程度の、事故防止のための最低限の措置。パスワードの値は
 * `internal/研究送信パスワード.md`(`.gitignore`対象・非公開)に記載しており、
 * 取扱説明書.md等の公開ドキュメントには書かない運用にしている。
 *
 * **匿名化について**: 通常のCSV出力([CsvExporter])とは列定義を独立させ、ID番号は生のまま
 * 出力せずSHA-256ハッシュ値に置き換える([hashDriverId])。研究側は「同一人物の複数回の測定」を
 * 突き合わせられる一方、元のID番号(社内の従業員識別子等になり得る)には後戻りできない。
 * ただし年齢・性別・コメントは自由入力/自由記述であり、コメント欄に氏名等を書かれると
 * この匿名化の意味が失われる——技術的に完全には防げないため、送信ダイアログ側の注意書きで
 * 運用上の注意を促すに留めている([com.example.hrv.ui.history.HistoryScreen]参照)。
 */
object ResearchExporter {

    /**
     * Zipのパスワード。同じ値を`internal/研究送信パスワード.md`(`.gitignore`対象・非公開)にも
     * 記載しているため、変更する場合は両方直すこと。取扱説明書.md等の公開ドキュメントには
     * この値を書かない(検索エンジン等で不特定多数の目に触れるのを避けるための配慮)。
     */
    private const val RESEARCH_ZIP_PASSWORD = "TryproHRV2026"

    const val RECIPIENT_EMAIL = "info@trypro.co.jp"

    /**
     * 研究送信専用のCSV列。[CsvExporter.HEADER]とは意図的に別定義にしている
     * (driverIdをハッシュ値に置き換えるため、位置対応での使い回しをせず明示的に列挙する)。
     */
    private val HEADER = listOf(
        "sessionId", "driverIdHash", "isGuest", "mode", "rppgMode", "startedAt", "endedAt", "usedSec",
        "hrBpm", "rmssdMs", "sdnnMs", "pnn50Pct", "lfHf", "snrDb", "pulseSnr", "hrStdBpm",
        "fpsEffective", "beatCount",
        "rmssdZ", "lfHfZ", "hrZ", "resultScore", "resultLevel", "resultLabel",
        "reliabilityScore", "reliabilityLevel", "reliabilityLabel",
        "pitchJitterDeg", "yawJitterDeg", "rollJitterDeg", "pitchDriftDeg", "yawDriftDeg", "rollDriftDeg",
        "stabilityScore", "stabilityLevel", "stabilityLabel", "calLevel", "calLabel", "label", "notes",
        // 測定前VAS自己評価(0-10)。-1 = このカラム追加より前の記録で未記録。
        "energyVas", "stressVas", "alertnessVas",
        "age", "gender", "comment",
    )

    /**
     * CsvExporterと同じ測定指標に、ID番号のハッシュ値・年齢・性別・コメントを加えたCSVを作り、
     * パスワード付きZip(AES-256)にまとめて[context.cacheDir]/research/ に書き出す。
     * 呼ぶたびに古いファイルは削除する(CsvExporter.writeSessionsと同じ「一時ファイルは
     * 溜め込まない」方針)。
     *
     * @param ageText 送信時に任意入力した年齢(空文字なら無回答として空欄で出力)。
     * @param genderLabel 送信時に選んだ性別ラベル(空文字なら無回答として空欄で出力)。
     * @param commentText 送信時に任意入力した感想・ご要望等の自由記述(空文字なら無回答)。
     */
    fun writeEncryptedCsv(
        context: Context,
        sessions: List<SessionEntity>,
        ageText: String,
        genderLabel: String,
        commentText: String,
    ): File {
        val dir = File(context.cacheDir, "research")
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val csvFile = File(dir, "research_$stamp.csv")
        csvFile.bufferedWriter().use { w ->
            w.write(HEADER.joinToString(","))
            w.write("\n")
            for (s in sessions) {
                val row = listOf(
                    s.sessionId, hashDriverId(s.driverId), s.isGuest, s.mode, s.rppgMode,
                    s.startedAt, s.endedAt, s.usedSec,
                    s.hrBpm, s.rmssdMs, s.sdnnMs, s.pnn50Pct, s.lfHf, s.snrDb, s.pulseSnr, s.hrStdBpm,
                    s.fpsEffective, s.beatCount,
                    s.rmssdZ, s.lfHfZ, s.hrZ, s.resultScore, s.resultLevel, CsvExporter.csvEscape(s.resultLabel),
                    s.reliabilityScore, s.reliabilityLevel, CsvExporter.csvEscape(s.reliabilityLabel),
                    s.pitchJitterDeg, s.yawJitterDeg, s.rollJitterDeg,
                    s.pitchDriftDeg, s.yawDriftDeg, s.rollDriftDeg,
                    s.stabilityScore, s.stabilityLevel, CsvExporter.csvEscape(s.stabilityLabel),
                    s.calLevel, CsvExporter.csvEscape(s.calLabel), CsvExporter.csvEscape(s.label),
                    CsvExporter.csvEscape(s.notes),
                    s.energyVas, s.stressVas, s.alertnessVas,
                    CsvExporter.csvEscape(ageText), CsvExporter.csvEscape(genderLabel),
                    CsvExporter.csvEscape(commentText),
                )
                w.write(row.joinToString(","))
                w.write("\n")
            }
        }

        val zipFile = File(dir, "research_$stamp.zip")
        val params = ZipParameters().apply {
            isEncryptFiles = true
            encryptionMethod = EncryptionMethod.AES
            aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
        }
        ZipFile(zipFile, RESEARCH_ZIP_PASSWORD.toCharArray()).addFile(csvFile, params)
        csvFile.delete() // Zipに含めた後は平文CSVを残さない

        return zipFile
    }

    /** ID番号を研究側に渡す前にSHA-256でハッシュ化する(元のID番号には戻せない一方向変換)。 */
    private fun hashDriverId(driverId: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(driverId.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }.take(16)
    }
}
