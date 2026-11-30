package io.github.haoling.a01

import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** カメラの動作モード（switch_cameramode.cgi の mode） */
enum class CameraMode(val value: String) {
    STANDALONE("standalone"),
    REC("rec"),
    PLAY("play"),
    PLAY_MAINTENANCE("playmaintenance"),
}

/** ライブビューのサイズ（lvqty） */
enum class LiveViewSize(val value: String) {
    QVGA("0320x0240"),
    VGA("0640x0480"),
    SVGA("0800x0600"),
    XGA("1024x0768"),
    QUAD_VGA("1280x0960"),
}

/** get_resizeimg.cgi の size */
enum class ResizeSize(val value: String) { S640("0640"), S1024("1024"), S1280("1280"), S1600("1600"), S1920("1920"), S2048("2048"), S2560("2560") }

/**
 * OPC（Wi-Fi）コマンドを型付きで呼ぶための薄いラッパー。すべてブロッキングなので I/O スレッドから呼ぶこと。
 * 仕様: OPC 通信仕様書 1.0 第 6 章
 */
class OpcCamera(val http: OpcHttp = OpcHttp()) {

    private fun cmd(target: String, timeoutMs: Int = http.readTimeoutMs): OpcHttp.Response {
        val r = http.get(target, timeoutMs)
        if (r.code != 200 && r.code != 202) {
            val err = Xml.value(r.text(), "Errorcode")
            throw OpcException(r.code, "HTTP ${r.code}${err?.let { " ($it)" } ?: ""}: $target")
        }
        return r
    }

    private fun cmdResultOk(target: String) {
        val r = cmd(target)
        val result = Xml.value(r.text(), "result")
        if (result != null && result != "OK") throw OpcException(r.code, "結果が NG: $target")
    }

    // ---- システム ----

    /** "OPC" が返れば対応カメラ */
    fun getConnectMode(timeoutMs: Int = 3_000): String? =
        Xml.value(cmd("/get_connectmode.cgi", timeoutMs).text(), "connectmode")

    fun switchCommPathToWifi() { cmd("/switch_commpath.cgi?path=wifi") }

    fun getCommPath(): String? = Xml.value(cmd("/get_commpath.cgi").text(), "path")

    fun switchCameraMode(mode: CameraMode, lvqty: LiveViewSize? = null) {
        val q = if (mode == CameraMode.REC && lvqty != null) "&lvqty=${lvqty.value}" else ""
        cmdResultOk("/switch_cameramode.cgi?mode=${mode.value}$q")
    }

    fun startPushEvent(port: Int) { cmd("/start_pushevent.cgi?port=$port") }

    fun stopPushEvent() { cmd("/stop_pushevent.cgi") }

    /** カメラ状態（cardstatus, cardremainnum, lensmountstatus など）の要素→値 */
    fun getState(): Map<String, String> = Xml.allValues(cmd("/get_state.cgi").text())

    fun getUnusedCapacity(): Long? = Xml.value(cmd("/get_unusedcapacity.cgi").text(), "unused")?.toLongOrNull()

    /**
     * カメラの時計を合わせる（set_utctimediff.cgi）。
     * utctime は UTC の日時、diff はその時点の端末ローカル時刻との差（夏時間込み）。
     * カメラはこの 2 つからローカル時刻を求めて撮影日時・ファイル日時に使う。
     * 公式 SDK の OLYCamera.changeTime と同じ要求。スタンドアロン/再生/再生メンテナンスモードで送ること（撮影モード不可）。
     */
    fun setUtcTimeDiff(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()) {
        cmd("/set_utctimediff.cgi?" + utcTimeDiffQuery(now, zone))
    }

    /** 電源オフ（202 が返る。以降 Wi-Fi は切れる） */
    fun powerOff() { cmd("/exec_pwoff.cgi", 5_000) }

    // ---- カメラプロパティ ----

    fun getCameraProperty(name: String): String? =
        Xml.value(cmd("/get_camprop.cgi?com=get&propname=$name").text(), "value")

