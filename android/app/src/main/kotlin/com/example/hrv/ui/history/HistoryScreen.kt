package com.example.hrv.ui.history

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.hrv.data.ResearchExporter
import com.example.hrv.data.SessionEntity
import kotlin.math.roundToInt

/**
 * 過去の測定履歴一覧+CSVエクスポート。ゲスト測定は保存されないため
 * (`SessionRepository.saveSession`参照)、ここに出るのはID番号登録済みの測定のみ。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: HistoryViewModel = viewModel()
    val profiles by vm.profiles.collectAsState()
    val selectedDriverId by vm.selectedDriverId.collectAsState()
    val sessions by vm.sessions.collectAsState()
    var menuExpanded by remember { mutableStateOf(false) }
    var showDeleteAllDialog by remember { mutableStateOf(false) }
    var showResearchSendDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("測定履歴") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                    }
                },
                actions = {
                    // アイコンだけだと「共有」なのか分かりづらいため、CSVの文字を出す
                    // (共有(FileProvider経由のACTION_SEND)自体の仕様は変更なし)。
                    TextButton(
                        onClick = {
                            vm.exportCsv { file ->
                                val uri = FileProvider.getUriForFile(
                                    context, "${context.packageName}.fileprovider", file,
                                )
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/csv"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, "履歴CSVを共有"))
                            }
                        },
                        enabled = sessions.isNotEmpty(),
                    ) {
                        Text("CSV", fontWeight = FontWeight.Bold)
                    }
                    // 研究用送信: 通常のCSV共有(宛先自由・平文)とは別に、研究担当者宛てに
                    // 暗号化した上で送る専用の導線。既存のCSV共有はそのまま残す。
                    TextButton(
                        onClick = { showResearchSendDialog = true },
                        enabled = sessions.isNotEmpty(),
                    ) {
                        Text("研究用送信")
                    }
                    // ID番号・生体由来の測定値を保存し続ける以上、まとめて削除する手段も必要
                    // (個別削除はSessionRow側、こちらは選択中ドライバーの全件+プロフィール削除)。
                    TextButton(
                        onClick = { showDeleteAllDialog = true },
                        enabled = sessions.isNotEmpty(),
                    ) {
                        Text("全削除", color = MaterialTheme.colorScheme.error)
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).padding(16.dp)) {
            if (profiles.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "履歴がまだありません。ゲストモードを使わずに測定すると、" +
                            "ここに記録が残ります。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@Column
            }

            ExposedDropdownMenuBox(
                expanded = menuExpanded,
                onExpandedChange = { menuExpanded = it },
            ) {
                OutlinedTextField(
                    value = selectedDriverId ?: "",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("ID番号") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuExpanded) },
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    profiles.forEach { p ->
                        DropdownMenuItem(
                            text = { Text(if (p.name.isBlank()) p.driverId else "${p.driverId}（${p.name}）") },
                            onClick = {
                                vm.selectDriver(p.driverId)
                                menuExpanded = false
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (sessions.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("このドライバーの測定記録はまだありません。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sessions, key = { it.sessionId }) { session ->
                        SessionRow(session, onDelete = { vm.deleteSession(session.sessionId) })
                    }
                }
            }
        }
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = { Text("このドライバーの記録をすべて削除しますか？") },
            text = {
                Text(
                    "ID番号「${selectedDriverId ?: ""}」の測定記録（${sessions.size}件）を" +
                        "すべて削除します。この操作は取り消せません。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteAllForSelectedDriver()
                    showDeleteAllDialog = false
                }) { Text("削除する", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllDialog = false }) { Text("キャンセル") }
            },
        )
    }

    if (showResearchSendDialog) {
        ResearchSendDialog(
            onDismiss = { showResearchSendDialog = false },
            onSend = { ageText, genderLabel, commentText ->
                vm.exportResearchZip(ageText, genderLabel, commentText) { file ->
                    val uri = FileProvider.getUriForFile(
                        context, "${context.packageName}.fileprovider", file,
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_EMAIL, arrayOf(ResearchExporter.RECIPIENT_EMAIL))
                        putExtra(Intent.EXTRA_SUBJECT, "rPPG Mental/Stress Analyzer 測定データ(研究用)")
                        putExtra(
                            Intent.EXTRA_TEXT,
                            "測定データを添付します(パスワード付きZip。パスワードは別途確認)。",
                        )
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "研究用データを送信"))
                }
                showResearchSendDialog = false
            },
        )
    }
}

/**
 * 研究送信前の同意確認・年齢/性別/コメント入力(いずれも任意、同意チェックボックスのみ必須)
 * ダイアログ。ここで入力した値はCSVの全行に列として追加される
 * ([com.example.hrv.data.ResearchExporter]参照)。DBには保存しない
 * (この送信1回限りの付帯情報のため)。
 *
 * 「匿名加工情報として研究・製品開発・論文等に利用する場合がある」旨への同意を、
 * [com.example.hrv.ui.disclaimer.DisclaimerScreen]の初回同意ゲートと同じ考え方で
 * チェックボックス必須にしている(送信ボタンを押しただけの黙示の同意にしない)。
 */
