# olympus-air-home

OLYMPUS AIR A01 専用 Android ホームアプリ。いまはステップ3（ホームアプリ・キオスク化・Wi-Fi 切り替え）の段階です。

> 個人が作った非公式アプリです。オリンパス株式会社・OM デジタルソリューションズ株式会社とは関係がなく、両社の確認や保証はありません。
> 「OLYMPUS」「OLYMPUS AIR」は各社の商標です。公式 SDK やアプリ本体・公式資料はこのリポジトリに含めていません。
> 使用は自己責任でお願いします。

## 構成

| モジュール | 中身 |
|---|---|
| `a01-protocol/` | 純 Kotlin/JVM の通信ライブラリ。OPC HTTP コマンド（`OpcCamera`）、ライブビュー RTP 受信（`LiveViewReceiver` / `RtpJpegAssembler`）、イベント通知（`EventReceiver`）、BLE パケット（`A01Ble`）。Android SDK なしでテストできる |
| `app/` | Android アプリ。BLE 電源オン（`ble/A01BleWaker`）、A01 の Wi-Fi 接続（`wifi/A01WifiConnector`）、全体の流れ（`A01Controller`）、画面（ホーム／ライブビュー／アルバム／写真／設定） |
| `docs/kiosk-setup.md` | キオスク化（デバイスオーナー）の設定手順と普段の動き |
| `docs/device-selection.md` | 端末選びの観点 |
| `docs/ble-poweron.md` | BLE 電源オン仕様（SDK と OA.Central の逆コンパイル結果） |
| `tools/a01_ble_poweron.py` | PC から BLE 電源オンを試すスクリプト（bleak） |

公式 SDK（olycamerakit.jar）は使わず、OPC 通信仕様書 1.0 と BLE 解析結果から自前実装しています。

## 接続の流れ

1. BLE: `ExecPwon`（必要ならパスコード認証）で電源オン
2. Wi-Fi: `WifiNetworkSpecifier` で A01 の AP（192.168.0.10）に接続。ソケットはその Network に固定
3. OPC: `get_connectmode` → `switch_commpath?path=wifi` → `start_pushevent?port=65000`（TCP 接続）→ `switch_cameramode?mode=standalone`
4. ライブビュー: `mode=rec&lvqty=0640x0480` → UDP 5555 を開く → `exec_takemisc?com=startliveview`
5. 撮影: `exec_takemotion?com=newstarttake`（タップ位置で AF）→ 撮影開始イベント → `newstoptake`
6. アルバム: `mode=play` → `get_imglist`（/DCIM → 各フォルダ）→ `get_thumbnail` / `get_screennail` / 本体を GET して端末の `Pictures/OlympusAir` に保存
7. 電源オフ: `exec_pwoff.cgi`

## ホームアプリとしての動き（ステップ3）

- HOME ランチャーとして登録。ホーム画面にライブビュー・アルバム・写真加工（いまは Lightroom を開くだけ）・アップロードのボタン。下のほうに「ほかのホーム」ボタン（開くランチャーは設定で選ぶ。画面固定中は一時的に外れ、HOME で戻ると再び固定）
- ロック解除（`USER_PRESENT`、ロック画面なしなら `SCREEN_ON`）で BLE 電源オン → A01 の Wi-Fi に自動接続
- Wi-Fi は普段 A01 だけ。インターネット側 Wi-Fi はアップロードの間だけ端末に登録して接続し、終わったら削除（`wifi/InternetWifi`, `upload/UploadController`）
- デバイスオーナーは任意。なしでも A01 接続・ロック解除での起動・ホーム画面は動き、アップロードは Android に保存済みの Wi-Fi への自動接続を使う。デバイスオーナーにするとホーム固定・画面固定・権限の自動許可（`kiosk/Kiosk`）。違いと手順は [docs/kiosk-setup.md](docs/kiosk-setup.md)

## ビルド

GitHub Actions がプッシュごとにテストと APK ビルドを行います。main に入るたびに `v0.1.<ビルド番号>` のリリースが作られ APK が添付されます（直近 5 件を保持。PR のビルドは Actions の Artifacts）。Obtainium にはリポジトリ URL をそのまま登録すれば更新を拾えます（非公開リポジトリのあいだは GitHub トークンが必要）。

`app/debug.keystore` は上書きインストールのための開発用キー（パスワード `android`）で、秘密ではありません。

ローカル: `./gradlew :app:assembleDebug`（Android SDK が必要）。SDK がない環境では `A01_SKIP_APP=1 ./gradlew :a01-protocol:test` でライブラリだけテストできます。

## 使い方（試作）

1. 設定画面で BLE アドレス（または BLE 名）、パスコード、A01 の SSID と Wi-Fi パスワードを入れて保存
2. ホームの「電源オン＆接続」。初回は Android の「デバイスへの接続」確認が出るので許可
3. 「ライブビュー」で撮影（画面タップでその位置に AF して撮影）、「アルバム」で一覧・保存
4. 下のログ欄に BLE/HTTP/イベントの記録が出るので、うまくいかないときはそれを見ます
