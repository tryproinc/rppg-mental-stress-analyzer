package com.example.hrv.cv

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.RggbChannelVector
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.CameraControl

/**
 * AE/AWB/AFロック(H2対策)専用のヘルパー。[LiveCaptureManager]の肥大化(god class化)を
 * 抑えるため、独立性の高いカメラ制御まわりだけを切り出したもの(ロジックの変更はなく、
 * 元はLiveCaptureManager本体に同居していたコードをそのまま移設している)。
 *
 * 設計意図の詳細は[LiveCaptureManager]のクラスKDoc「AE/AWB/AFロック(H2対策)」を参照。
 */
class AeAwbLocker {
    // captureCallback(カメラ用executorスレッド)が書き、lock()(メインスレッド/jobコルーチン)
    // が読むため@Volatileで可視性を保証する。
    @Volatile private var lastAwbGains: RggbChannelVector? = null
    @Volatile private var lastFocusDistance: Float? = null
    private var cameraControl: Camera2CameraControl? = null

    /**
     * Camera2Interop.Extender(analysisBuilder).setSessionCaptureCallback()に登録して使う。
     * 直近のAWBゲイン・合焦距離を拾っておき、[lock]時にLENS_FOCUS_DISTANCEの明示に使う。
     */
    val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            lastAwbGains = result.get(CaptureResult.COLOR_CORRECTION_GAINS)
            lastFocusDistance = result.get(CaptureResult.LENS_FOCUS_DISTANCE)
        }
    }

    /** カメラbind完了時に呼ぶ。 */
    fun bind(control: CameraControl) {
        cameraControl = Camera2CameraControl.from(control)
    }

    /**
     * 直近フレームのCaptureResultから読んだ値でAE/AWB/AFを固定する(H2対策)。
     * `CONTROL_AF_MODE_OFF`は`LENS_FOCUS_DISTANCE`を明示しないと0.0f(無限遠)にジャンプし
     * 得るため、直近の合焦距離を読み取って明示的に渡す(固定焦点の前面カメラでは実質no-op)。
     */
    fun lock() {
        val control = cameraControl ?: return
        val focus = lastFocusDistance
        val builder = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
        if (focus != null) {
            builder.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, focus)
        }
        try {
            control.setCaptureRequestOptions(builder.build())
        } catch (_: Throwable) {
            // ロックに失敗しても測定自体は続行する(自動調整のまま測定されるだけ)。
        }
    }

    /** ロック解除(次回セッションを汚さないための後始末)。 */
    fun unlock() {
        try { cameraControl?.setCaptureRequestOptions(CaptureRequestOptions.Builder().build()) } catch (_: Throwable) {}
    }

    /** 新しい測定セッション開始時にリセットする。 */
    fun reset() {
        cameraControl = null
        lastAwbGains = null
        lastFocusDistance = null
    }
}