@Composable
private fun ResearchSendDialog(
    onDismiss: () -> Unit,
    onSend: (ageText: String, genderLabel: String, commentText: String) -> Unit,
) {
    var age by remember { mutableStateOf("") }
    var gender by remember { mutableStateOf("") }
    var comment by remember { mutableStateOf("") }
    var agreed by remember { mutableStateOf(false) }
    val genderOptions = listOf("男性", "女性", "その他")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("研究用にデータを送信") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "測定データをパスワード付きZipに暗号化し、端末のメールアプリで" +
                        "${ResearchExporter.RECIPIENT_EMAIL} 宛てに送信します" +
                        "(実際に送信するかどうかはメールアプリ側で最終確認してください)。" +
                        "皆様の測定データはrPPGアルゴリズムの精度向上や新機能の研究開発に" +
                        "役立てられます。ぜひ研究用データの送信にご協力ください。",
                    style = MaterialTheme.typography.bodySmall,
                )

                HorizontalDivider()

                Text("研究利用・匿名加工について", style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold)
                Text(
                    "送信するデータのID番号は送信前にハッシュ化され、元のID番号や氏名は" +
                        "含まれません。送信いただいたデータは匿名加工情報として、研究・製品開発・" +
                        "学会発表や論文等に利用させていただく場合があります。" +
                        "下のコメント欄には、氏名など個人を特定できる内容を書かないようご注意ください。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = agreed, onCheckedChange = { agreed = it })
                    Text(
                        "上記の内容に同意して送信します",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.clickable { agreed = !agreed },
                    )
                }

                HorizontalDivider()

                OutlinedTextField(
                    value = age,
                    onValueChange = { if (it.length <= 3) age = it.filter { c -> c.isDigit() } },
                    label = { Text("年齢（任意）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Column {
                    Text("性別（任意）", style = MaterialTheme.typography.bodySmall)
                    genderOptions.forEach { option ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = gender == option,
                                onClick = { gender = if (gender == option) "" else option },
                            )
                            Text(option, modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                }
                OutlinedTextField(
                    value = comment,
                    onValueChange = { if (it.length <= 300) comment = it },
                    label = { Text("感想やご要望などコメント（任意）") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSend(age, gender, comment) }, enabled = agreed) {
                Text("送信")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("キャンセル") }
        },
    )
}

/** タップすると詳細(HRV数値・頭部動揺)を展開する行。削除は確認ダイアログ経由。 */
@Composable
private fun SessionRow(session: SessionEntity, onDelete: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded },
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    session.startedAt.replace("T", " ").take(19),
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (session.mode == "simple") "かんたん" else "通常",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconButton(
                        onClick = { showDeleteDialog = true },
                        modifier = Modifier.size(28.dp).padding(start = 4.dp),
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "この記録を削除",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                MetricChip("HR", "${session.hrBpm.format(0)} bpm")
                MetricChip("ストレス", session.resultLabel)
                MetricChip("信頼度", "${session.reliabilityScore.format(0)}点 (${session.reliabilityLabel})")
            }
            if (session.notes.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    session.notes,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(6.dp))
            Text(
                if (expanded) "詳細を閉じる ▲" else "詳細を見る（HRV・頭部動揺） ▼",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
            )

            if (expanded) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                val hrvValid = session.rmssdMs > 0.0
                Text("HRV数値（参考値）", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                DetailRow("RMSSD", if (hrvValid) "${session.rmssdMs.format(1)} ms" else "--")
                DetailRow("SDNN", if (hrvValid) "${session.sdnnMs.format(1)} ms" else "--")
                DetailRow("pNN50", if (hrvValid) "${session.pnn50Pct.format(1)} %" else "--")
                DetailRow("LF/HF", if (hrvValid) session.lfHf.format(2) else "--")
                DetailRow("拍数", if (session.beatCount > 0) "${session.beatCount} 拍" else "--")

                if (session.stabilityScore > 0.0) {
                    Spacer(Modifier.height(8.dp))
                    Text("頭部動揺", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    DetailRow(
                        "安定スコア",
                        "${session.stabilityScore.roundToInt()}点（${session.stabilityLabel}）",
                    )
                    DetailRow("Pitch Jitter / Drift",
                        "${session.pitchJitterDeg.format(1)}° / ${session.pitchDriftDeg.format(1)}°")
                    DetailRow("Yaw Jitter / Drift",
                        "${session.yawJitterDeg.format(1)}° / ${session.yawDriftDeg.format(1)}°")
                    DetailRow("Roll Jitter / Drift",
                        "${session.rollJitterDeg.format(1)}° / ${session.rollDriftDeg.format(1)}°")
                }

                // energyVas == -1 はこの項目追加(DB v4)より前の記録で未記録。
                if (session.energyVas in 0..10) {
                    Spacer(Modifier.height(8.dp))
                    Text("測定前の自己評価", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    DetailRow("元気度", "${session.energyVas} / 10")
                    DetailRow("ストレス度", "${session.stressVas} / 10")
                    DetailRow("覚醒度", "${session.alertnessVas} / 10")
                }
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("この記録を削除しますか？") },
            text = { Text("この操作は取り消せません。") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete()
                    showDeleteDialog = false
                }) { Text("削除する", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("キャンセル") }
            },
        )
    }
}

@Composable
private fun MetricChip(label: String, value: String) {
    Column {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

private fun Double.format(digits: Int) = "%.${digits}f".format(this)
