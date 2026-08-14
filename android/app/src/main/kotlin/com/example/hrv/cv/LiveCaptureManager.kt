package com.example.hrv.cv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.hrv.core.Config
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Python版 live_capture.py の LiveCaptureManager を Android CameraX で再実装。
 * 撮影品質ゲート/逸脱監視(VitalsFusion較正研究アプリの実機187セッション検証結果を移植)を持つ。
 *
 * **なぜゲートが要るか**: rPPGの成否はほぼ撮影条件で決まる(同じ心拍帯でも撮影条件を変える
 * だけで成功率が10%→75%に変わった実測結果)。顔が枠外・横向きのまま測定が完走してしまうと、
 * 失敗が保証されたデータに測定時間を浪費するうえ、精度検証そのものが汚染される。
 *
 * **AE/AWB/AFロック(H2対策)**: REST→MEASURE遷移時にカメラの自動露出・自動ホワイトバランス・
 * オートフォーカスを固定する。CHROM法は「R:G:Bの比率が肌と照明のモデルに従う」ことを前提と
 * しており、自動調整が測定中も動き続けるとこの前提が崩れる。VitalsFusion較正研究アプリでの
 * 実機比較で、固定ON/OFFで大外れ(誤差>20bpm)の発生率が26% vs 50%と約半分になることを
 * 確認済み。移植当初は測定開始/中断の不具合修正が主目的だったため見送っていたが、OSS本体で
 * 窓間HRばらつき(win_std)が実測でしばしば10bpmを超えて信頼度スコアが低止まりする事象が
 * 見つかり(2026-08-09)、この固定の欠落が一因と考えられるため追加した。
 *
 * フェーズ:
 *   WAITING    … 撮影条件が整うのを待っている(カウントダウンは始まらない)。
 *                条件が[GATE_STABLE_MS]継続して良好になったらRESTへ進む。
 *   REST       … 安静フェーズ（信号蓄積開始、HRV集計対象外）。条件が崩れたらWAITINGへ戻る。
 *   MEASURE    … 測定フェーズ（カウントダウン表示）。緩い閾値を逸脱し続けたら中断する。
 *   EXTENDING  … サンプル不足のため自動延長中
 *   DONE / ABORTED
 */
