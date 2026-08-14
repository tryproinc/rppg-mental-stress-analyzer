package com.example.hrv.ui.result

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hrv.MeasureState
import com.example.hrv.core.HrStabilityAnalyzer
import com.example.hrv.core.MeasurementRecord
import com.example.hrv.core.RELIABILITY_PULSE_SNR_GATE
import com.example.hrv.data.defaultReliabilityLevels
import com.example.hrv.data.defaultResultLevels
import com.example.hrv.data.pickIcon
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

@Composable
fun ResultScreen(
    measureState: StateFlow<MeasureState>,
    onBack: () -> Unit,
) {
    val state by measureState.collectAsState()

    when (val s = state) {
        is MeasureState.Analyzing -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text("解析中…", fontSize = 18.sp)
                }
            }
        }
        is MeasureState.Error -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Text("エラー", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(s.message)
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = onBack) { Text("戻る") }
                }
            }
        }
        is MeasureState.Done -> ResultContent(record = s.record, onBack = onBack)
        else -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun ResultContent(record: MeasurementRecord, onBack: () -> Unit) {
    val resultLevels = defaultResultLevels()
    val reliabilityLevels = defaultReliabilityLevels()
    val resultIcon = resultLevels.pickIcon(record.resultScore)
    val reliabilityIcon = reliabilityLevels.pickIcon(record.reliabilityScore)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("測定結果", fontSize = 22.sp, fontWeight = FontWeight.Bold)

        // ── 心拍数（主指標）─────────────────────────────────────────────
        // カメラrPPGでは HR が最も信頼できるため主指標として大きく表示する。
        // HRV(RMSSD等)は同じ信号でも精度が出にくいため下部で参考値として扱う。
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("心拍数", fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        if (record.hrBpm > 0) record.hrBpm.format(1) else "--",
                        fontSize = 56.sp, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("bpm", fontSize = 20.sp,
                        modifier = Modifier.padding(bottom = 10.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }

        // ── ストレス（参考値）と信頼度を横並び ─────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ストレススコア（HRVベースの参考値）
            Card(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("ストレス（参考値）", fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(resultIcon, fontSize = 48.sp)
                    Text("${record.resultScore.roundToInt()}点",
                        fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    Text(record.resultLabel, fontSize = 16.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Cal${record.calLevel}: ${record.calLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // 信頼度スコア
            Card(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("信頼度", fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(reliabilityIcon, fontSize = 48.sp)
                    Text("${record.reliabilityScore.roundToInt()}点",
                        fontSize = 36.sp, fontWeight = FontWeight.Bold)
                    Text(record.reliabilityLabel, fontSize = 16.sp)
                    val reason = lowConfidenceReason(record)
                    if (reason != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(reason, fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // HRV 数値
        val hrvValid = record.rmssdMs > 0.0
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("HRV 数値（参考値）", fontWeight = FontWeight.Medium)
                Text("カメラ測定のHRVは参考値です。精度は照明・静止度・fpsに依存します。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                MetricRow("RMSSD",  if (hrvValid) "${record.rmssdMs.format(1)} ms" else "--")
                MetricRow("SDNN",   if (hrvValid) "${record.sdnnMs.format(1)} ms" else "--")
                MetricRow("pNN50",  if (hrvValid) "${record.pnn50Pct.format(1)} %" else "--")
                MetricRow("LF/HF",  if (hrvValid) record.lfHf.format(2) else "--")
                MetricRow("拍数",   if (record.beatCount > 0) "${record.beatCount} 拍" else "--")
                MetricRow("SNR",    "${record.snrDb.format(1)} dB")
                MetricRow("測定秒", "${record.usedSec.format(1)} 秒")
                MetricRow("測定FPS", "${record.fpsEffective.format(1)} fps")
                Spacer(Modifier.height(4.dp))
                Text("信頼度の判定根拠", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                MetricRow("脈波S/N",
                    if (record.pulseSnr > 0.0) record.pulseSnr.format(0) else "算出不可")
                MetricRow("窓間HRばらつき",
                    if (record.hrStdBpm >= 0.0) "${record.hrStdBpm.format(1)} bpm" else "算出不可")
                ExplainToggle(HRV_EXPLANATION)
            }
        }

        // 頭部動揺
        if (record.stabilityScore > 0.0) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("頭部動揺", fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    MetricRow("安定スコア", "${record.stabilityScore.roundToInt()}点 (${record.stabilityLabel})")
                    MetricRow("Pitch Jitter", "${record.pitchJitterDeg.format(1)}°")
                    MetricRow("Yaw Jitter", "${record.yawJitterDeg.format(1)}°")
                    MetricRow("Roll Jitter", "${record.rollJitterDeg.format(1)}°")
                    MetricRow("Pitch Drift", "${record.pitchDriftDeg.format(1)}°")
                    MetricRow("Yaw Drift", "${record.yawDriftDeg.format(1)}°")
                    ExplainToggle(HEAD_MOTION_EXPLANATION)
                }
            }
        }

        if (record.notes.isNotBlank()) {
            // 品質警告(信頼度低帯)は黄色背景で強調。reliabilityScoreのハードキャップと
            // 判定基準を二重管理しないよう、閾値の再実装はせずreliabilityLevelを見る。
            val isQualityWarn = !hrvValid || record.reliabilityLevel <= 1
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = if (isQualityWarn)
                    CardDefaults.cardColors(containerColor = Color(0xFFFFF3CD))
                else CardDefaults.cardColors(),
            ) {
                Row(modifier = Modifier.padding(12.dp)) {
                    Text(if (isQualityWarn) "品質警告: " else "備考: ",
                        fontWeight = FontWeight.Medium,
                        color = if (isQualityWarn) Color(0xFF856404) else MaterialTheme.colorScheme.onSurface)
                    Text(record.notes,
                        color = if (isQualityWarn) Color(0xFF856404) else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Text("完了", fontSize = 18.sp)
        }
    }
}

/** 「解説を見る」で開閉する説明文。数値カードの末尾に置く想定。 */
@Composable
private fun ExplainToggle(text: String) {
    var expanded by remember { mutableStateOf(false) }
    Spacer(Modifier.height(4.dp))
    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
        Text(if (expanded) "解説を閉じる ▲" else "解説を見る ▼", fontSize = 12.sp)
    }
    if (expanded) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val HRV_EXPLANATION = "RMSSD: 副交感神経(リラックス)活動の指標。高い(20ms以上)ほど回復力あり、" +
    "低い(10ms未満)ほど緊張・疲労気味。\n" +
    "SDNN: 心拍間隔全体のばらつき。自律神経全体の柔軟性の目安。短時間測定では参考値。\n" +
    "pNN50: 心拍間隔が50ms超変化した割合。高いほど副交感神経が活発。\n" +
    "LF/HF: 交感神経と副交感神経のバランス比。高いと緊張、低い(1〜2程度)とリラックス状態。" +
    "短時間測定では精度が低いため参考値。\n" +
    "脈波S/N・窓間HRばらつき: この測定がどれだけ信頼できるかの判定材料。脈波S/Nは" +
    "「脈波信号がノイズに埋もれていないか」、窓間HRばらつきは「測定時間内でHRの推定値が" +
    "ぶれていないか」を見ており、どちらかが基準を下回ると信頼度が「低い」帯になる。"

private const val HEAD_MOTION_EXPLANATION = "安定スコア: 測定中の頭の動きの少なさを0〜100点で表す。" +
    "高いほど信号への悪影響が少ない。\n" +
    "Jitter: 細かい揺れ(手ブレのような小刻みな動き)の大きさ。\n" +
    "Drift: 測定中にゆっくり傾いていく動き(だんだん下を向く、など)の大きさ。\n" +
    "Pitch(うなずき方向)は現在の姿勢推定モデルでは数値が不安定なため、参考表示のみで" +
    "安定スコアの計算には使っていない(Yaw/Rollのみで算出)。"

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}

private fun Double.format(digits: Int) = "%.${digits}f".format(this)

/**
 * 信頼度が低い理由を人が読める形で示す。win_std(窓間ばらつき)とpulseSnr(脈波S/N)は
 * 独立した別々の失敗検出器([com.example.hrv.core.reliabilityScore]参照)なので、
 * 該当する方だけ、両方該当すれば両方を示す。どちらにも該当しなければnull。
 */
private fun lowConfidenceReason(record: MeasurementRecord): String? {
    if (record.reliabilityLevel > 1) return null
    val reasons = buildList {
        if (record.hrStdBpm >= 0.0 && record.hrStdBpm > HrStabilityAnalyzer.DEFAULT_THRESHOLD_BPM) {
            add("HRのばらつき大")
        }
        if (record.pulseSnr > 0.0 && record.pulseSnr < RELIABILITY_PULSE_SNR_GATE) {
            add("脈波が弱い")
        }
    }
    return if (reasons.isEmpty()) null else "(${reasons.joinToString("・")})"
}
