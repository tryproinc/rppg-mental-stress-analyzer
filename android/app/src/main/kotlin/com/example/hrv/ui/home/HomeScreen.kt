package com.example.hrv.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hrv.BuildConfig
import com.example.hrv.core.Config
import com.example.hrv.core.MeasurementConfig
import com.example.hrv.data.SettingsStore
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * ホーム画面。測定ごとに毎回触る項目(ID番号・VAS自己評価・測定モード)だけに絞り、
 * 低頻度の設定(自動延長・向き・デバッグ保存)は[com.example.hrv.ui.settings.SettingsScreen]に
 * 分離している。上部の3ボタン(測定履歴・設定・このアプリについて)は常時固定表示、
 * それ以外はスクロール領域に収めている——「測定開始」ボタンも意図的にスクロール領域の
 * 最後に置き、VAS入力欄をスクロールで一度目に通してから測定を始めさせる狙い。
 */
@Composable
fun HomeScreen(
    onStart: (MeasurementConfig, Boolean) -> Unit,
    onHistory: () -> Unit = {},
    onSettings: () -> Unit = {},
    onAbout: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settingsStore = remember { SettingsStore(context) }
    var driverId by remember { mutableStateOf("") }
    var driverName by remember { mutableStateOf("") }
    var isGuest by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf("simple") }
    // 設定画面で変更する項目。ここでは読み込むだけ(編集はSettingsScreen側)。
    var autoExtend by remember { mutableStateOf(true) }
    var orientationLandscape by remember { mutableStateOf(false) }
    // 測定前VAS自己評価(0-10、初期値5)。事後解析用の付帯情報であり、測定アルゴリズムには
    // 使わない(MeasurementConfigのKDoc参照)。ゲスト測定は履歴に残らないため入力自体を省く。
    var energyVas by remember { mutableStateOf(5) }
    var stressVas by remember { mutableStateOf(5) }
    var alertnessVas by remember { mutableStateOf(5) }

    // 設定ファイルの読み込みはディスクI/Oのためメインスレッドをブロックしないよう
    // suspend版でバックグラウンド実行し、結果をComposeのstateに反映する。
    LaunchedEffect(Unit) {
        val s = settingsStore.loadAsync()
        driverId = s.lastDriverId
        autoExtend = s.autoExtend
        orientationLandscape = s.orientationLandscape
    }

    val simpleSec = Config.SIMPLE_CHECK_DEFAULT_SEC
    val normalSec = Config.NORMAL_CHECK_DEFAULT_SEC
    val canStart = isGuest || driverId.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        // 固定ヘッダー(スクロールしない): タイトル+上部3ボタン
        Text("rPPG Mental/Stress Analyzer", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onHistory) { Text("測定履歴", fontSize = 12.sp) }
            TextButton(onClick = onSettings) { Text("設定", fontSize = 12.sp) }
            TextButton(onClick = onAbout) { Text("このアプリについて", fontSize = 12.sp) }
        }
        HorizontalDivider()

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            // ゲストモード
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ゲストモード", modifier = Modifier.weight(1f))
                Switch(checked = isGuest, onCheckedChange = { isGuest = it })
            }

            if (!isGuest) {
                OutlinedTextField(
                    value = driverId,
                    onValueChange = { driverId = it },
                    label = { Text("ID番号 *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                )
                OutlinedTextField(
                    value = driverName,
                    onValueChange = { driverName = it },
                    label = { Text("氏名（任意）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                HorizontalDivider()

                // 測定前VAS自己評価。事後の相関解析用の付帯情報であることを明示する。
                Text("今の自己評価（測定前・事後解析用）", fontWeight = FontWeight.Medium)
                VasSlider(
                    title = "元気度", loLabel = "疲れ", hiLabel = "元気",
                    value = energyVas, onValueChange = { energyVas = it },
                )
                VasSlider(
                    title = "ストレス度", loLabel = "なし", hiLabel = "高ストレス",
                    value = stressVas, onValueChange = { stressVas = it },
                )
                VasSlider(
                    title = "覚醒度", loLabel = "ぼんやり", hiLabel = "ぱっちり",
                    value = alertnessVas, onValueChange = { alertnessVas = it },
                )
            }

            // 測定モード
            Text("測定モード", fontWeight = FontWeight.Medium)
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = mode == "simple", onClick = { mode = "simple" })
                    Column(modifier = Modifier.padding(start = 8.dp)) {
                        Text("かんたん測定（${simpleSec}秒）")
                        Text(
                            // 実際には通常測定と同じHRV解析・信頼度スコアを算出している
                            // (RppgProcessor.compute呼び出しはmode共通で常にmode="hrv")。
                            // 測定時間が短い分、拍数・秒数比が下がり信頼度スコアが
                            // 出づらいだけなので、その実態に合わせた説明にする。
                            "短時間でHR・HRVを算出（時間が短く参考値程度）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = mode == "normal", onClick = { mode = "normal" })
                    Column(modifier = Modifier.padding(start = 8.dp)) {
                        Text("通常測定（${normalSec}秒）")
                        Text(
                            "HRV完全解析 + 信頼度スコア",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 「測定開始」ボタンをあえてスクロール領域の最後に置く。固定表示だと
            // VAS入力欄を一度もスクロールで見ないまま測定を始められてしまうため。
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    val durSec = if (mode == "simple") simpleSec.toDouble() else normalSec.toDouble()
                    if (!isGuest && driverId.isNotBlank()) {
                        scope.launch {
                            settingsStore.saveAsync(settingsStore.loadAsync().copy(lastDriverId = driverId.trim()))
                        }
                    }
                    onStart(
                        MeasurementConfig(
                            mode = mode,
                            durationSec = durSec,
                            isGuest = isGuest,
                            driverId = if (isGuest) null else driverId.trim(),
                            driverName = driverName.trim(),
                            autoExtend = autoExtend,
                            energyVas = energyVas, stressVas = stressVas, alertnessVas = alertnessVas,
                        ),
                        orientationLandscape,
                    )
                },
                enabled = canStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Text("測定開始", fontSize = 18.sp)
            }

            // 「今開いているアプリが正しいビルドか分からない」への対処。タップ不要で
            // 確認できる簡易表示(詳細はこのアプリについて画面)。
            Text(
                "v${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA})",
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** VAS自己評価用の0-10段階スライダー(初期値5)。両端に低い方/高い方のラベルを表示する。 */
@Composable
private fun VasSlider(
    title: String,
    loLabel: String,
    hiLabel: String,
    value: Int,
    onValueChange: (Int) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text("$value", fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt()) },
            valueRange = 0f..10f,
            // steps = 0〜10の間にある中間の目盛り数(1〜9の9個)。両端の0・10は含めない。
            steps = 9,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(loLabel, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(hiLabel, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
