package com.example.hrv.ui.measure

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.hrv.core.MeasurementConfig
import com.example.hrv.cv.LiveCaptureManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

// ── MediaPipe 接続線リスト ──────────────────────────────────────────────────
private val FACE_CONNECTIONS = intArrayOf(
    // 顔輪郭
    10,338, 338,297, 297,332, 332,284, 284,251, 251,389, 389,356, 356,454,
    454,323, 323,361, 361,288, 288,397, 397,365, 365,379, 379,378, 378,400,
    400,377, 377,152, 152,148, 148,176, 176,149, 149,150, 150,136, 136,172,
    172,58,  58,132,  132,93,  93,234,  234,127, 127,162, 162,21,  21,54,
    54,103,  103,67,  67,109,  109,10,
    // 左目
    263,249, 249,390, 390,373, 373,374, 374,380, 380,381, 381,382, 382,362,
    362,398, 398,384, 384,385, 385,386, 386,387, 387,388, 388,466, 466,263,
    // 右目
    33,7,    7,163,   163,144, 144,145, 145,153, 153,154, 154,155, 155,133,
    133,173, 173,157, 157,158, 158,159, 159,160, 160,161, 161,246, 246,33,
    // 左眉
    276,283, 283,282, 282,295, 295,285, 300,293, 293,334, 334,296, 296,336,
    // 右眉
    46,53,   53,52,   52,65,   65,55,   70,63,   63,105,  105,66,  66,107,
    // 唇・外側
    61,146,  146,91,  91,181,  181,84,  84,17,   17,314,  314,405, 405,321,
    321,375, 375,291, 61,185,  185,40,  40,39,   39,37,   37,0,    0,267,
    267,269, 269,270, 270,409, 409,291,
    // 唇・内側
    78,95,   95,88,   88,178,  178,87,  87,14,   14,317,  317,402, 402,318,
    318,324, 324,308, 78,191,  191,80,  80,81,   81,82,   82,13,   13,312,
    312,311, 311,310, 310,415, 415,308,
    // 左虹彩
    474,475, 475,476, 476,477, 477,474,
    // 右虹彩
    469,470, 470,471, 471,472, 472,469,
    // 鼻筋・鼻翼
    168,6,   6,197,   197,195, 195,5,   5,4,     4,1,     1,19,    19,94,   94,2,
    98,97,   97,2,    2,326,   326,327,
    48,115,  115,220, 220,45,  45,4,
    275,440, 440,344, 344,278,
    // テッセレーション内部（主要エッジ）
    9,336,   336,337, 337,151, 151,9,
    10,9,    9,8,     8,168,
    107,66,  66,105,  105,63,  63,70,
    336,296, 296,334, 334,293, 293,300,
    55,65,   52,53,   285,295, 282,283,
    111,117, 117,118, 118,119, 119,120,
    340,346, 346,347, 347,348, 348,349,
    50,117,  280,346, 187,123, 411,352,
    27,28,   28,56,   56,190,  257,258,  258,286, 286,414,
    1,0,     0,11,    11,12,   12,13,    13,14,   14,15,   15,16,
    0,17,    17,18,   18,200,  200,199,  199,175, 175,152,
    234,93,  93,132,  132,58,  58,172,
    51,3,    3,196,   196,122, 122,6,
    281,352, 363,440,
)

// ── 単音再生ヘルパー(完了音・25秒合図音で共用) ────────────────────────────────
private const val BEEP_SAMPLE_RATE = 44100

private fun beepSineWave(freq: Double, durationMs: Int): ShortArray {
    val n = BEEP_SAMPLE_RATE * durationMs / 1000
    val fadeLen = n / 8
    return ShortArray(n) { i ->
        val fade = when {
            i < fadeLen     -> i.toDouble() / fadeLen
            i > n - fadeLen -> (n - i).toDouble() / fadeLen
            else            -> 1.0
        }
        (Short.MAX_VALUE * 0.7 * sin(2.0 * PI * i * freq / BEEP_SAMPLE_RATE) * fade)
            .toInt().toShort()
    }
}

