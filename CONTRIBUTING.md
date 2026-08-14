# Contributing

このリポジトリへのコントリビュートに興味を持っていただきありがとうございます。
本ツールはMIT Licenseで公開しているOSSです([LICENSE](LICENSE))。

## リポジトリの構成

Android版（`android/`）のみを公開しています。詳しくは[README.md](README.md)を
参照してください。

## 開発環境のセットアップ

- Android Studio（推奨）または JDK 17 + Android SDK（`compileSdk 35` / `minSdk 26`）
- `android/`ディレクトリを開く、またはCLIから:
  ```
  cd android
  ./gradlew :core:test              # コアロジックの単体テスト
  ./gradlew :app:testDebugUnitTest  # AndroidViewModel/Room等のユニットテスト(Robolectric)
  ./gradlew :app:assembleDebug      # デバッグAPKのビルド
  ./gradlew :app:installDebug       # 実機/エミュレータへのインストール(要adb接続)
  ```
- `android/core`は純粋なKotlin/JVMモジュール(Android非依存)で、rPPGアルゴリズム・
  スコアリング・頭部姿勢解析など計測ロジック本体が入っています。`android/app`が
  Compose UI・CameraX・MediaPipe・OpenCV・Room DBなどAndroid固有の実装です。

## 変更を行う前に読んでおくべきドキュメント

- **[PRIVACY.md](PRIVACY.md)**: 本アプリが扱うデータ(ID番号・生体由来の測定値)の
  取り扱い方針。データの保存・削除・エクスポートに関わる変更をする場合は確認してください。

設計判断の経緯や既知の落とし穴については、ソースコード内のコメント・KDocに
記載する方針としています(「何をしているか」よりも「なぜその実装になっているか」)。
rPPGアルゴリズムやスコアリングの閾値を変更する場合は、該当箇所のコメントを
必ず確認してください。

## テスト

- `./gradlew :core:test`・`./gradlew :app:testDebugUnitTest`(必須。CIでも実行される)
- 実機での動作確認が必要な変更(カメラ・センサー・UI周り)は、可能であれば実機での
  検証結果を含めてPRの説明に記載してください。

## コーディングスタイル

- コメントは「何をしているか」よりも「なぜその実装になっているか」（設計判断の理由・
  過去に踏んだ落とし穴）を書く方針にしています。既存コードのコメント密度・書き方に
  合わせてください。
- 数値の閾値やアルゴリズムのパラメータを変更する場合は、可能な限り実データ・
  合成信号によるテストで裏付けてください（「動きそうだから」で閾値を変えない）。

## Pull Requestの流れ

1. `main`からブランチを切る
2. 変更 + テスト追加/更新
3. `./gradlew :core:test`・`./gradlew :app:testDebugUnitTest`が通ることを確認
4. PRを作成し、変更内容と（該当する場合は）実機検証結果を記載

## Issue報告

バグ報告・機能要望はGitHub Issuesでお願いします。カメラ・端末依存の不具合の場合は、
端末機種・Androidバージョン・可能であれば「このアプリについて」画面に表示される
ビルド情報（バージョン・gitコミットハッシュ）を記載してください。
