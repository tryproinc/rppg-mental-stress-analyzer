package com.example.hrv.data

import android.content.Context
import com.example.hrv.core.Config
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Python版 settings.py に相当。JSON ファイルで端末ローカルに保存する。 */
data class AppSettings(
    val simpleDurationSec: Int = Config.SIMPLE_CHECK_DEFAULT_SEC,
    val normalDurationSec: Int = Config.NORMAL_CHECK_DEFAULT_SEC,
    val cameraIndex: Int = 0,
    val saveDebugVideo: Boolean = false,
    /** 結果スコアのアイコン段階設定 (Python: result_icon_levels) */
    val resultIconLevels: List<IconLevel> = defaultResultLevels(),
    /** 信頼度スコアのアイコン段階設定 (Python: confidence_icon_levels) */
    val reliabilityIconLevels: List<IconLevel> = defaultReliabilityLevels(),
    /** 初回起動時の免責事項(医療機器でない旨等)に同意済みか。 */
    val hasAgreedToDisclaimer: Boolean = false,
    /** 前回入力したID番号(次回起動時に自動入力する)。ゲスト測定時は更新しない。 */
    val lastDriverId: String = "",
    /**
     * 測定毎に生RGB信号・姿勢データをCSVで端末に保存するか(サポート・不具合調査用)。
     * 既定はOFF。ONにすると生体由来の測定データが端末に残り続けるため、
     * 有効化時にはUI側で警告を表示する([com.example.hrv.ui.settings.SettingsScreen]参照)。
     */
    val saveDebugCsv: Boolean = false,
    /** サンプル不足時に自動延長するか(設定画面)。 */
    val autoExtend: Boolean = true,
    /** 測定画面を横向きで使うか(設定画面)。 */
    val orientationLandscape: Boolean = false,
)

data class IconLevel(
    val min: Double,
    val max: Double,
    val icon: String,   // 絵文字 or ローカルファイルパス
)

fun defaultResultLevels(): List<IconLevel> = listOf(
    IconLevel(0.0, 20.0, "😢"),
    IconLevel(20.0, 40.0, "🙁"),
    IconLevel(40.0, 60.0, "😐"),
    IconLevel(60.0, 80.0, "🙂"),
    IconLevel(80.0, 100.0, "😄"),
)

fun defaultReliabilityLevels(): List<IconLevel> = listOf(
    IconLevel(0.0, 20.0, "☔"),
    IconLevel(20.0, 40.0, "☁"),
    IconLevel(40.0, 60.0, "🌥"),
    IconLevel(60.0, 80.0, "⛅"),
    IconLevel(80.0, 100.0, "☀"),
)

/** スコア(0-100)に対応するアイコンを返す。範囲外は末尾/先頭アイコン。 */
fun List<IconLevel>.pickIcon(score: Double): String {
    val pct = score.coerceIn(0.0, 100.0)
    return firstOrNull { pct >= it.min && pct <= it.max }?.icon
        ?: if (pct >= 50.0) last().icon else first().icon
}

class SettingsStore(context: Context) {
    private val file = File(context.filesDir, "settings.json")
    private val gson = Gson()
    private val type = object : TypeToken<AppSettings>() {}.type

    fun load(): AppSettings = try {
        if (file.exists()) gson.fromJson<AppSettings>(file.readText(), type) ?: AppSettings()
        else AppSettings()
    } catch (_: Exception) { AppSettings() }

    fun save(settings: AppSettings) {
        file.writeText(gson.toJson(settings))
    }

    // load()/save()はファイルI/Oを同期的に行うため、Composable初期化時やクリック
    // ハンドラから直接呼ぶとメインスレッドをブロックする(設定ファイルは小さく実害は
    // ほぼ無いが、コードレビューで指摘された通り筋が悪い)。呼び出し側(HomeScreen等)は
    // 極力こちらのsuspend版を使うこと。
    suspend fun loadAsync(): AppSettings = withContext(Dispatchers.IO) { load() }

    suspend fun saveAsync(settings: AppSettings) = withContext(Dispatchers.IO) { save(settings) }
}
