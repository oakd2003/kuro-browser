# Kuro Browser

日本語 | [English](#english)

Android の WebView を土台にした、小さなブラウザです。市販のブラウザから不要な機能を削り、次の3点を軸にしています。

- **下部のツールバー1本** — 「閉じる / アドレスとタイトル / メイン / その他」が常に同じ位置にあります。親指の届く範囲で操作が完結します。
- **独自のダウンローダー** — ページからのダウンロードは `DownloadService` が受け持ち、進行状況と失敗の理由をツールバーと一覧に表示します。Range リクエストに対応しているので、途中で切れても続きから受け直せます。
- **このアプリ専用の履歴** — 端末の履歴は使わず、このアプリで見たページだけを1つの DB に保存します。保存期間と件数の上限は設定で決められます。

## つくり方について

**このアプリは、コードのほぼすべてを AI との対話で書いた「バイブコーディング」によるものです。**

- 設計の判断、コードの生成、修正のほとんどは、AI アシスタントとのやり取りで進めました。
- 人間が担当したのは、方針と仕様の決定、実機での動作確認、署名と配布だけです。
- 作者はアプリ開発の専門家ではありません。コードの細部まで人間が理解しているとは言えません。
- そのため、意図しない不具合や、説明と実際の動作の食い違いが含まれている可能性があります。見つけたら Issue で知らせてもらえると助かります。

いわゆる「手書きで1行ずつ書いた」ソフトウェアではない、という点を先に明記しておきます。

## 主な機能

| 分類 | 内容 |
| --- | --- |
| ページ | WebView・戻る／進む／再読み込み・ページ内検索・共有・Basic 認証のダイアログ・ポップアップは小窓で開く（Google などのログイン用）・PDF はダウンロード扱い |
| スタートページ | 上にアドレス欄、下に履歴、右上に設定ボタン |
| ダウンロード | 確認ダイアログ（保存先・ファイル名の編集）・フォアグラウンド service での継続・通知・進捗バー・一覧・一括削除・途中再開・ファイルを開く |
| 履歴 | 統合1 DB・保存期間（既定7日）・上限5,000件 |
| 外観 | 端末の設定に従う／ライト／ダーク |
| 既定ブラウザ | 設定画面から RoleManager で要求します。他のブラウザへの切り替え口もあります |
| 表示の切り替え | 画面下の「⋯」→「PC 版サイトを表示」で、いま見ているサイトだけをパソコン向けの表示に切り替えます（サイトごとに覚えます）。画面幅を指定していないページは、Chrome と同じように画面幅に収まるよう縮小して表示します |
| リンクの扱い | 他のアプリから同じリンクを踏んだとき、既に開いているタスクがあればそこへ移ります（ページは読み直さないので履歴が増えません）。設定で「毎回新しく開く」にも切り替えられます |
| 文字を選んだとき | 他のアプリで文字を選ぶと、メニューに「Kuro で開く／検索」が出ます。選んだ文字がリンクならそのページを開き、そうでなければ検索します |
| 検索 | アドレス欄に URL でない語を入れると検索します。検索先は設定で選べます（Google・DuckDuckGo・Bing・Startpage。既定は Google） |
| 通知 | ダウンロードの進捗と完了を通知します。完了の通知をタップした時の動作は設定で選べます（一覧を開く／ファイルを開く。既定は一覧） |
| 言語 | 既定は英語。端末の言語が日本語なら日本語になります（それ以外の言語では英語） |

## ビルドの方法

JDK 17 以上と Android SDK（platform 35・build-tools 35.0.0）が必要です。Gradle wrapper を同梱しているので、Gradle 本体のインストールは不要です。

```bash
git clone <this repo> kuro-browser
cd kuro-browser
./gradlew assembleDebug        # 署名鍵がなくてもビルドできます（debug 署名）
```

`local.properties` に `sdk.dir=` を書いてください（Android Studio なら自動で入ります）。

### 署名付きの release をビルドする

keystore のパスワードはリポジトリに入れません。次のいずれかを用意すると、`assembleRelease` がその鍵で署名します。

1. 環境変数 `KURO_KEYSTORE_PROPERTIES` が指すファイル
2. `local.properties` の `keystore.properties=<パス>` が指すファイル
3. `~/.local/opt/kuro-build/keystore.properties`

ファイルの中身は4行です。

```properties
storeFile=/absolute/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

どれもない場合は debug 署名にフォールバックします。このリポジトリで配布している APK は作者の鍵で署名しているため、**同じ鍵でないと上書き更新できません**。

## 既知の制限（意図したものを含む）

- **cleartext 通信を全面的に許可**しています（`network_security_config.xml`）。平文 HTTP のページを開くためです。
- **`QUERY_ALL_PACKAGES`** を使っています。既定ブラウザの切り替え画面に他のブラウザを並べるためです。
- `REQUEST_INSTALL_PACKAGES` を使っています。ダウンロードした APK を開くためです。
- 独自の同期・アカウント・広告・解析はありません。通信は、開いたページとダウンロードしたファイルだけです。
- minSdk は 30（Android 11）です。targetSdk は 35 なので、Android 15 以降では edge-to-edge 表示になりますが、ページ上端はステータスバーの下に収まるよう余白を入れています。

## 来歴

「Lynket から不要な要素を削り、自分の運用に必要なものを足す」という方針で、一から書き起こしました。仕様の変遷は作者の手元の記録にあります。

## 免責

個人が自分のために作ったものです。無保証です（Apache-2.0 の7条・8条）。端末を壊すような操作はしていませんが、自己責任で使ってください。

## ライセンス

[Apache License 2.0](LICENSE)。

---

<a id="english"></a>

# Kuro Browser (English)

[日本語](#kuro-browser) | English

A small browser built on Android's WebView. It strips the parts of a commercial browser this author never used and keeps three ideas at its core.

- **One toolbar at the bottom** — Close / address and title / Main / More always sit in the same place, within thumb reach.
- **Its own downloader** — `DownloadService` handles page downloads and shows progress and the reason for any failure in the toolbar and in a list. Range requests are supported, so an interrupted download resumes where it stopped.
- **History for this app only** — it does not use the system history; only pages opened in Kuro are kept, in a single database. How long to keep them and the maximum count are set in Settings.

## How it was made

**Nearly all of this app's code was written through "vibe coding" — a conversation with AI.**

- Design decisions, code generation and most fixes came out of those exchanges.
- The human side was policy and specification, testing on a real device, signing and distribution.
- The author is not a professional app developer and cannot claim to understand every detail of the code.
- So there may be unintended bugs, or places where the description and the behaviour disagree. If you find one, an Issue is welcome.

This is not software that was "hand-written one line at a time", and that is worth saying up front.

## Features

| Area | What it does |
| --- | --- |
| Pages | WebView, back / forward / reload, find in page, share, a Basic auth dialog; popups open in a small window (for sign-ins such as Google); PDFs are treated as downloads |
| Start page | Address field on top, history below, a settings button at the top right |
| Downloads | A confirm dialog (folder and file name are editable), continues in a foreground service, notifications, progress in the toolbar, a list, delete all, resume, open the file |
| History | One database, a retention period (7 days by default) and a cap of 5,000 entries |
| Appearance | Follow the system setting / light / dark |
| Default browser | Requested through RoleManager from Settings; a screen for switching to another browser is also there |
| Desktop view | "More" at the bottom → "Request desktop site" switches only the current site to the desktop layout, remembered per site. Pages that do not set a viewport width are scaled to fit the screen, the way Chrome does it |
| Same link again | When another app opens a link that is already open, Kuro moves to that task (the page is not reloaded, so history does not grow). Settings can change this to always open a new one |
| Selected text | Selecting text in another app shows "Open or search in Kuro". If the text is a link it opens the page; otherwise it searches |
| Search | A word that is not a URL in the address field is searched. The engine is chosen in Settings (Google, DuckDuckGo, Bing, Startpage; Google by default) |
| Notifications | Progress and completion of downloads. Tapping a finished notification can open the list or the file (set in Settings; the list by default) |
| Language | English by default; Japanese when the device language is Japanese. Other languages get English |

## Building

JDK 17 or newer and the Android SDK (platform 35, build-tools 35.0.0) are required. The Gradle wrapper is included, so a separate Gradle install is not needed.

```bash
git clone <this repo> kuro-browser
cd kuro-browser
./gradlew assembleDebug        # builds without a signing key (debug signature)
```

Put `sdk.dir=` in `local.properties` (Android Studio writes it for you).

### Building a signed release

The keystore password never goes into the repository. Provide one of the following and `assembleRelease` signs with that key:

1. the file pointed to by the `KURO_KEYSTORE_PROPERTIES` environment variable,
2. the file pointed to by `keystore.properties=<path>` in `local.properties`,
3. `~/.local/opt/kuro-build/keystore.properties`.

The file has four lines:

```properties
storeFile=/absolute/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Without any of them the build falls back to a debug signature. The APKs distributed from this repository are signed with the author's key, so **an update must use the same key**.

## Known limitations (some intended)

- **Cleartext traffic is allowed everywhere** (`network_security_config.xml`), because plain HTTP pages must open.
- **`QUERY_ALL_PACKAGES`** is used so the browser picker can list other browsers.
- `REQUEST_INSTALL_PACKAGES` is used to open downloaded APKs.
- No sync, accounts, ads or analytics. Traffic goes only to the pages opened and the files downloaded.
- minSdk is 30 (Android 11). targetSdk is 35, so on Android 15 and later the app is edge-to-edge, with padding that keeps the top of the page below the status bar.

## Origin

It was written from scratch with the aim of "removing what is not needed from Lynket and adding what this author actually uses". The record of how the specification changed lives with the author.

## Disclaimer

Made by one person for personal use. No warranty (Apache-2.0 sections 7 and 8). Nothing here is meant to damage a device, but use it at your own risk.

## License

[Apache License 2.0](LICENSE).
