package com.example.hrv.cv

import kotlin.math.abs
import kotlin.math.max

/**
 * 撮影条件の品質判定と、被験者へ提示する改善サジェストの生成。
 * VitalsFusion(`R:\AI\VitalsFusion`、社内較正研究アプリ)実機187セッションの検証結果を移植。
 *
 * **なぜ必要か**: rPPGの成否は二値的で、「真の脈波が帯域内で最強ピークになるか」で決まる。
 * 最強になったセッションはMAE 6.5bpm・5bpm以内83%だが、負けたセッションは**例外なく5bpm以内0%**。
 * 真の脈波は妨害ピークの6-44%しかなく、後処理のピーク選択では原理的に救えない(17手法を試して全滅)。
 * 一方、同じ心拍帯でも撮影条件を変えるだけで成功率が10%→75%に変わった。
 * → **勝負は撮影時点で決まっており、測定時間を使う前に条件を直すのが唯一の実効的な手段**。
 *
 * **閾値の根拠(166件・5日分の実測を日別交差検証して決定)**:
 * 判定基準は「誤差5bpm以内で当たったか」。**日をまたいで同じ向きに判別する閾値だけを採用**する
 * (単日で良く見えても翌日に逆転する値は過学習)。
 * - **左右頬の輝度非対称度 > [CHEEK_ASYMMETRY_MAX] = 0.35**: 全体で通過側65% vs 警告側34%。
 *   指向性照明で片側が影になると超える。
 * - **額/頬の輝度比 < [FOREHEAD_CHEEK_RATIO_MIN] = 0.40**: 通過側62% vs 警告側41%。
 *   額が影に入る=うつむき・上方からの照明で起きる、実測で裏付けのある「うつむき」検出器。
 * - **明るさ([BRIGHTNESS_MIN]〜[BRIGHTNESS_MAX])は成否の予測力がない**(相関-0.04)。
 *   ここでの上下限は「極端な条件を弾くガードレール」であって品質指標ではない。
 * - 姿勢角の閾値は実測で検証した暫定値。
 * - **サジェストに従えば必ず成功するわけではない**。条件を整えて成功確率を上げる補助であり、
 *   事後の信頼度ゲート(win_std/pulseSnr、[com.example.hrv.core.HrStabilityAnalyzer]・
 *   [com.example.hrv.core.RppgResult.pulseSnr])と併用する前提。
 */
object CaptureQuality {

    /**
     * 判定の厳しさ。開始前([GATE])は厳しく、測定中の逸脱監視([MONITOR])は緩くする。
     *
     * [MONITOR]を緩くするのは、**測定の中断は誤警告より遥かに損害が大きい**ため。
     * 実測分布に対して「明らかな逸脱」だけを捉える位置に置いてある。
     */
    data class Thresholds(
        val cheekAsymmetryMax: Double,
        val foreheadCheekRatioMin: Double,
        val brightnessMin: Double,
        val brightnessMax: Double,
        val poseDeviationMaxDeg: Double,
        /**
         * 鼻先が画面中央からどれだけ離れてよいか(正規化座標での距離)。
         * 顔が画面端にあっても`faceDetected`はtrueになるため、楕円ガイドに従っているかを
         * 明示的に判定する必要がある(ガイドは表示だけで判定に使われていなかった)。
         */
        val noseOffCenterMax: Double,
    ) {
        companion object {
            /** 測定開始の可否判定(厳しめ)。実測分布から校正した値。 */
            val GATE = Thresholds(
                cheekAsymmetryMax = 0.35,
                foreheadCheekRatioMin = 0.40,
                brightnessMin = 45.0,
                brightnessMax = 230.0,
                poseDeviationMaxDeg = 25.0,
                noseOffCenterMax = 0.25,
            )

            /** 測定中の逸脱監視(緩め)。明らかな逸脱でのみ中断させる。 */
            val MONITOR = Thresholds(
                cheekAsymmetryMax = 0.60,
                foreheadCheekRatioMin = 0.30,
                brightnessMin = 35.0,
                brightnessMax = 245.0,
                poseDeviationMaxDeg = 40.0,
                noseOffCenterMax = 0.35,
            )
        }
    }