class LiveCaptureManager(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val durationSec: Int,
    private val restPhaseSec: Double = Config.REST_PHASE_SEC_SIMPLE,
    private val autoExtend: Boolean = true,
    private val autoExtendSec: Int = Config.AUTO_EXTEND_SEC_DEFAULT,
) {

    companion object {
        /**
         * 撮影品質の指数移動平均の係数。時定数は約1/(α*fps)秒。α=0.05・fps25なら約0.8秒で、
         * サジェスト文がちらつかず、かつ被験者が姿勢を直したら1秒程度で追従する。
         */
        private const val QUALITY_EMA_ALPHA = 0.05

        /** WAITING→REST に進むために撮影条件が良好であり続ける必要がある時間(ms)。UIの進捗表示にも使う。 */
        const val GATE_STABLE_MS = 1500L

        /**
         * 測定中に緩い判定([CaptureQuality.Thresholds.MONITOR])を**連続して**逸脱したら中断する時間(ms)。
         * 一瞬のまばたきや検出ゆらぎで中断しないよう長めに取る(中断は誤警告より損害が大きい)。
         * 「顔がフレームから外れて戻ってこない」ような明快な失敗を捉えるための判定。
         */
        private const val ABORT_SUSTAIN_MS = 3000L

        /**
         * 測定中の逸脱時間の**累積**上限(ms)。連続判定だけだと「2.5秒逸脱→戻る」を繰り返された
         * 場合に一度も発火せず、汚染された区間が積み上がったデータを通してしまうため追加。
         * UIの残り時間表示にも使う。
         */
        const val DEVIATION_BUDGET_MS = 4000L

        /**
         * 安静フェーズ中に条件が崩れたと判断して待機へ戻すまでの時間(ms)。
         * まばたき等の一瞬の検出ゆらぎで戻らないよう少し待つが、まだ測定に入っていない段階
         * なので中断([ABORT_SUSTAIN_MS])ほど慎重にする必要はない。
         */
        private const val REST_REVERT_MS = 700L
    }

    /** WAITING … 撮影条件が整うのを待っている(カウントダウンは始まらない)。 */
    enum class Phase { WAITING, REST, MEASURE, EXTENDING, DONE, ABORTED }

    data class CaptureState(
        val phase: Phase = Phase.WAITING,
        val elapsed: Double = 0.0,
        val total: Double = 0.0,
        val extendRemaining: Double = 0.0,
        val faceDetected: Boolean = false,
        val allLandmarks: List<Pair<Float, Float>> = emptyList(),
        // オーバーレイ座標変換用: 分析ビットマップの実サイズ
        val bitmapWidth: Int = 1,
        val bitmapHeight: Int = 1,
        /**
         * 撮影条件の品質(厳しい閾値)。WAITING/REST中にUIへ改善サジェストを出すために使う
         * (撮影条件で成否がほぼ決まるため、測定時間を使う前に直させる)。
         */
        val quality: CaptureQuality.Assessment = CaptureQuality.Assessment.UNKNOWN,
        /**
         * 同じ観測値を緩い閾値([CaptureQuality.Thresholds.MONITOR])で再判定したもの。
         * 測定中の逸脱監視に使う。解析スレッドで一緒に作って載せることで、
         * 監視側(メインスレッド)がEMAの生フィールドを読まずに済ませている(競合回避)。
         */
        val qualityMonitor: CaptureQuality.Assessment = CaptureQuality.Assessment.UNKNOWN,
        /** 条件が良好であり続けている時間(ms)。WAITING中の進捗表示に使う。 */
        val gateStableMs: Long = 0L,
        /** 測定中に逸脱していた累積時間(ms)。被験者に「あと何秒で中止」を伝えるのに使う。 */
        val deviationTotalMs: Long = 0L,
        /** いま逸脱しているか。測定中の即時フィードバック用。 */
        val deviatingNow: Boolean = false,
        /** ABORTEDになった理由(被験者に見せる)。ユーザーの「中断」ボタンによる場合はnull。 */
        val abortReason: String? = null,
    )

    // signal / poseSignal は解析スレッドが書き込み、メインスレッドが読み出す共有状態。
    // 必ず signalLock で同期してアクセスする（未同期だと ConcurrentModificationException で落ちる）。
    private val signalLock = Any()
    val signal     = mutableListOf<DoubleArray>()
    val poseSignal = mutableListOf<DoubleArray>()

    // 有効フレーム数は 100ms ごとに参照するため、リスト走査せず AtomicInteger で管理する
    private val validFrames = AtomicInteger(0)

    /** 測定完了後にデータを安全に取り出すためのスナップショット（同期コピー） */
    fun snapshotSignal(): List<DoubleArray> = synchronized(signalLock) { signal.toList() }
    fun snapshotPose(): List<DoubleArray> = synchronized(signalLock) { poseSignal.toList() }

    /**
     * 解析スレッド(fps分の頻度で品質を書く)とjobコルーチン(100ms毎にフェーズを書く)の**両方**が
     * 更新するため、必ず[MutableStateFlow.update]で読み書きすること。
     * `_state.value = _state.value.copy(...)`はread-modify-writeなので、2スレッドが同時に
     * 行うと片方の更新が失われる(例: phase=DONEがMEASUREに巻き戻り測定が完了しなくなる)。
     */
    private val _state = MutableStateFlow(CaptureState())
    val state: StateFlow<CaptureState> = _state

    // jobコルーチン(メインスレッド)がゲート通過時に書き換え、解析スレッドがprocessFrame内で
    // 読むため@Volatileで可視性を保証する。gatePassedとの読み書き順序は下記コメント参照。
    @Volatile private var startTimeMs: Long = 0L
    private var job: Job? = null
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var extractor: FaceRoiExtractor? = null
    private var imageAnalysis: ImageAnalysis? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    // ゲート・逸脱監視の状態。gatePassedはjobコルーチンが書き、解析スレッドも読むので@Volatile。
    // 残りはjobコルーチン内のみで読み書きする。
    @Volatile private var gatePassed = false
    private var gateGoodSinceMs = 0L
    private var restBadSinceMs = 0L

    // 測定中の逸脱監視(god class化を避けるため別クラスに切り出し。詳細はDeviationMonitor参照)。
    private val deviationMonitor = DeviationMonitor(ABORT_SUSTAIN_MS, DEVIATION_BUDGET_MS)

    // AE/AWB/AFロック(H2対策、別クラスに切り出し。詳細はAeAwbLocker参照)。
    // lock()はメインスレッド(jobコルーチン)から1回だけ呼ばれる。
    private val aeAwbLocker = AeAwbLocker()
    @Volatile private var hasHandledMeasureStart = false

    // 撮影品質の平滑化(別クラスに切り出し。詳細はQualityEmaTracker参照)。
    // 解析スレッド内のみで読み書きする。
    private val qualityTracker = QualityEmaTracker(QUALITY_EMA_ALPHA)

    /** 有効フレーム数（roi_valid=1 のもの）をスレッドセーフに取得 */
    private fun validFrameCount(): Int = validFrames.get()

    fun start() {
        startTimeMs = System.currentTimeMillis()
        synchronized(signalLock) { signal.clear(); poseSignal.clear() }
        validFrames.set(0)
        qualityTracker.reset()
        gatePassed = false; gateGoodSinceMs = 0L; restBadSinceMs = 0L
        deviationMonitor.reset()
        hasHandledMeasureStart = false
        aeAwbLocker.reset()
        _state.value = CaptureState()
        // GPU デリゲートのスレッド安全性のため、推論と同じスレッドで初期化する
        analysisExecutor.execute { extractor = FaceRoiExtractor(context) }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            val analysisBuilder = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            // H2対策: ロック実行時に直前のAWBゲイン・合焦距離を渡すための観測
            // (CONTROL_AF_MODE_OFFはLENS_FOCUS_DISTANCEを明示しないと無限遠にジャンプし
            // 得るため)。ロックの有無に関わらず値だけ拾っておく。
            Camera2Interop.Extender(analysisBuilder).setSessionCaptureCallback(aeAwbLocker.captureCallback)
            imageAnalysis = analysisBuilder.build().also { analysis ->
                analysis.setAnalyzer(analysisExecutor) { proxy -> processFrame(proxy) }
            }
            cameraProvider.unbindAll()
            val camera = cameraProvider.bindToLifecycle(
                lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, imageAnalysis,
            )
            aeAwbLocker.bind(camera.cameraControl)
        }, ContextCompat.getMainExecutor(context))

        // 状態更新コルーチン（メインスレッド）
        job = scope.launch {
            val totalSec = durationSec.toDouble()
            val maxExtSec = if (autoExtend) autoExtendSec.toDouble() else 0.0

            while (isActive) {
                // ── ゲート: 撮影条件が整うまでカウントダウンを始めない ──────────────
                // 撮影条件で成否がほぼ決まる(同一心拍帯でも成功率10%↔75%)ため、条件が悪い
                // まま測定時間を使うのは無駄。良好状態がGATE_STABLE_MS続いたらRESTへ進む。
                if (!gatePassed) {
                    val st = _state.value
                    // readyToStart = 問題がない かつ 判定材料(3領域の輝度)が揃っている。
                    // acceptableだけで判定すると、顔は検出できてもROIが小さすぎて全チェックが
                    // スキップされた状態(=品質情報ゼロ)でも通ってしまう。
                    val good = st.faceDetected && st.quality.readyToStart
                    val now = System.currentTimeMillis()
                    if (good) {
                        if (gateGoodSinceMs == 0L) gateGoodSinceMs = now
                    } else {
                        gateGoodSinceMs = 0L
                    }
                    val stable = if (gateGoodSinceMs == 0L) 0L else now - gateGoodSinceMs

                    if (stable >= GATE_STABLE_MS) {
                        // 測定開始。startTimeMsをここで作り直すことで、待機中に経過した時間は
                        // elapsed(=processFrame/この後の算出とも共通の基準)に含まれなくなる。
                        // gatePassedより先に書く: どちらも@Volatileなので、解析スレッドが
                        // gatePassed=trueを観測した時点でこのstartTimeMsの更新も必ず見える
                        // (JMMのvolatile書き込み順序保証)。
                        startTimeMs = now
                        gatePassed = true
                    } else {
                        _state.update { it.copy(phase = Phase.WAITING, gateStableMs = stable) }
                        delay(100)
                        continue
                    }
                }

                val elapsed = (System.currentTimeMillis() - startTimeMs) / 1000.0
                val validCount = validFrameCount()
                val needsExtension = autoExtend && validCount < Config.MIN_VALID_FRAMES

                val phase = when {
                    elapsed < restPhaseSec                                  -> Phase.REST
                    elapsed < totalSec                                      -> Phase.MEASURE
                    needsExtension && elapsed < totalSec + maxExtSec        -> Phase.EXTENDING
                    else                                                    -> Phase.DONE
                }

                // ── 安静フェーズ中の後退: 条件が崩れたら待機へ戻す ─────────────────
                // ここを監視していないと「緑になった直後・カウントダウン前に顔を外す」で
                // 素通りしてしまう。安静フェーズはまだ「準備中」なので、中断ではなく待機へ
                // 戻してやり直すのが自然。開始判定と同じ厳しさ(GATE)で見る。
                if (phase == Phase.REST && !_state.value.quality.readyToStart) {
                    if (restBadSinceMs == 0L) {
                        restBadSinceMs = System.currentTimeMillis()
                    } else if (System.currentTimeMillis() - restBadSinceMs >= REST_REVERT_MS) {
                        gatePassed = false
                        gateGoodSinceMs = 0L
                        restBadSinceMs = 0L
                        deviationMonitor.reset()
                        _state.update { it.copy(phase = Phase.WAITING, gateStableMs = 0L) }
                        delay(100)
                        continue
                    }
                } else {
                    restBadSinceMs = 0L
                }

                // REST→MEASURE遷移の瞬間にAE/AWB/AFを固定する(H2対策)。安静フェーズの間に
                // カメラの自動調整を収束させておき、測定本体では値を変動させない。
                if (!hasHandledMeasureStart && (phase == Phase.MEASURE || phase == Phase.EXTENDING)) {
                    hasHandledMeasureStart = true
                    aeAwbLocker.lock()
                }

                // ── 測定中の逸脱監視: 緩い判定を一定時間逸脱し続けたら中断 ────────────
                if (phase == Phase.MEASURE || phase == Phase.EXTENDING) {
                    val st = _state.value
                    val reason = deviationMonitor.check(System.currentTimeMillis(), st.faceDetected, st.qualityMonitor)
                    if (reason != null) {
                        _state.update { it.copy(phase = Phase.ABORTED, abortReason = reason) }
                        stopCameraOnly()
                        break
                    }
                }

                val extRemaining = if (phase == Phase.EXTENDING)
                    (totalSec + maxExtSec - elapsed).coerceAtLeast(0.0) else 0.0

                _state.update {
                    it.copy(
                        phase = phase,
                        elapsed = elapsed,
                        total = totalSec,
                        extendRemaining = extRemaining,
                        deviationTotalMs = deviationMonitor.deviationTotalMs,
                        deviatingNow = deviationMonitor.deviatingNow,
                    )
                }
                if (phase == Phase.DONE) break
                delay(100)
            }
        }
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun processFrame(proxy: ImageProxy) {
        proxy.image ?: run { proxy.close(); return }
        // gatePassedを先に読むことで(下のstartTimeMs読み出しより前)、「ゲート通過は見えて
        // いるのにstartTimeMsはまだ更新前」という順序の逆転が起きない(JMMのvolatile読み書き
        // 順序保証。start()側でstartTimeMs→gatePassedの順に書いているのと対になる)。
        val gateWasPassed = gatePassed
        val elapsed = (System.currentTimeMillis() - startTimeMs) / 1000.0
        val hardLimit = durationSec.toDouble() + (if (autoExtend) autoExtendSec else 0)
        // 待機中(ゲート未通過)は打ち切らない。ゲート通過後だけ測定長で打ち切る。
        if (gateWasPassed && elapsed >= hardLimit) { proxy.close(); return }

        var raw: Bitmap? = null
        var rotated: Bitmap? = null
        var bitmap: Bitmap? = null
        try {
            raw = proxy.toBitmap()
            val rotDeg = proxy.imageInfo.rotationDegrees
            rotated = if (rotDeg != 0) {
                val m = Matrix().apply { postRotate(rotDeg.toFloat()) }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
            } else raw
            // アスペクト比を維持したまま高さ 640px に縮小して MediaPipe の推論を高速化
            val maxH = 640
            bitmap = if (rotated.height > maxH) {
                val s = maxH.toFloat() / rotated.height
                Bitmap.createScaledBitmap(rotated, (rotated.width * s).toInt(), maxH, false)
            } else rotated

            val sample = extractor?.process(bitmap, drawOverlay = true)
            if (sample != null) {
                // 待機中(ゲート未通過)は信号を蓄積しない。条件が整わないまま長時間待たれた
                // 場合にバッファが無制限に伸びるのを防ぐ(どうせゲート通過時のstartTimeMs
                // リセットで、それ以前の時間軸は使われなくなる)。品質評価は下で毎フレーム
                // 行うので待機中の判定には影響しない。
                if (gateWasPassed) {
                    val roiValid = if (sample.valid) 1.0 else 0.0
                    val poseValid = if (sample.poseValid) 1.0 else 0.0
                    synchronized(signalLock) {
                        signal.add(doubleArrayOf(elapsed, sample.r, sample.g, sample.b, roiValid))
                        poseSignal.add(doubleArrayOf(
                            elapsed, sample.noseX, sample.noseY,
                            sample.pitch, sample.yaw, sample.roll, poseValid,
                        ))
                    }
                    if (sample.valid) validFrames.incrementAndGet()
                }
                // 撮影品質は指数移動平均で平滑化してから状態へ載せる。生の毎フレーム値だと
                // サジェスト文が点滅して読めなくなるため。
                qualityTracker.update(sample)
                val gateAssessment = qualityTracker.assess(CaptureQuality.Thresholds.GATE)
                val monitorAssessment = qualityTracker.assess(CaptureQuality.Thresholds.MONITOR)
                val bmW = bitmap.width
                val bmH = bitmap.height
                _state.update {
                    it.copy(
                        faceDetected = sample.faceDetected,
                        allLandmarks = sample.allLandmarks,
                        bitmapWidth = bmW,
                        bitmapHeight = bmH,
                        quality = gateAssessment,
                        qualityMonitor = monitorAssessment,
                    )
                }
            }
        } catch (_: Throwable) {  // Error(OOM等) も含めてキャッチしてクラッシュを防ぐ
        } finally {
            // 中間ビットマップを解放してネイティブヒープの逼迫を防ぐ（別インスタンスのみ）
            try { if (bitmap != null && bitmap !== rotated) bitmap.recycle() } catch (_: Throwable) {}
            try { if (rotated != null && rotated !== raw) rotated.recycle() } catch (_: Throwable) {}
            try { raw?.recycle() } catch (_: Throwable) {}
            proxy.close()
        }
    }

    /**
     * ユーザーが「中断」を押した場合。[Phase.ABORTED]にするが[CaptureState.abortReason]はnullの
     * ままにして、自動中断(逸脱検知)と区別する。UIはreasonがnullなら「逸脱で中止」の文言を出さない。
     */
    fun abort() {
        _state.update { it.copy(phase = Phase.ABORTED, abortReason = null) }
        stop()
    }

    /**
     * カメラ側だけ止める。jobコルーチン**の中から**呼ぶ用(自動中断時)。
     * [stop]は`job.cancel()`を含むので、job自身の中から呼ぶと自分をキャンセルすることになり
     * 意図が分かりにくい。ここではjobは呼び出し側が`break`で終える。
     */
    private fun stopCameraOnly() {
        imageAnalysis?.clearAnalyzer()
        aeAwbLocker.unlock()
        val ex = extractor
        extractor = null
        try {
            analysisExecutor.execute { try { ex?.close() } catch (_: Throwable) {} }
        } catch (_: Throwable) {
            try { ex?.close() } catch (_: Throwable) {}
        }
        analysisExecutor.shutdown()
    }

    fun stop() {
        job?.cancel()
        // 新規フレームの投入を止める。既に投入済みのフレーム処理は解析スレッド上で継続中の可能性がある
        imageAnalysis?.clearAnalyzer()
        // AE/AWB/AFロックを解除する(次回セッションを汚さないための後始末)。
        aeAwbLocker.unlock()
        // close は解析スレッド上で（処理中フレームの後に FIFO 順で）実行し、
        // ネイティブメモリの use-after-free クラッシュを防ぐ
        val ex = extractor
        extractor = null
        try {
            analysisExecutor.execute {
                try { ex?.close() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
            try { ex?.close() } catch (_: Throwable) {}
        }
        analysisExecutor.shutdown()
    }
}
