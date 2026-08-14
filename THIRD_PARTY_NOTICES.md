# サードパーティ ライセンス表示 (Third-Party Notices)

本ツール(rPPG Mental/Stress Analyzer、MIT License、Android版)が実行時に利用する
サードパーティライブラリの一覧。各ライブラリの著作権は各権利者に帰属し、それぞれの
ライセンス条件に従う。アプリ内の[LicenseScreen.kt](android/app/src/main/kotlin/com/example/hrv/ui/license/LicenseScreen.kt)
と同じ内容で、実機のホーム画面上部「このアプリについて」からもいつでも確認できる。

なお、各ライブラリがさらに内部で利用する間接的な依存ライブラリについては、それぞれの
配布元が個別にライセンスを表示しており、本ファイルでは網羅しない。

---

## 依存ライブラリ一覧

| ライブラリ | ライセンス | 著作権表示 |
|---|---|---|
| Kotlin / Kotlin Coroutines | Apache License 2.0 | Copyright 2010-2026 JetBrains s.r.o. and contributors |
| AndroidX（Core KTX・Lifecycle・Activity Compose・Compose UI/Material3・Room・ViewModel Compose） | Apache License 2.0 | Copyright The Android Open Source Project |
| CameraX（camera-core/camera2/lifecycle/view） | Apache License 2.0 | Copyright The Android Open Source Project |
| MediaPipe Tasks Vision | Apache License 2.0 | Copyright 2023 The MediaPipe Authors (Google LLC) |
| OpenCV（Android SDK） | Apache License 2.0 | Copyright OpenCV team |
| JTransforms（FFT） | BSD 2-Clause License | Copyright (c) 2007-2019 Piotr Wendykier |
| JLargeArrays（JTransformsの依存） | BSD 2-Clause License | Copyright (c) 2013 Piotr Wendykier |
| MediaPipe Face Landmarkerモデル（`face_landmarker.task`、アプリに同梱） | Apache License 2.0 | Copyright 2023 The MediaPipe Authors (Google LLC)。詳細はモデルカード参照 |
| Gson | Apache License 2.0 | Copyright 2008 Google Inc. |
| Zip4j（研究送信用CSVのパスワード付きZip暗号化に使用） | Apache License 2.0 | Copyright 2016 Srikanth Reddy Lingala |

Apache License 2.0・BSD 2-Clause Licenseはいずれも商用利用・改変・再配布を許諾する
寛容型ライセンス(著作権表示の保持など各ライセンスの条件は満たす必要がある)。
商用配布の判断にあたっては、念のため各プロジェクトの最新のライセンス条文もあわせて
確認すること。

## アイコン素材について

ランチャーアイコンはベクター(Vector Drawable)で自作したもので、サードパーティの
画像アセットは同梱していない。結果スコア/信頼度スコアのアイコン表示も既定で
Unicode絵文字を使用する。