    /** 鼻先の基準位置。楕円ガイドが縦方向は中央よりやや上にあるのに合わせる。 */
    private const val NOSE_CENTER_X = 0.5
    private const val NOSE_CENTER_Y = 0.45

    /** 後方互換の別名(閾値を単体で参照したい場合のため)。 */
    val CHEEK_ASYMMETRY_MAX get() = Thresholds.GATE.cheekAsymmetryMax
    val FOREHEAD_CHEEK_RATIO_MIN get() = Thresholds.GATE.foreheadCheekRatioMin

    /**
     * 正面姿勢のpitchは0°ではなく±180°付近になる。3Dモデル座標系は+yが上(目がy=+170、
     * 顎がy=-330)だがカメラ座標系は+yが下であり、正面を向いた姿勢がx軸180°回転に
     * 相当するため。0°基準に折り返して「正面からのずれ」として扱う。
     */
    fun foldToNeutral(deg: Double): Double = when {
        deg > 90.0 -> deg - 180.0
        deg < -90.0 -> deg + 180.0
        else -> deg
    }

    /**
     * 1フレーム分の撮影品質。[suggestions]は被験者に見せる改善指示(空なら問題なし)。
     * [acceptable]がfalseの間は測定を始めても失敗しやすい。
     */
    data class Assessment(
        val faceBrightness: Double,
        val cheekAsymmetry: Double,
        val foreheadCheekRatio: Double,
        val pitchDeg: Double,
        val yawDeg: Double,
        val rollDeg: Double,
        val poseValid: Boolean,
        val suggestions: List<String>,
        /**
         * 額・左頬・右頬の3領域すべてから輝度が取れているか。
         *
         * **これがfalseのときは[suggestions]が空になり得るが、それは「問題がない」のではなく
         * 「判定材料がない」という意味**(ROIがMIN_ROI_PIXELS未満だと各チェックがスキップされる)。
         * 測定開始の可否はこれも併せて見ること。逆に測定中の中断判定では見ない
         * — 片頬が一時的に取れなくなるのは起こりやすく、それで中断するのは過剰なため。
         */
        val hasFullData: Boolean,
    ) {
        /** 検出された問題がないこと。判定材料の有無は[hasFullData]で別に確認する。 */
        val acceptable: Boolean get() = suggestions.isEmpty()

        /** 測定を開始してよいか(問題がなく、かつ判定材料が揃っている)。 */
        val readyToStart: Boolean get() = hasFullData && suggestions.isEmpty()

        companion object {
            val UNKNOWN = Assessment(
                faceBrightness = 0.0, cheekAsymmetry = 0.0, foreheadCheekRatio = 0.0,
                pitchDeg = 0.0, yawDeg = 0.0, rollDeg = 0.0, poseValid = false,
                suggestions = emptyList(), hasFullData = false,
            )
        }
    }