    /** ディスクリプタ（attribute, value, enum）を返す */
    fun getCameraPropertyDesc(name: String): Map<String, String> =
        Xml.allValues(cmd("/get_camprop.cgi?com=desc&propname=$name").text())

    fun setCameraProperty(name: String, value: String) {
        val xml = "<?xml version=\"1.0\"?>\r\n<set><value>$value</value></set>"
        val r = http.postXml("/set_camprop.cgi?com=set&propname=$name", xml)
        if (r.code != 200) throw OpcException(r.code, "プロパティ設定失敗 $name=$value (HTTP ${r.code})")
    }

    /** いまの撮影モードで使える全プロパティのディスクリプタ（値と選択肢）。公式 SDK が接続時に読むもの */
    fun getDescList(): LinkedHashMap<String, PropDesc> =
        CameraProps.parseDescList(cmd("/get_camprop.cgi?com=desc&propname=desclist").text())

    /** 1 プロパティのディスクリプタ（desclist が使えないときの代わり） */
    fun getPropDesc(name: String): PropDesc? =
        CameraProps.parseDescList(cmd("/get_camprop.cgi?com=desc&propname=$name").text())[name]

    /** 複数プロパティの値をまとめて読む（getlist） */
    fun getCameraProperties(names: Collection<String>): LinkedHashMap<String, String> {
        val r = http.postXml("/get_camprop.cgi?com=getlist", CameraProps.getListXml(names))
        if (r.code != 200) throw OpcException(r.code, "プロパティ一括取得失敗 (HTTP ${r.code})")
        return CameraProps.parseGetList(r.text())
    }

    /**
     * 複数プロパティをまとめて設定する（setlist）。設定できなかったプロパティ名を返す。
     * 書く順序に制約があるので [CameraProps.orderForSet] の順で送る。
     */
    fun setCameraProperties(values: Map<String, String>): List<String> {
        if (values.isEmpty()) return emptyList()
        val r = http.postXml("/set_camprop.cgi?com=setlist", CameraProps.setListXml(values))
        if (r.code != 200) {
            val err = Xml.value(r.text(), "errorcode") ?: Xml.value(r.text(), "Errorcode")
            throw OpcException(r.code, "プロパティ一括設定失敗 (HTTP ${r.code}${err?.let { ", $it" } ?: ""})")
        }
        return CameraProps.parseNotSet(r.text())
    }

    // ---- 撮影 ----

    /** ライブビュー開始。先に UDP ポートを開いておくこと */
    fun startLiveView(port: Int) { cmd("/exec_takemisc.cgi?com=startliveview&port=${"%05d".format(port)}") }

    fun stopLiveView() { cmd("/exec_takemisc.cgi?com=stopliveview") }

    fun changeLiveViewSize(size: LiveViewSize) { cmdResultOk("/exec_takemisc.cgi?com=changelvqty&lvqty=${size.value}") }

    /** 撮影開始（AF→撮影）。point はライブビュー座標の AF ポイント */
    fun takeStart(pointX: Int? = null, pointY: Int? = null) {
        val p = if (pointX != null && pointY != null) "&point=%04dx%04d".format(pointX, pointY) else ""
        cmd("/exec_takemotion.cgi?com=newstarttake$p")
    }

    fun takeStop() { cmd("/exec_takemotion.cgi?com=newstoptake") }

    fun startMovie() { cmd("/exec_takemotion.cgi?com=newstartmovietake") }

    fun stopMovie() { cmd("/exec_takemotion.cgi?com=newstopmovietake") }

    /** 撮影確認画像（1024x768） */
    fun getRecView(): ByteArray = cmd("/exec_takemisc.cgi?com=getrecview").body

    /** 最後に撮影した JPEG */
    fun getLastJpeg(): ByteArray = cmd("/exec_takemisc.cgi?com=getlastjpg", 60_000).body

    // ---- 再生・転送 ----