/** 例外発生時にAudioTrackがrelease()されずリークするのを防ぐためtry/finallyで囲む。 */
private fun playNote(freq: Double, durationMs: Int) {
    val buf = beepSineWave(freq, durationMs)
    val bufBytes = buf.size * 2
    val minBuf = AudioTrack.getMinBufferSize(
        BEEP_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
    )
    val at = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(BEEP_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
        )
        .setBufferSizeInBytes(maxOf(bufBytes, minBuf))
        .setTransferMode(AudioTrack.MODE_STATIC)
        .build()
    try {
        at.write(buf, 0, buf.size)
        at.play()
        Thread.sleep(durationMs.toLong() + 50)
        at.stop()
    } finally {
        at.release()
    }
}

// ── 完了音（ピンポン） ──────────────────────────────────────────────────────
private suspend fun playDingDong() = withContext(Dispatchers.IO) {
    try {
        playNote(880.0, 220)   // ピン（A5）
        Thread.sleep(80)
        playNote(660.0, 320)   // ポン（E5）
    } catch (_: Exception) {}
}

// ── 測定カウントダウン開始時の短い合図音 ────────────────────────────────────
// REST→MEASUREへ遷移する瞬間(=カウントダウン表示が「25秒」から始まる瞬間、安静
// フェーズが終わり実効測定区間が始まった瞬間)に1回だけ鳴らす。完了音(playDingDong)
// とは別で、「ここから数える測定が始まった」ことを知らせる。
private suspend fun playShortBeep() = withContext(Dispatchers.IO) {
    try {
        playNote(1046.5, 120)   // ぴっ（C6、短音）
    } catch (_: Exception) {}
}

