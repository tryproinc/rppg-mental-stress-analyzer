package com.example.hrv.ui.settings

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.hrv.core.Config
import com.example.hrv.data.SettingsStore
import kotlinx.coroutines.launch

/**
 * 測定ごとに毎回選ぶものではない設定をまとめた画面(ホーム画面から分離)。
 * 元はホーム画面に直接置いていたが、測定前に触る頻度が低い項目でホーム画面が
 * 縦に長くなりすぎていたため、ここに切り出した。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val settingsStore = remember { SettingsStore(context) }

    var autoExtend by remember { mutableStateOf(true) }
    var orientationLandscape by remember { mutableStateOf(false) }
    var saveDebugCsv by remember { mutableStateOf(false) }
    var showDebugCsvWarning by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val s = settingsStore.loadAsync()
        autoExtend = s.autoExtend
        orientationLandscape = s.orientationLandscape
        saveDebugCsv = s.saveDebugCsv
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("設定") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // 自動延長
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("サンプル不足時に自動延長", fontWeight = FontWeight.Medium)
                    Text(
                        "最大${Config.AUTO_EXTEND_SEC_DEFAULT}秒延長して測定を継続します",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoExtend,
                    onCheckedChange = { checked ->
                        autoExtend = checked
                        scope.launch {
                            settingsStore.saveAsync(settingsStore.loadAsync().copy(autoExtend = checked))
                        }
                    },
                )
            }

            HorizontalDivider()

            // 測定画面の向き
            Text("測定画面の向き", fontWeight = FontWeight.Medium)
            Text(
                "スマートフォン・タブレットのフロントカメラの位置に合わせて選択してください",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = !orientationLandscape,
                        onClick = {
                            orientationLandscape = false
                            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            scope.launch {
                                settingsStore.saveAsync(
                                    settingsStore.loadAsync().copy(orientationLandscape = false),
                                )
                            }
                        },
                    )
                    Text("縦画面", modifier = Modifier.padding(start = 4.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = orientationLandscape,
                        onClick = {
                            orientationLandscape = true
                            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            scope.launch {
                                settingsStore.saveAsync(
                                    settingsStore.loadAsync().copy(orientationLandscape = true),
                                )
                            }
                        },
                    )
                    Text("横画面", modifier = Modifier.padding(start = 4.dp))
                }
            }

            HorizontalDivider()

            // デバッグ用データ保存(既定OFF)。サポート・不具合調査で開発者から依頼された場合のみ
            // ONにする想定。ONにする際は保存される内容を明示した警告を必ず表示する。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("デバッグ用データを保存", fontWeight = FontWeight.Medium)
                    Text(
                        "サポート・不具合調査用。通常はOFFのままにしてください",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = saveDebugCsv,
                    onCheckedChange = { turnOn ->
                        if (turnOn) {
                            showDebugCsvWarning = true
                        } else {
                            saveDebugCsv = false
                            scope.launch {
                                settingsStore.saveAsync(settingsStore.loadAsync().copy(saveDebugCsv = false))
                            }
                        }
                    },
                )
            }
        }
    }

    if (showDebugCsvWarning) {
        AlertDialog(
            onDismissRequest = { showDebugCsvWarning = false },
            title = { Text("デバッグ用データの保存について") },
            text = {
                Text(
                    "ONにすると、測定のたびに顔から抽出した明るさの時系列データ" +
                        "（RGB平均値）と頭部姿勢データを端末内に保存します。\n\n" +
                        "動画や静止画は保存されませんが、生体由来の測定データが端末に" +
                        "残り続けます。サポートから不具合調査のため依頼された場合以外は、" +
                        "OFFのままにすることを推奨します。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    saveDebugCsv = true
                    scope.launch {
                        settingsStore.saveAsync(settingsStore.loadAsync().copy(saveDebugCsv = true))
                    }
                    showDebugCsvWarning = false
                }) { Text("理解した上でONにする") }
            },
            dismissButton = {
                TextButton(onClick = { showDebugCsvWarning = false }) { Text("キャンセル") }
            },
        )
    }
}