    /** ディレクトリの中身。dir 例: "/DCIM" や "/DCIM/100OLYMP" */
    fun getImageList(dir: String): List<OpcFile> = ImageList.parse(cmd("/get_imglist.cgi?DIR=$dir").text())

    /** /DCIM 以下の全ファイル（新しい順） */
    fun listAllMedia(root: String = "/DCIM"): List<OpcFile> =
        getImageList(root).filter { it.isDirectory }
            .flatMap { getImageList(it.path) }
            .filter { !it.isDirectory }
            .sortedWith(compareByDescending<OpcFile> { it.timestamp }.thenByDescending { it.name })

    /** 160x120 のサムネイル（どのモードでも可） */
    fun getThumbnail(path: String): ByteArray = cmd("/get_thumbnail.cgi?DIR=$path").body

    /** デバイス用再生画像（最大 1920x1440、再生モードのみ） */
    fun getScreennail(path: String): ByteArray = cmd("/get_screennail.cgi?DIR=$path", 30_000).body

    /** リサイズ画像（再生モードのみ） */
    fun getResizedImage(path: String, size: ResizeSize): ByteArray =
        cmd("/get_resizeimg.cgi?DIR=$path&size=${size.value}", 60_000).body

    // ---- 非公開 CGI（公式 SDK の逆コンパイルで判明。仕様書にはない） ----

    /**
     * カメラ内 RAW 現像を始める（再生モードのみ）。完了はイベント 121 で通知される。
     * preview=true ならカードに保存せず [getRawEditPreview] で結果を取る。false ならカードに JPEG を保存。
     * 手順と書式の詳細は [RawEdit]。
     */
    fun editRaw(path: String, body: String, preview: Boolean): OpcHttp.Response {
        val target = "/edit_raw.cgi?DIR=$path&method=${if (preview) "preview" else "store"}"
        val r = http.post(target, body, "text/plain", 60_000)
        if (r.code != 200) {
            val err = Xml.value(r.text(), "Errorcode")
            throw OpcException(r.code, "HTTP ${r.code}${err?.let { " ($it)" } ?: ""}: $target ${r.text().take(200)}")
        }
        return r
    }

    /** RAW 現像のプレビュー（image/jpeg） */
    fun getRawEditPreview(): ByteArray {
        val r = cmd("/get_raweditprev.cgi", 60_000)
        val type = r.header("content-type")
        if (type != null && !type.startsWith("image/jpeg")) throw OpcException(r.code, "JPEG ではない応答です ($type)")
        return r.body
    }

    /** 位置情報を登録する。nmea は GPGGA と GPRMC の 2 文（[Nmea.sentences]） */
    fun sendLocationInfo(nmea: String) {
        val r = http.post("/send_locationinfo.cgi?location=valid", nmea, "text/plain")
        if (r.code != 200) throw OpcException(r.code, "位置情報の登録失敗 (HTTP ${r.code}) ${r.text().take(200)}")
    }

    /** 登録済みの位置情報を破棄する */
    fun clearLocationInfo() { cmd("/send_locationinfo.cgi?location=void") }

    /** オリジナルファイルをストリームで取得 */
    fun <T> downloadOriginal(path: String, handler: (Long, InputStream) -> T): T =
        http.getStream(path, 120_000, handler)
}

private val UTC_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.US).withZone(ZoneOffset.UTC)

/** 例: utctime=20261128T050000&diff=+0900（"+" はエンコードしない。公式 SDK と同じ） */
internal fun utcTimeDiffQuery(now: Instant, zone: ZoneId): String {
    val offsetSec = zone.rules.getOffset(now).totalSeconds
    val sign = if (offsetSec < 0) '-' else '+'
    val abs = Math.abs(offsetSec)
    val diff = String.format(Locale.US, "%c%02d%02d", sign, abs / 3600, abs % 3600 / 60)
    return "utctime=${UTC_TIME_FORMAT.format(now)}&diff=$diff"
}
