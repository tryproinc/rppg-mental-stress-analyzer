package com.example.hrv.cv

/**
 * 測定中の逸脱監視([LiveCaptureManager]から切り出し。ロジックは変更していない)。
 * 緩い判定([CaptureQuality.Thresholds.MONITOR])または顔検出の喪失が[abortSustainMs]続いた
 * 場合、または累積逸脱時間が[deviationBudgetMs]を超えた場合に中断理由の文字列を返す。
 * 問題なければnull。
 *
 * 一瞬の検出ゆらぎで中断しないよう「継続して逸脱」を条件にしている
 * (測定の中断は誤警告よりも損害が大きいため、閾値も時間も余裕を持たせてある)。
 * Android非依存の純粋なロジックのため、Robolectric等を使わない素のJVMテストが書ける。
 */
class DeviationMonitor(
    private val abortSustainMs: Long,
    private val deviationBudgetMs: Long,
) {
    private var deviationSinceMs = 0L
    private var lastMonitorTickMs = 0L

    /** 測定中に緩い判定を逸脱していた時間の累積(ms)。 */
    var deviationTotalMs = 0L
        private set

    /** いま逸脱継続中か。測定中の即時フィードバック用。 */
    val deviatingNow: Boolean get() = deviationSinceMs != 0L

    fun reset() {
        deviationSinceMs = 0L
        lastMonitorTickMs = 0L
        deviationTotalMs = 0L
    }

    /**
     * @param nowMs 呼び出し時刻(`System.currentTimeMillis()`)。呼び出し側から渡すことで
     *   テスト時に任意の時刻を注入できるようにしている。
     */
    fun check(nowMs: Long, faceDetected: Boolean, monitorAssessment: CaptureQuality.Assessment): String? {
        val faceLost = !faceDetected
        val deviated = faceLost || !monitorAssessment.acceptable

        // 逸脱時間の累積。tickの間隔は約100msだが実測差分で積むのでジッタに影響されない。
        val dt = if (lastMonitorTickMs == 0L) 0L else (nowMs - lastMonitorTickMs)
        lastMonitorTickMs = nowMs
        if (deviated) deviationTotalMs += dt

        val why = if (faceLost) {
            "顔を検出できなくなりました"
        } else {
            monitorAssessment.suggestions.firstOrNull() ?: "撮影条件が大きく変化しました"
        }

        // 累積判定: 短い逸脱を繰り返された場合を捉える(連続判定だけでは通り抜ける)。
        if (deviationTotalMs >= deviationBudgetMs) {
            return "$why(逸脱の累積が${"%.1f".format(deviationTotalMs / 1000.0)}秒)"
        }

        // 連続判定: 顔が外れて戻ってこない等の明快な失敗を捉える。
        if (!deviated) {
            deviationSinceMs = 0L
            return null
        }
        if (deviationSinceMs == 0L) {
            deviationSinceMs = nowMs
            return null
        }
        if (nowMs - deviationSinceMs < abortSustainMs) return null
        return why
    }
}
