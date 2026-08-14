package com.example.hrv.ui.disclaimer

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

/**
 * 初回起動時に必ず同意させる免責事項画面。同意するまで他の画面には進めない
 * ([com.example.hrv.HrvApp]でゲートする)。
 */
@Composable
fun DisclaimerScreen(onAgree: () -> Unit, onDecline: () -> Unit) {
    var checked by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Text("ご利用にあたっての重要な注意事項", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))

        Card(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3CD)),
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                DisclaimerItem(
                    "本アプリは医療機器ではありません",
                    "医薬品医療機器等法（薬機法）上の医療機器には該当しない、ヘルスケア・" +
                        "ウェルネス目的のアプリです。",
                )
                DisclaimerItem(
                    "表示される数値はすべて研究用の参考値です",
                    "心拍数・HRV各指標（RMSSD・SDNN・pNN50・LF/HF）・ストレス評価・信頼度スコア" +
                        "はいずれもカメラ映像から推定した参考値であり、医療機器と同等の精度・" +
                        "正確性を保証するものではありません。",
                )
                // Google Play「Health Content and Services」ポリシー(2026年1月/4月施行分)が
                // 非医療機器アプリに義務付ける定型文言("not a medical device and does not
                // diagnose, treat, cure, or prevent any medical condition"+医療専門家への相談
                // 案内)の日本語相当を、診断・治療に加え「治癒・予防」目的でもない旨・医療上の
                // 助言が必要な場合は専門家に相談すべき旨まで含めて反映している。
                DisclaimerItem(
                    "病気の診断・治療・治癒・予防を目的とした医療機器ではありません",
                    "本アプリおよびその測定結果は、いかなる病気・症状の診断・治療・治癒・予防を" +
                        "目的としたものではありません。医療上の助言・診断・治療が必要な場合は、" +
                        "自己判断せず必ず医師等の医療専門家にご相談ください。",
                )
                DisclaimerItem(
                    "体調に不安がある場合は医療機関を受診してください",
                    "本アプリの結果の良し悪しにかかわらず、体調不良や症状がある場合は自己判断" +
                        "せず、医師等の専門家にご相談ください。",
                )
                DisclaimerItem(
                    "映像そのものは保存されません",
                    "カメラ映像は解析のみに使用し、動画・静止画としては保存しません" +
                        "（解析結果の数値のみを記録します）。",
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "詳しくは取扱説明書もあわせてご確認ください。",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF856404),
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = { checked = it })
            Text(
                "上記の内容をすべて理解し、同意します",
                modifier = Modifier.padding(start = 4.dp),
            )
        }

        Spacer(Modifier.height(12.dp))

        Button(
            onClick = onAgree,
            enabled = checked,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Text("同意して利用を開始", fontSize = 16.sp)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onDecline,
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Text("同意しない（アプリを終了）")
        }
    }
}

@Composable
private fun DisclaimerItem(title: String, body: String) {
    Column(modifier = Modifier.padding(bottom = 12.dp)) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color(0xFF664D03))
        Spacer(Modifier.height(2.dp))
        Text(body, fontSize = 13.sp, color = Color(0xFF664D03))
    }
}
