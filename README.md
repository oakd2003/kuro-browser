# Kuro Browser

Android の WebView を土台にした、自分の使い方に合わせて削ぎ落としたブラウザ。

市販のブラウザから要らぬ物を落とし、次の三つを軸に据えている。

- **下部の一本帯** — `閉じる / アドレス・題 / メイン / その他` が常に同じ位置にある。親指の届く所で完結する。
- **自前の落とし手** — 頁から落とす物は `DownloadService` が受け、進行と失敗の理由を帯と一覧に出す。Range に対応し、途中で切れても**続きから**受け直す。
- **わが家の履歴だけ** — 端末の履歴を混ぜず、このアプリで見た頁だけを一つの DB に置く。保存期間と件数の上限は自分で決める。

## 主な機能

| 分類 | 中身 |
| --- | --- |
| 頁 | WebView・戻る／進む／再読み込み・ページ内検索・共有・基本認証の小窓・PDF は落とし物扱い |
| 開始頁 | 上にアドレス欄、下に履歴、右上に歯車 |
| 落とし物 | 確認窓（保存先・名前を編集）・前面 service での継続・通知・進捗帯・一覧・一括削除・途中再開・開く |
| 履歴 | 統合 1 DB・保存期間（既定 7 日）・上限 5,000 件 |
| 外観 | 端末に従う／明るい／暗い |
| 既定ブラウザ | 設定から RoleManager で請う。他社ブラウザへの切り替え口も持つ |

## 建て方

JDK 17 以上と Android SDK（platform 35・build-tools 35.0.0）が要る。wrapper を入れてあるゆえ Gradle の導入は不要じゃ。

```bash
git clone <this repo> kuro-browser
cd kuro-browser
./gradlew assembleDebug        # 署名の鍵が無くても建つ（debug 署名）
```

`local.properties` に `sdk.dir=` を書く（Android Studio なら自動で入る）。

### 署名つきの release を建てる

鍵の合言葉は repo に入れぬ。次のどれかを置くと `assembleRelease` がその鍵で署名する。

1. 環境変数 `KURO_KEYSTORE_PROPERTIES` が指すファイル
2. `local.properties` の `keystore.properties=<道>` が指すファイル
3. `~/.local/opt/kuro-build/keystore.properties`

ファイルの中身は四行じゃ。

```properties
storeFile=/absolute/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

どれも無ければ debug 署名へ退避する。このリポジトリの公式配布 APK は作者の鍵で署名しておるゆえ、**同じ鍵でなければ上書き更新できぬ**。

## 既知の限界（意図した物を含む）

- **cleartext を全面許可**しておる（`network_security_config.xml`）。素の HTTP の頁を開くための物じゃ。
- **`QUERY_ALL_PACKAGES`** を使う。既定ブラウザの切り替え口に他社ブラウザを並べるためじゃ。
- `REQUEST_INSTALL_PACKAGES` を使う。落とした APK を開くためじゃ。
- 独自の同期・アカウント・広告・解析は持たぬ。通信は開いた頁と落とした物だけじゃ。
- minSdk 30（Android 11）。targetSdk 35 ゆえ Android 15 以降は edge-to-edge になるが、頁の上端はステータスバーの下に収まるよう余白を当てておる。

## 来歴

「Lynket の不要な要素を削ぎ落とし、自分の運用に要る物を足す」という方針で、一から書き起こした物じゃ。仕様の変遷は作者の手元の記録にある。

## 免責

個人が自分のために作った物じゃ。無保証（Apache-2.0 の 7・8 条）。端末を壊すような操作はしておらぬが、自己責任で使ってくれ。

## ライセンス

[Apache License 2.0](LICENSE)。
