# OLYMPUS AIR A01 BLE 電源オン仕様（解析結果）

出典: `OlympusCameraKit_JP.zip` 内 `olycamerakit.jar`（`OLYCameraBluetoothLeRouter` / `OLYCameraBluetoothLeCommand`）と
`OA.Central 1.0.4` APK（`WizSetBleActivity`、独自BLEクラス）を jadx で逆コンパイルして確認。両者のパケット形式は一致。

## GATT
| 役割 | UUID |
|---|---|
| サービス | `0391D26E-625B-4736-B4DA-3BB0910ECEC5` |
| コマンド（書き込み / ACK通知） | `d15464da-de00-41d4-bec8-7c2b2cc8b2ee` |
| レスポンス（詳細応答の通知 / ACK書き込み） | `59168c27-b5cd-40c7-9ee0-f5ec2e927346` |
| プッシュ（カメラからの通知 / ACK書き込み） | `5f5248ff-d66b-40b8-a8cc-833bbf3226c3` |

- 3つとも CCCD(0x2902) に ENABLE_NOTIFICATION を書いて通知を有効化する。
- ボンディング（ペアリング）は不要。SDK も OA.Central も `connectGatt` するだけ。
- スキャン時の判定: アドバタイズの AD Type 0x07（128bit UUID 完全リスト）に上記サービス UUID が入っている。デバイス名は OA.Central で設定した BLE 名（最大8文字）。

## パケット形式
送信（コマンドキャラへ write with response）:
```
[01][seq][len][CID][01][OID][param...][sum][00]
len = 3 + param長,  sum = (CID + 1 + OID + Σparam) & 0xFF
```
1. 書き込み後、コマンドキャラに ACK 通知 `[05][seq]...` が来る
2. レスポンスキャラに詳細応答 `[04][seq][len][CID][01][OID][status][内容...][sum]` が来る（sum は len バイト分の合計）
3. レスポンスキャラに `[02][seq][00][00][00]`（NG なら先頭 03）を書いて ACK を返す
4. プッシュキャラに通知が来たら、同様に `[02][seq][00][00][00]` をプッシュキャラに書き返す

タイムアウト: SDK は接続5秒、パケット0.4秒、電源オン応答15秒、リトライ2回。

## 電源オン手順（`OLYCamera.wakeup()` 相当）
1. 接続して通知を有効化
2. `ExecPwon` CID=15, OID=1, param=1バイト（1=撮影準備して起動 / 2=通常起動）
   例: `01 01 04 0F 01 01 02 13 00`
3. status 0/1 = OK、2 = Denied（パスコード必要）
4. Denied なら `SetPassword` CID=12, OID=2（認証）, param=パスコード6バイトASCII → status 0 なら再度 ExecPwon
   例（123456）: `01 01 09 0C 01 02 31 32 33 34 35 36 44 00`
5. 切断。A01 が起動し Wi-Fi AP が立ち上がるので、以降は OPC（Wi-Fi）で接続

## その他のBLEコマンド（CID）
1 ExecPwoff / 2 GetCamprop / 3 SetCamprop / 4 ExecTakemotion / 5 ExecTakemisc / 6 SwitchCammode / 7 ExecReset /
8 ExecPixelmapping / 9 SetUtctimediff / 10 GetState / 11 GetCamindstate / 12 SetPassword（OID1=設定, OID2=認証）/
13 SetPasswordDisable / 14 GetPassword / 15 ExecPwon / 19 BleLocalName（OID1=設定 9バイト, OID2=取得）/
20 SwitchCommpath（1/2）/ 21 GetCommpath / 22 RegisterMyset / 23 ResetBle / 27 GetPasswordEnable（内容 0=OFF,1=ON）/ 28 ReqCalibration

## パスコードについて
- BLE 名とパスコード（英数字6文字）は OA.Central の初期設定ウィザードで設定したもの。忘れた場合は、Wi-Fi 接続中に BLE 経由で再設定するか、カメラのリセットが必要になる可能性がある（未検証）。
- パスコード保護が OFF なら認証なしで ExecPwon が通る。

## 未検証・リスク
- 2026-11-28 に Windows PC + bleak（`a01_ble_poweron.py`）で実機の電源オンを確認済み（パスコード保護ON → 認証 → ExecPwon OK）。
- Android 12 以降は `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` 権限が必要。キオスク端末ではバックグラウンドからの接続可否も要確認（ステップ3）。
