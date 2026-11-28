# 非公開 CGI の解析メモ（カメラ内 RAW 現像・位置情報）

公式 SDK `OlympusCameraKit/Android/SDK/olycamerakit.jar` を JDK の `javap -c` で逆アセンブルして調べた（2026-11-28）。
OPC 通信仕様書には載っていないコマンド。

## カメラ内 RAW 現像

SDK の隠し API `OLYCameraPlaybackTrait.developRawImage(String path, String parameters, boolean preview, DownloadImageCallback)`
（iOS 版は `developRawImage:parameters:preview:progressHandler:completionHandler:errorHandler:`）。公開ドキュメントには無い。

手順（`OLYCameraPlaybackTrait$3.run()`）:

1. 再生モード（`switch_cameramode.cgi?mode=play`）でないとエラー
2. `POST /edit_raw.cgi?DIR=<ORF のパス>&method=preview|store`
   - Content-Type: `text/plain`、本文 = `parameters` をそのまま
   - クエリは URL エンコードしない（他のコマンドと同じ）
3. イベント通知を待つ（イベント間 10 秒でタイムアウト）
   - イベント 111（ProgressRate）: 付帯 XML `<processing>n/m</processing>` → 進捗 n/m
   - イベント 121（EndEditingRawImage、OA.Central の文字列では `WIFI_PUSH_MSG_EDIT_RAW_CMP`）で完了
4. `GET /get_state.cgi`
5. preview のとき `GET /get_raweditprev.cgi` → `image/jpeg`（現像結果）。store のときはカードに JPEG が保存される

### 未解明: 本文（parameters）の書式

SDK は文字列を素通しするだけで、組み立てるコードがない。OA.Central も developRawImage を使っていない。
試した候補:

| 書式 | 例 |
|---|---|
| setlist XML（`set_camprop.cgi?com=setlist` と同じ） | `<?xml version="1.0"?>\n<set>\n<prop name="WB"><value>WB_AUTO</value></prop>\n</set>\n` |
| `<名前/値>` 連結（SDK 公開 API の値の書き方） | `<WB/WB_AUTO><COLORTONE/VIVID>` |
| 空 | （撮影時の設定のまま現像されることを期待） |

### 実機結果（2026-11-28、Pixel 10a + A01）: 使えない

本文（setlist XML / `<名前/値>` / 項目なし / WB だけ / 意味のない `x`）とモード（play / playmaintenance）を変えても、
すべて `HTTP 520`・`<errorcode>0xB000</errorcode><errormsg>WIFI_INTERNAL_ERROR</errormsg>`。本文長 0 だけは HTTP 411。
本文を読む前に断られているので、A01 のファームは未対応と判断して見送り（SDK は複数機種の共通品）。
アプリの画面からは外し、`OpcCamera.editRaw` / `RawEdit.kt` は記録として残す。

## 関連（未実装）

- `get_writebacksize.cgi`、`post_writeback.cgi?createdatetime=…&modifydatetime=…`（image/jpeg を POST）: スマホからカードへの書き戻し。
  SDK の公開 API `uploadImage` がこれ。完了はイベント 126（EndWriteBackTransfer）

## 位置情報

公開 API `OLYCamera.setGeolocation(String)` / `clearGeolocation()` の中身:

- 登録: `POST /send_locationinfo.cgi?location=valid`、Content-Type `text/plain`、本文 = NMEA 0183 の GPGGA 文と GPRMC 文
- 破棄: `GET /send_locationinfo.cgi?location=void`
- 登録した状態で撮影すると Exif に撮影場所が入る（SDK ドキュメントより）

アプリでは設定「撮影した写真に位置情報を付ける」をオンにすると、接続中は端末の位置（30 秒/10 m ごと）を送り、
撮影直前にも 1 分以上送っていなければ送り直す。文の区切りは CRLF（`Nmea.kt`）。

## イベント番号（SDK の internal.c$1 より）

5 電池, 6/117 記録画像要求, 101 合焦, 102 撮影準備, 103 撮影開始, 104 NR 開始, 105 NR 終了, 106 撮影完了, 107 終了,
108 RecView 生成, 110 動画停止, 111 進捗, 120 レンズ, **121 RAW 現像完了**, 122 ズーム停止, 123 動画再生終了,
124 動画編集完了, 126 書き戻し完了, 129 動画再生強制終了, 130 AF ロック解除, 131 AE ロック解除, 132 メディア,
133 温度, 134 全プロテクト解除, 135 動画開始, 201 モード変更, 202 カード初期化完了, 203 全消去完了,
204 ピクセルマッピング完了, 205 電源オン, 206 プロパティ変化
