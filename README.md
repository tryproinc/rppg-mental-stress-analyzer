# rPPG Mental/Stress Analyzer

[![CI](https://github.com/tryproinc/rppg-mental-stress-analyzer/actions/workflows/ci.yml/badge.svg)](https://github.com/tryproinc/rppg-mental-stress-analyzer/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

rPPG（カメラ脈波）から得たHRV/IBI/心拍数をもとに、ストレス・自律神経バランスの参考指標を算出するAndroid向けOSSツール。
解析結果はローカル(SQLite/端末内)への履歴保存が基本で、CSV出力に加え、ユーザーが希望すれば
匿名加工した測定データを研究用にメール送信することもできる（いずれもアプリが自動送信することはなく、
ユーザー操作が必須。詳細は[PRIVACY.md](PRIVACY.md)）。

**本アプリは医療機器ではありません。** いかなる病気の診断・治療・治癒・予防を目的としたものでもなく、
表示される数値はすべて研究用の参考値です。詳しくは[取扱説明書.md](取扱説明書.md)を参照してください。

スマートフォン・タブレットのインカメラで測定するAndroid版（`android/`）を公開しています。
実機3機種・約30名（日本人）でのフィールド検証済み（詳細は下記「実装状況・検証範囲」を参照）。

> **Windows/Python版について**: 社内向けにWebカメラ向けのTkinter実装（サンプルコード）がありますが、
> 十分な検証ができていないため本リポジトリでは非公開としています。公開をご希望の方は
> [お問い合わせ](https://www.trypro.co.jp/inquiry/)またはinfo@trypro.co.jpまでご連絡ください。

## 設計方針

- **個人ベースライン適応**: 同一IDでの計測を重ねるほど、その人個人の平常値を基準にした相対評価（z-score）に切り替わる。基準の成熟度は4段階の Cal レベルで表示する。
- **入力ソースの抽象化**: 現在はカメラrPPGのみだが、将来 ESP32 等の実測PPG/ECGセンサーをBLE経由で接続できるよう、IBI（拍間隔）の取得元を `IbiSource` として抽象化している。
- **プライバシー**: カメラの生フレーム・顔画像は保存しない。ROIのRGB平均値時系列のみを処理に使い、処理後は破棄する（デバッグ用の生データ保存はオプションで有効化できるが既定はOFF）。データの取り扱い方針全般は[PRIVACY.md](PRIVACY.md)を参照。
- **出力**: 結果は0〜100点の「結果スコア」（ストレス/自律神経バランス）と「信頼度スコア」（計測精度）の2軸、それぞれ5段階ラベル＋アイコン付きで提示する。
- **アイコン表示**: 結果スコアはSmile系、信頼度スコアはWeather系のアイコンで視覚的に提示する。既定はUnicode絵文字（画像ファイルは同梱しない。商用アイコン素材の再配布制限を避けるための方針）。
- **顔向き微動（頭部姿勢の安定度）**: MediaPipeのランドマークからsolvePnPで頭部姿勢(Pitch/Yaw/Roll)を推定し、計測時間内の「揺らぎ(Jitter)」と「傾向(Drift)」からStability Score(0-100・5段階)を算出する。疲労時の姿勢制御の乱れを示す参考指標として表示し、信頼度スコアにも軽い重みで反映する。
- **測定前の自己評価（VAS）**: 測定開始前にホーム画面で「元気度・ストレス度・覚醒度」を0-10の自己申告（初期値5）で入力し、測定結果に紐付けて記録する。事後の相関解析用の付帯情報であり、測定アルゴリズム自体には一切使わない。
- **研究協力・匿名加工した研究送信（任意）**: 測定履歴から、パスワード付きZip（簡易暗号化）にしたCSVを研究用メールアドレス宛てに送る機能を用意している。送信は端末のメールアプリへの引き渡しのみで、アプリ自体が自動送信することはない。ID番号は送信前にハッシュ化して匿名加工し、年齢・性別・コメントは任意入力。送信データを研究・製品開発・論文等に利用する場合がある旨への同意が必須。

## Cal レベル（個人ベースラインの成熟度）

| レベル | ラベル | 意味 |
|---|---|---|
| Cal0 | 未取得 | データ不足、またはゲスト測定（ID未使用） |
| Cal1 | セッション内Cal | ID紐付けはあるが個人履歴がまだ0件。一般集団基準を暫定使用 |
| Cal2 | ID履歴蓄積中 | 個人履歴1〜4件。少数の履歴から暫定個人基準を使用 |
| Cal3 | ID別Cal有効 | 個人履歴5件以上（既定値）。個人ベースラインを判定に反映 |

## 計測モード

| モード | 既定時間 |
|---|---|
| かんたん測定 | 30秒 |
| 通常測定 | 3分（180秒） |

両モードとも先頭部分を「安静フェーズ」とし、表情・ROI追従が安定した後の信号のみをHRV集計に使う。
かんたん測定も通常測定と同じHRV解析・信頼度スコアを算出するが、時間が短い分だけ値は参考程度になる。

---

## ディレクトリ構成

```
android/
  core/    測定ロジック本体(純粋なKotlin/JVMモジュール、Android非依存)
    RppgProcessor.kt   CHROM法 + FFTによるrPPG解析(HR/HRV算出)
    Scoring.kt         結果スコア／信頼度スコアの算出(0-100・5段階)
    HrStability.kt     窓間HRばらつき(win_std)による信頼度指標
    HeadMotion.kt      頭部姿勢のJitter/Drift算出とStability Score
    IbiSource.kt       IBI取得元の抽象化
    Session.kt         計測フローのオーケストレーション
    Config.kt          定数(時間範囲・周波数帯・Calしきい値など)
  app/     Android固有の実装(UI・カメラ・DB)
    ui/measure/        測定画面(CameraX + MediaPipeによるリアルタイム顔ROI抽出)
    ui/result/         結果画面
    ui/history/        測定履歴・CSV出力・研究用データ送信(匿名加工+暗号化)・削除
    ui/disclaimer/      初回起動の同意ゲート
    ui/settings/         自動延長・測定画面の向き・デバッグ用データ保存の設定
    ui/license/         使用OSSのライセンス情報+提供元情報(「このアプリについて」画面)
    cv/                 撮影品質ゲート(CaptureQuality)・AE/AWB/AFロック・顔ROI抽出
    data/               Room DB・設定(JSON)・CSVエクスポート
```

## ビルド・実行

```
cd android
./gradlew :core:test              # コアロジックの単体テスト
./gradlew :app:testDebugUnitTest  # AndroidViewModel/Room等のユニットテスト(Robolectric)
./gradlew :app:assembleDebug      # デバッグAPKのビルド
./gradlew :app:installDebug       # 実機/エミュレータへのインストール(要adb接続)
```

## 実装状況・検証範囲

実機3機種（Poco X4 / Nothing Phone (2a) / OnePlus 9）・約30名（日本人）での定量的な
グラウンドトゥルース比較検証を行い、既存の検証と概ね同レベルの精度を確認している。
ただし **肌色・人種の多様性は未検証** であり、今後の課題としている。

また、本実装は安静時（静止・室内照明下）での測定を前提としている。運動直後や
歩行中など体動が大きい状況では信頼度スコアが下がり、参考値としても扱えない結果に
なることがある。

---

## ライセンス

本ツール自体はMIT License（[LICENSE](LICENSE)参照）。依存する各サードパーティライブラリの
ライセンスは [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) にまとめている。アイコン画像は
同梱しておらず、既定はUnicode絵文字を使用する。

## ドキュメント

- エンドユーザー向けの使い方: [取扱説明書.md](取扱説明書.md)
- プライバシー（何を保存・外部送信の有無等）: [PRIVACY.md](PRIVACY.md)
- コントリビュート方法・開発環境: [CONTRIBUTING.md](CONTRIBUTING.md)
- 依存ライブラリのライセンス: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
