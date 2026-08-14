package com.example.hrv.ui.license

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hrv.BuildConfig

/**
 * このAndroidアプリ(APK)が実際にバンドルするOSSの一覧(Kotlin/AndroidX/CameraX/MediaPipe/
 * OpenCV/JTransforms/Gson/Zip4j)。リポジトリ内`THIRD_PARTY_NOTICES.md`はPython/デスクトップ版
 * (`src/hrv_stress_monitor`, pip配布)の依存を記載したもので対象が異なるため、
 * Android版はこちらに独立してまとめている。
 *
 * ライセンス種別・著作権表示は各プロジェクトの公開リポジトリ/配布物に基づく一般的な内容
 * (Apache-2.0 / BSD-2-Clause はいずれも商用利用・改変・再配布を許諾する寛容型ライセンス)。
 * 商用配布前には、念のため各プロジェクトの最新のLICENSEファイルを直接確認することを推奨する。
 *
 * [LicenseScreen]自体は「このアプリについて」画面として、この一覧に加えて提供元情報・
 * ビルド情報(バージョン/gitコミット等)も表示する(ホーム画面上部の「このアプリについて」
 * ボタンから遷移する)。
 */
data class LicenseEntry(
    val name: String,
    val license: String,
    val commercialUse: String,
    val copyright: String,
    val url: String,
)

val ANDROID_LICENSES = listOf(
    LicenseEntry(
        "Kotlin / Kotlin Coroutines", "Apache License 2.0", "可",
        "Copyright 2010-2026 JetBrains s.r.o. and contributors",
        "https://github.com/JetBrains/kotlin",
    ),
    LicenseEntry(
        "AndroidX (Core KTX・Lifecycle・Activity Compose・Compose UI/Material3・" +
            "Room・ViewModel Compose)",
        "Apache License 2.0", "可",
        "Copyright The Android Open Source Project",
        "https://developer.android.com/jetpack/androidx",
    ),
    LicenseEntry(
        "CameraX (camera-core/camera2/lifecycle/view)", "Apache License 2.0", "可",
        "Copyright The Android Open Source Project",
        "https://developer.android.com/training/camerax",
    ),
    LicenseEntry(
        "MediaPipe Tasks Vision", "Apache License 2.0", "可",
        "Copyright 2023 The MediaPipe Authors (Google LLC)",
        "https://github.com/google/mediapipe",
    ),
    LicenseEntry(
        "OpenCV (Android SDK)", "Apache License 2.0", "可",
        "Copyright OpenCV team",
        "https://github.com/opencv/opencv",
    ),
    LicenseEntry(
        "JTransforms (FFT)", "BSD 2-Clause License", "可",
        "Copyright (c) 2007-2019 Piotr Wendykier",
        "https://github.com/wendykierp/JTransforms",
    ),
    LicenseEntry(
        "JLargeArrays (JTransformsの依存)", "BSD 2-Clause License", "可",
        "Copyright (c) 2013 Piotr Wendykier",
        "https://github.com/wendykierp/JLargeArrays",
    ),
    LicenseEntry(
        "MediaPipe Face Landmarker モデル (face_landmarker.task、assetsに同梱)",
        "Apache License 2.0", "可",
        "Copyright 2023 The MediaPipe Authors (Google LLC)。詳細はモデルカード参照",
        "https://ai.google.dev/edge/mediapipe/solutions/vision/face_landmarker",
    ),
    LicenseEntry(
        "Gson", "Apache License 2.0", "可",
        "Copyright 2008 Google Inc.",
        "https://github.com/google/gson",
    ),
    LicenseEntry(
        "Zip4j (研究送信用CSVのパスワード付きZip暗号化に使用)", "Apache License 2.0", "可",
        "Copyright 2016 Srikanth Reddy Lingala",
        "https://github.com/srikanth-lingala/zip4j",
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenseScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("このアプリについて") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("提供元", fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("株式会社トライプロ", style = MaterialTheme.typography.bodySmall)
                        Text("お問い合わせ: info@trypro.co.jp",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            // 「今開いているアプリが正しいビルドか分からない」への対処。ホーム画面の簡易表示
            // (バージョン名+gitハッシュ)に加え、ここではビルド日時・パッケージ名まで含めた
            // 詳細を表示する(サポート時の問い合わせ・不具合報告での特定に使う想定)。
            item {
                Card {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("アプリ情報", fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("バージョン: ${BuildConfig.VERSION_NAME} " +
                            "(コード ${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodySmall)
                        Text("パッケージ名: ${BuildConfig.APPLICATION_ID}",
                            style = MaterialTheme.typography.bodySmall)
                        Text("ビルド日時: ${BuildConfig.BUILD_TIME}",
                            style = MaterialTheme.typography.bodySmall)
                        Text("gitコミット: ${BuildConfig.GIT_SHA}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                ) {
                    Text(
                        "本アプリ(rPPG Mental/Stress Analyzer / Android版、MIT License)は以下のOSSを実行時に" +
                            "バンドルしています。Apache License 2.0・BSD 2-Clause Licenseは" +
                            "いずれも商用利用・改変・再配布を許諾する寛容型ライセンスです" +
                            "（著作権表示の保持など各ライセンスの条件は満たす必要があります）。\n" +
                            "商用配布の判断にあたっては、念のため各プロジェクトの最新のLICENSE" +
                            "ファイルを直接ご確認ください。",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            items(ANDROID_LICENSES) { entry ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(entry.name, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(entry.license, style = MaterialTheme.typography.bodySmall)
                            Text(
                                "商用利用: ${entry.commercialUse}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Text(
                            entry.copyright,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            entry.url,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
