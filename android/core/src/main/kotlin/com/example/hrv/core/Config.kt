package com.example.hrv.core

/** Python版 config.py の定数を再現する。 */
object Config {
    // rPPG周波数帯 (1.0-4.0 Hz = 60-240 bpm)
    // 下限1.0Hz(60bpm)。実機データで体動・照明ドリフト由来の低周波ノイズが0.6-0.9Hzに広く分布し、
    // 心拍(1.2-1.4Hz)より強く出てHRを46-53bpm等に誤検出した。ノイズと心拍の間の谷(0.9-1.1Hz)の
    // 中央に下限を置くことで「周波数が変動する低周波ノイズ」を確実に排除する。60bpm未満は測定外。
    const val RPPG_BAND_LOW_HZ = 1.0
    const val RPPG_BAND_HIGH_HZ = 4.0
    const val RPPG_RESAMPLE_FPS = 30.0
    const val RPPG_MIN_SEC = 8.0

    // 計測モード（秒）
    const val SIMPLE_CHECK_DEFAULT_SEC = 30
    const val SIMPLE_CHECK_RANGE_MIN_SEC = 30
    const val SIMPLE_CHECK_RANGE_MAX_SEC = 60
    const val NORMAL_CHECK_DEFAULT_SEC = 180
    const val NORMAL_CHECK_RANGE_MIN_SEC = 120
    const val NORMAL_CHECK_RANGE_MAX_SEC = 300

    // 安静テストフェーズ
    const val REST_PHASE_SEC_SIMPLE = 5.0
    const val REST_PHASE_SEC_NORMAL = 15.0

    // Calレベル
    const val MIN_HISTORY_FOR_BLEND = 5
    const val MAX_HISTORY_FOR_BASELINE = 20

    // 一般集団基準値（暫定）
    const val POPULATION_RMSSD_MEAN_MS = 40.0
    const val POPULATION_RMSSD_STD_MS = 20.0
    const val POPULATION_LF_HF_MEAN = 2.0
    const val POPULATION_LF_HF_STD = 1.5
    const val POPULATION_HR_MEAN_BPM = 70.0
    const val POPULATION_HR_STD_BPM = 10.0

    // 個人基準のstd最小値
    const val PERSONAL_RMSSD_STD_FLOOR_MS = 8.0
    const val PERSONAL_LF_HF_STD_FLOOR = 0.5

    // 頭部姿勢安定度
    const val HEAD_MOTION_MIN_SEC = 5.0

    // 自動延長
    const val AUTO_EXTEND_SEC_DEFAULT = 15
    // 有効フレーム数の最低値（40フレーム/22秒 ≒ 1.8fps → 低fps端末でも通過できる最小値）
    const val MIN_VALID_FRAMES = 40

    // HRVピーク検出用の狭帯域フィルタ半値幅（Hz）。検出HR ± この値で脈波を再抽出する。
    // ±0.3〜0.4Hzが最適（実機データで検証）。狭すぎると実HRVを抑圧、広すぎるとノイズ混入。
    const val HRV_PEAK_BAND_HALF_HZ = 0.4
}