// ── メイン Composable ────────────────────────────────────────────────────────
@Composable
fun MeasureScreen(
    config: MeasurementConfig,
    onDone: (signal: List<DoubleArray>, pose: List<DoubleArray>) -> Unit,
    onAbort: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    if (!hasCameraPermission) {
        LaunchedEffect(Unit) { permissionLauncher.launch(Manifest.permission.CAMERA) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("カメラ権限が必要です")
                Spacer(Modifier.height(16.dp))
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("権限を許可する")
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onAbort) { Text("戻る") }
            }
        }
        return
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val previewView = remember { PreviewView(context) }
    val manager = remember(config) {
        LiveCaptureManager(
            context        = context,
            lifecycleOwner = lifecycleOwner,
            previewView    = previewView,
            durationSec    = config.durationSec.roundToInt(),
            restPhaseSec   = config.restPhaseSec,
            autoExtend     = config.autoExtend,
            autoExtendSec  = config.autoExtendSec,
        )
    }

    val captureState by manager.state.collectAsState()

    // 直前のフェーズを覚えておき、REST→MEASUREの遷移(=カウントダウン表示が「25秒」から
    // 始まる瞬間、つまり実効測定が始まった瞬間)を検知する。
    var previousPhase by remember { mutableStateOf(captureState.phase) }

    // カウントダウン開始の短い合図音 → (完了なら)ピンポン音 → データ引き渡し。
    LaunchedEffect(captureState.phase) {
        val prev = previousPhase
        previousPhase = captureState.phase
        if (prev == LiveCaptureManager.Phase.REST &&
            captureState.phase == LiveCaptureManager.Phase.MEASURE
        ) {
            playShortBeep()
        }
        if (captureState.phase == LiveCaptureManager.Phase.DONE) {
            playDingDong()
            manager.stop()
            onDone(manager.snapshotSignal(), manager.snapshotPose())
        }
    }

    // 逸脱による自動中断の場合のみ、理由を数秒見せてから設定画面へ戻す(データは保存しない
    // — 逸脱している時点で比較対象にならないため)。ユーザーが「中断」ボタンを押した場合は
    // abortReasonがnullで、そちらはボタンのonClickがonAbort()を即座に呼ぶのでここでは
    // 何もしない(二重に呼ばないよう区別する)。
    LaunchedEffect(captureState.phase) {
        if (captureState.phase == LiveCaptureManager.Phase.ABORTED && captureState.abortReason != null) {
            delay(2500)
            onAbort()
        }
    }

    DisposableEffect(manager) {
        manager.start()
        onDispose { manager.stop() }
    }

    Box(Modifier.fillMaxSize()) {
        // カメラプレビュー
        // keepScreenOn: 測定中(このViewが表示中)は画面を消灯させない。
        // 画面が暗くなると照明が減り信号品質が落ちるうえ、測定が中断される恐れがあるため。
        AndroidView(
            factory = { previewView.apply { keepScreenOn = true } },
            modifier = Modifier.fillMaxSize(),
        )

        // オーバーレイ Canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx: Float; val cy: Float; val rx: Float; val ry: Float
            if (isLandscape) {
                cx = size.width / 2f; cy = size.height / 2f
                ry = (size.height * 0.44f).coerceAtMost(size.height / 2f - 8.dp.toPx())
                rx = (size.height * 0.36f).coerceAtMost(size.width / 2f - 8.dp.toPx())
            } else {
                cx = size.width / 2f; cy = size.height * 0.38f
                rx = (size.width * 0.40f).coerceAtMost(size.width / 2f - 8.dp.toPx())
                ry = (size.height * 0.30f).coerceAtMost(cy - 8.dp.toPx())
            }
            val ovalColor = if (captureState.faceDetected) Color(0xFF00CC44) else Color(0xFFCC3300)
            drawOval(
                color = ovalColor,
                topLeft = Offset(cx - rx, cy - ry),
                size = Size(rx * 2, ry * 2),
                style = Stroke(width = 4.dp.toPx()),
            )

            val landmarks = captureState.allLandmarks
            if (landmarks.size >= 468) {
                drawFaceMesh(
                    landmarks, size.width, size.height,
                    captureState.bitmapWidth.toFloat(),
                    captureState.bitmapHeight.toFloat(),
                )
            }
        }

        // 上部情報バー
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            when (captureState.phase) {
                // 撮影条件が整うまで待機。カウントダウンはまだ始まらない
                // (条件で成否がほぼ決まるため、悪条件のまま測定時間を使わせない)。
                LiveCaptureManager.Phase.WAITING -> {
                    Text(
                        "撮影条件を確認中 — 条件が整うと測定が始まります",
                        color = Color.White, fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    if (!captureState.faceDetected) {
                        Text(
                            "⚠ 顔を楕円内に合わせてください",
                            color = Color(0xFFFFCC00), fontSize = 16.sp, fontWeight = FontWeight.Medium,
                        )
                    } else if (!captureState.quality.hasFullData) {
                        // 顔は検出できているが額・両頬のいずれかが十分な面積で取れていない。
                        // この状態は各品質チェックがスキップされるため「問題なし」に見えてしまうので、
                        // 判定材料がないこと自体を明示して開始させない。
                        Text(
                            "⚠ 顔の一部しか捉えられていません。カメラに近づき、正面を向いてください",
                            color = Color(0xFFFFCC00), fontSize = 16.sp, fontWeight = FontWeight.Medium,
                        )
                    } else {
                        val issues = captureState.quality.suggestions
                        if (issues.isEmpty()) {
                            Text(
                                "✓ 条件OK — このまま静止してください",
                                color = Color(0xFF66DD88), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                            )
                            LinearProgressIndicator(
                                progress = {
                                    (captureState.gateStableMs.toFloat() /
                                        LiveCaptureManager.GATE_STABLE_MS).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                color = Color(0xFF66DD88),
                                trackColor = Color.White.copy(alpha = 0.3f),
                            )
                        } else {
                            issues.forEach { msg ->
                                Text(
                                    "⚠ $msg",
                                    color = Color(0xFFFFCC00), fontSize = 16.sp, fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
                LiveCaptureManager.Phase.REST -> {
                    Text("安静フェーズ — そのまま静止してください",
                        color = Color.White, fontSize = 14.sp)
                    val issues = captureState.quality.suggestions
                    if (issues.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        issues.forEach { msg ->
                            Text(
                                "⚠ $msg",
                                color = Color(0xFFFFCC00), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
                // 測定中に緩い判定を逸脱し続けた場合の中断(再測定を促す)。
                LiveCaptureManager.Phase.ABORTED -> {
                    Text(
                        "測定を中止しました",
                        color = Color(0xFFFF6666), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    )
                    captureState.abortReason?.let {
                        Spacer(Modifier.height(4.dp))
                        Text("理由: $it", color = Color(0xFFFFCC00), fontSize = 15.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("もう一度測定してください", color = Color.White, fontSize = 14.sp)
                }
                LiveCaptureManager.Phase.MEASURE -> {
                    val remaining = (captureState.total - captureState.elapsed).coerceAtLeast(0.0)
                    Text("測定中", color = Color.White, fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("${remaining.roundToInt()} 秒",
                        color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(
                        progress = {
                            (1.0 - remaining / (captureState.total - config.restPhaseSec)
                                .coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        color = Color(0xFF00CC44),
                        trackColor = Color.White.copy(alpha = 0.3f),
                    )
                    // 逸脱の即時フィードバック。短い逸脱の繰り返しでも累積で中止になるため、
                    // 「あと何秒で中止」を出して被験者がその場で直せるようにする。
                    val budgetMs = LiveCaptureManager.DEVIATION_BUDGET_MS
                    val budgetLeft = (budgetMs - captureState.deviationTotalMs) / 1000.0
                    if (captureState.deviatingNow) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "⚠ 姿勢/条件が崩れています(あと %.1f 秒で中止)".format(budgetLeft.coerceAtLeast(0.0)),
                            color = Color(0xFFFF6666), fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        )
                    } else if (captureState.deviationTotalMs > 0L) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "逸脱の累積 %.1f 秒 / 上限 %.1f 秒".format(
                                captureState.deviationTotalMs / 1000.0, budgetMs / 1000.0,
                            ),
                            color = Color(0xFFFFCC00), fontSize = 13.sp,
                        )
                    }
                }
                LiveCaptureManager.Phase.EXTENDING -> {
                    val extRem = captureState.extendRemaining
                    Text("サンプル不足のため延長中",
                        color = Color(0xFFFFCC00), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(4.dp))
                    Text("延長残り ${extRem.roundToInt()} 秒",
                        color = Color(0xFFFFCC00), fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(
                        progress = {
                            (1.0 - extRem / config.autoExtendSec.toDouble())
                                .toFloat().coerceIn(0f, 1f)
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        color = Color(0xFFFFCC00),
                        trackColor = Color.White.copy(alpha = 0.3f),
                    )
                }
                else -> {}
            }
        }

        // 顔検出インジケーター
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 80.dp)
                .background(Color.Black.copy(0.5f), MaterialTheme.shapes.small)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val faceColor = if (captureState.faceDetected) Color(0xFF00CC44) else Color(0xFFCC3300)
            Canvas(Modifier.size(10.dp)) { drawCircle(faceColor) }
            Spacer(Modifier.width(6.dp))
            Text(
                if (captureState.faceDetected) "顔検出OK" else "顔未検出",
                color = Color.White, fontSize = 12.sp,
            )
        }

        // 中断ボタン
        Button(
            onClick = { manager.abort(); onAbort() },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xAACC3300)),
        ) {
            Text("中断", fontSize = 16.sp)
        }
    }
}

// ── フェイスメッシュ描画 ─────────────────────────────────────────────────────
private fun DrawScope.drawFaceMesh(
    landmarks: List<Pair<Float, Float>>,
    canvasW: Float, canvasH: Float,
    bitmapW: Float, bitmapH: Float,
) {
    // PreviewView の FILL_CENTER (cover) と同じ座標変換を適用する
    // 分析ビットマップが 480×640 (4:3) でも 360×640 (9:16) でも正しく重なる
    val bW = if (bitmapW > 0f) bitmapW else canvasW
    val bH = if (bitmapH > 0f) bitmapH else canvasH
    val scale = maxOf(canvasW / bW, canvasH / bH)
    val scaledW = bW * scale
    val scaledH = bH * scale
    val offX = (canvasW - scaledW) / 2f
    val offY = (canvasH - scaledH) / 2f

    val lineColor = Color(0x9900FF88)
    val dotColor  = Color(0xFF00FF88)
    val lineW     = 1.dp.toPx()
    val dotR      = 1.5.dp.toPx()

    var i = 0
    while (i + 1 < FACE_CONNECTIONS.size) {
        val a = FACE_CONNECTIONS[i]; val b = FACE_CONNECTIONS[i + 1]
        if (a < landmarks.size && b < landmarks.size) {
            val (ax, ay) = landmarks[a]; val (bx, by) = landmarks[b]
            val p1 = Offset(ax * scaledW + offX, ay * scaledH + offY)
            val p2 = Offset(bx * scaledW + offX, by * scaledH + offY)
            drawLine(lineColor, p1, p2, lineW)
        }
        i += 2
    }
    for ((x, y) in landmarks) {
        drawCircle(dotColor, dotR, Offset(x * scaledW + offX, y * scaledH + offY))
    }
}
