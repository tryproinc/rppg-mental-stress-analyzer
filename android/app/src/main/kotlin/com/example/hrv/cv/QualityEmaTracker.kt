package com.example.hrv.cv

/**
 * 撮影品質(ROI輝度・頭部姿勢)の指数移動平均によるスムージングと閾値判定
 * ([LiveCaptureManager]から切り出し。ロジックは変更していない)。生の毎フレーム値のまま
 * だとサジェスト文がちらついて読めなくなるため平滑化してから判定する。
 *
 * 姿勢角は**折り返してから**平均する。生のpitchは正面付近で±180度を往復するため、
 * 折り返さずに平均すると+179と-179が打ち消し合って無意味な値になる(実測でこの誤りを踏んだ)。
 *
 * @param alpha 指数移動平均の係数。時定数は約1/(α*fps)秒。α=0.05・fps25なら約0.8秒で、
 *   サジェスト文がちらつかず、かつ被験者が姿勢を直したら1秒程度で追従する。
 */
class QualityEmaTracker(private val alpha: Double) {
    // 単一の解析スレッドからのみ読み書きされる前提(LiveCaptureManagerのanalysisExecutor)。
    private var emaForeheadG: Double? = null
    private var emaLeftCheekG: Double? = null
    private var emaRightCheekG: Double? = null
    private var emaPitch: Double? = null
    private var emaYaw: Double? = null
    private var emaRoll: Double? = null
    private var emaNoseX: Double? = null
    private var emaNoseY: Double? = null

    fun reset() {
        emaForeheadG = null; emaLeftCheekG = null; emaRightCheekG = null
        emaPitch = null; emaYaw = null; emaRoll = null
        emaNoseX = null; emaNoseY = null
    }

    fun update(sample: FaceRoiExtractor.RoiSample) {
        fun ema(prev: Double?, cur: Double): Double =
            if (prev == null) cur else prev * (1.0 - alpha) + cur * alpha

        if (sample.foreheadValid) emaForeheadG = ema(emaForeheadG, sample.foreheadG)
        if (sample.leftCheekValid) emaLeftCheekG = ema(emaLeftCheekG, sample.leftCheekG)
        if (sample.rightCheekValid) emaRightCheekG = ema(emaRightCheekG, sample.rightCheekG)
        if (sample.poseValid) {
            emaPitch = ema(emaPitch, CaptureQuality.foldToNeutral(sample.pitch))
            emaYaw = ema(emaYaw, CaptureQuality.foldToNeutral(sample.yaw))
            emaRoll = ema(emaRoll, CaptureQuality.foldToNeutral(sample.roll))
        }
        // 鼻先の位置はposeValidに依存しない(ランドマークが取れていれば有効)。
        // solvePnPが失敗してもここは使えるので、顔位置の判定は姿勢推定より信頼できる。
        if (sample.faceDetected) {
            emaNoseX = ema(emaNoseX, sample.noseX)
            emaNoseY = ema(emaNoseY, sample.noseY)
        }
    }

    /** 平滑化済みの観測値を、指定した閾値セットで再判定する。 */
    fun assess(thresholds: CaptureQuality.Thresholds): CaptureQuality.Assessment =
        CaptureQuality.assess(
            foreheadG = emaForeheadG ?: 0.0,
            foreheadValid = emaForeheadG != null,
            leftCheekG = emaLeftCheekG ?: 0.0,
            leftCheekValid = emaLeftCheekG != null,
            rightCheekG = emaRightCheekG ?: 0.0,
            rightCheekValid = emaRightCheekG != null,
            pitchDeg = emaPitch ?: 0.0,
            yawDeg = emaYaw ?: 0.0,
            rollDeg = emaRoll ?: 0.0,
            poseValid = emaPitch != null,
            noseX = emaNoseX ?: 0.0,
            noseY = emaNoseY ?: 0.0,
            thresholds = thresholds,
        )
}