    /**
     * ROI別の輝度と姿勢角から品質を判定する。輝度は緑チャンネルを使う
     * (rPPGで最も脈波成分が大きく、飽和や影の影響も代表できる)。
     *
     * 左右の呼び方について: [leftCheekG]/[rightCheekG]は`FaceRoiExtractor`の
     * LEFT_CHEEK_IDX/RIGHT_CHEEK_IDXに対応する。これは**画像上の左右**であり、
     * フロントカメラのプレビューは鏡像表示のため、被験者の体感と逆になる。
     * サジェスト文は被験者が鏡を見ている感覚に合わせて反転させる。
     */
    fun assess(
        foreheadG: Double,
        foreheadValid: Boolean,
        leftCheekG: Double,
        leftCheekValid: Boolean,
        rightCheekG: Double,
        rightCheekValid: Boolean,
        pitchDeg: Double,
        yawDeg: Double,
        rollDeg: Double,
        poseValid: Boolean,
        noseX: Double,
        noseY: Double,
        thresholds: Thresholds = Thresholds.GATE,
    ): Assessment {
        val issues = mutableListOf<String>()

        val cheeks = buildList {
            if (leftCheekValid) add(leftCheekG)
            if (rightCheekValid) add(rightCheekG)
        }
        val cheekMean = if (cheeks.isEmpty()) 0.0 else cheeks.average()
        val brightnessParts = buildList {
            if (foreheadValid) add(foreheadG)
            addAll(cheeks)
        }
        val brightness = if (brightnessParts.isEmpty()) 0.0 else brightnessParts.average()

        val asym = if (leftCheekValid && rightCheekValid && max(leftCheekG, rightCheekG) > 1e-6) {
            abs(leftCheekG - rightCheekG) / max(leftCheekG, rightCheekG)
        } else {
            0.0
        }
        val fhRatio = if (foreheadValid && cheekMean > 1e-6) foreheadG / cheekMean else 0.0

        // 顔の位置。faceDetectedは画面のどこで顔を見つけてもtrueになるので、
        // 楕円ガイドに従っているかは別途ここで見る必要がある(顔が画面端・横顔でも
        // 完走してしまう事象を実機で確認したため追加)。
        val noseOff = kotlin.math.hypot(noseX - NOSE_CENTER_X, noseY - NOSE_CENTER_Y)
        val nosePresent = noseX > 0.0 || noseY > 0.0
        if (nosePresent && noseOff > thresholds.noseOffCenterMax) {
            issues += "顔が中央にありません。楕円の中に顔を合わせてください"
        }

        // 明るさ(まず全体の露出。ここが外れていると他の指標も意味を持たない)
        if (brightnessParts.isNotEmpty()) {
            if (brightness < thresholds.brightnessMin) {
                issues += "暗すぎます。明るい場所へ移動してください"
            } else if (brightness > thresholds.brightnessMax) {
                issues += "明るすぎます。直射光を避けてください"
            }
        }

        // 指向性照明(実測で最も安定した指標)。プレビューは鏡像なので被験者視点に反転して伝える。
        if (leftCheekValid && rightCheekValid && asym > thresholds.cheekAsymmetryMax) {
            val darkSideForSubject = if (leftCheekG < rightCheekG) "右" else "左"
            issues += "顔の${darkSideForSubject}側が暗いです。明るい方へ少し向いてください"
        }

        // 片頬しか取れていない = ほぼ横顔。**この状態を「チェックをスキップして問題なし」に
        // してはいけない**(完全な横顔のまま完走する事象を確認した)。上の非対称度判定は
        // 両頬が必要なので、片側欠損は独立して警告する。
        if (foreheadValid && leftCheekValid != rightCheekValid) {
            issues += "顔が横を向いています。カメラに正面を向けてください"
        }

        // 額が影に入っている(うつむき・上方からの照明で起きやすい)。
        // これが実質的な「うつむき」検出器で、実測で最も精度が高い。
        if (foreheadValid && cheekMean > 1e-6 && fhRatio < thresholds.foreheadCheekRatioMin) {
            issues += "額に光が当たっていません。少し顔を上げてください"
        }

        // 姿勢はyaw/rollのみ使う。
        // **pitchは判定に使わない**: 6点の顔モデルがほぼ同一平面上にあるため面外回転
        // (pitch)が数値的に不安定になる既知の問題(平面退化)がある。一方yaw/rollは
        // 安定しており使える。上下方向の判定は上記の額/頬輝度比が担う。
        val pitchDev = foldToNeutral(pitchDeg)
        val yawDev = foldToNeutral(yawDeg)
        val rollDev = foldToNeutral(rollDeg)
        if (poseValid) {
            if (abs(yawDev) > thresholds.poseDeviationMaxDeg) {
                issues += "顔が横を向いています。カメラに正面を向けてください"
            }
            if (abs(rollDev) > thresholds.poseDeviationMaxDeg) {
                issues += "頭が傾いています。まっすぐにしてください"
            }
        }

        return Assessment(
            faceBrightness = brightness,
            cheekAsymmetry = asym,
            foreheadCheekRatio = fhRatio,
            pitchDeg = pitchDev,
            yawDeg = yawDev,
            rollDeg = rollDev,
            poseValid = poseValid,
            // 横向きはyaw由来と片頬欠損由来で同じ文言が二重に出得るので重複を除く。
            suggestions = issues.distinct(),
            hasFullData = foreheadValid && leftCheekValid && rightCheekValid,
        )
    }
}
