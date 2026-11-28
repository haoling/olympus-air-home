package io.github.haoling.airhome

import android.content.ContentValues
import android.bluetooth.BluetoothManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Network
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.util.LruCache
import io.github.haoling.a01.A01Event
import io.github.haoling.a01.CameraEvent
import io.github.haoling.a01.CameraMode
import io.github.haoling.a01.EventReceiver
import io.github.haoling.a01.LiveViewInfo
import io.github.haoling.a01.LiveViewReceiver
import io.github.haoling.a01.LiveViewSize
import io.github.haoling.a01.OpcCamera
import io.github.haoling.a01.OpcFile
import io.github.haoling.a01.OpcHttp
import io.github.haoling.a01.RawEdit
import io.github.haoling.a01.Nmea
import io.github.haoling.airhome.ble.A01BleWaker
import io.github.haoling.airhome.ble.PowerOnResult
import io.github.haoling.airhome.wifi.A01WifiConnector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.net.SocketFactory

enum class ConnState { DISCONNECTED, CONNECTING, CONNECTED }

data class UiState(
    val conn: ConnState = ConnState.DISCONNECTED,
    val busy: String? = null,
    val mode: CameraMode? = null,
    val liveViewRunning: Boolean = false,
    val battery: String? = null,
    val cameraState: Map<String, String> = emptyMap(),
    /** RAW 同時記録（カメラプロパティ RAW。null は未取得） */
    val raw: Boolean? = null,
)

class LiveImage(val bitmap: Bitmap, val info: LiveViewInfo)

/**
 * A01 との接続全体（BLE 電源オン → Wi-Fi → OPC ネゴシエーション → 各機能）をまとめる。
 * アプリ全体で 1 つ（[AirHomeApp.controller]）。
 */
class A01Controller(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opMutex = Mutex()

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val _liveImage = MutableStateFlow<LiveImage?>(null)
    val liveImage: StateFlow<LiveImage?> = _liveImage.asStateFlow()

    private val _media = MutableStateFlow<List<OpcFile>>(emptyList())
    val media: StateFlow<List<OpcFile>> = _media.asStateFlow()

    private val events = MutableSharedFlow<CameraEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val http = OpcHttp()
    val camera = OpcCamera(http)
    private val ble = A01BleWaker(context, ::log)
    private val wifi = A01WifiConnector(context, ::log)
    private var network: Network? = null
    private var eventReceiver: EventReceiver? = null
    private var liveView: LiveViewReceiver? = null
    private val geo = GeoTagger(context, ::log)
    @Volatile private var lastGeoSentAt = 0L

    private val counterPrefs = context.getSharedPreferences("upload", Context.MODE_PRIVATE)
    private val _savedSinceUpload = MutableStateFlow(counterPrefs.getInt("savedSinceUpload", 0))
    /** 前回のアップロード以降に端末へ保存した枚数 */
    val savedSinceUpload: StateFlow<Int> = _savedSinceUpload.asStateFlow()

    fun resetSavedCount() {
        _savedSinceUpload.value = 0
        counterPrefs.edit().putInt("savedSinceUpload", 0).apply()
    }

    private fun countSaved() {
        val n = _savedSinceUpload.value + 1
        _savedSinceUpload.value = n
        counterPrefs.edit().putInt("savedSinceUpload", n).apply()
    }

    private val thumbCache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun log(msg: String) {
        Log.i("A01", msg)
        val line = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + " " + msg
        _log.update { (it + line).takeLast(300) }
    }

    private fun launchOp(label: String, block: suspend () -> Unit): Job =
        scope.launch {
            opMutex.withLock {
                _state.update { it.copy(busy = label) }
                try {
                    block()
                } catch (e: Exception) {
                    log("エラー（$label）: ${e.javaClass.simpleName}: ${e.message}")
                } finally {
                    _state.update { it.copy(busy = null) }
                }
            }
        }

    // ---- 接続 ----

    /** アップロード中など、自動接続を止めたいとき true にする */
    @Volatile var autoConnectSuspended = false

    /**
     * ロック解除・起動時の自動接続。設定でオフ、未設定、接続中・処理中なら何もしない。
     */
    fun autoConnect(reason: String) {
        val s = A01Settings.load(context)
        if (!s.autoConnectOnUnlock || autoConnectSuspended) return
        if (s.ssid.isBlank() && !s.manualWifi) return
        val st = _state.value
        if (st.conn != ConnState.DISCONNECTED || st.busy != null) return
        log("自動接続（$reason）")
        powerOnAndConnect()
    }

    /** デバイスオーナーなら Bluetooth をオンにする（Android 13 以降は失敗することがある） */
    @Suppress("DEPRECATION", "MissingPermission")
    private suspend fun ensureBluetoothOn() {
        val a = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (a.isEnabled || !io.github.haoling.airhome.kiosk.Kiosk.isDeviceOwner(context)) return
        log("Bluetooth をオンにします")
        runCatching { a.enable() }
        withTimeoutOrNull(5_000) { while (!a.isEnabled) delay(200) }
    }

    /** 電源オン（BLE）→ Wi-Fi 接続 → OPC ネゴシエーション */
    fun powerOnAndConnect() = launchOp("接続中") {
        val s = A01Settings.load(context)
        _state.update { it.copy(conn = ConnState.CONNECTING) }
        try {
            if (s.useBle && (s.bleAddress.isNotBlank() || s.bleName.isNotBlank())) {
                ensureBluetoothOn()
                runCatching {
                    when (ble.powerOn(s.bleAddress, s.bleName, s.passcode)) {
                        PowerOnResult.OK -> Unit
                        PowerOnResult.NEED_PASSCODE -> log("パスコードが必要です。設定画面で入力してください")
                        PowerOnResult.WRONG_PASSCODE -> log("パスコードが違います")
                    }
                }.onFailure { log("BLE 電源オン失敗: ${it.message}（すでに起動していれば続行できます）") }
            } else {
                log("BLE 未設定のため電源オンを省略")
            }

            network = if (s.manualWifi) {
                wifi.findCurrentWifi()?.also { log("手動接続中の Wi-Fi を使います") }
                    ?: throw IllegalStateException("Wi-Fi に接続されていません")
            } else {
                require(s.ssid.isNotBlank()) { "設定画面で A01 の SSID を入力してください" }
                wifi.ensureWifiOn()
                wifi.connect(s.ssid, s.wifiPassword)
            }
            http.socketFactory = network?.socketFactory ?: SocketFactory.getDefault()

            negotiate()
            _state.update { it.copy(conn = ConnState.CONNECTED) }
            log("A01 に接続しました")
            refreshState()
            startGeotagIfEnabled()
        } catch (e: Exception) {
            _state.update { it.copy(conn = ConnState.DISCONNECTED) }
            throw e
        }
    }

    private suspend fun negotiate() {
        // 電源オン直後は AP が立っても HTTP がまだ応答しないことがあるので待つ
        var mode: String? = null
        val deadline = System.currentTimeMillis() + 30_000
        while (mode == null) {
            mode = runCatching { camera.getConnectMode() }.getOrNull()
            if (mode == null) {
                if (System.currentTimeMillis() > deadline) throw IllegalStateException("A01 が HTTP に応答しません")
                delay(1_000)
            }
        }
        log("connectmode=$mode")
        if (mode != "OPC") throw IllegalStateException("対応していないカメラです ($mode)")
        camera.switchCommPathToWifi()

        camera.startPushEvent(EventReceiver.DEFAULT_PORT)
        val er = EventReceiver(socketFactory = network?.socketFactory ?: SocketFactory.getDefault())
        runCatching {
            er.start(onEvent = ::onEvent, onClosed = { e -> log("イベント通知が切れました${e?.let { ": ${it.message}" } ?: ""}") })
            eventReceiver = er
        }.onFailure { log("イベント通知に接続できません: ${it.message}") }

        switchMode(CameraMode.STANDALONE)
        syncClock()
    }

    /** スマホの時刻をカメラへ送って時計を合わせる。失敗しても接続は続ける */
    private fun syncClock() {
        val zone = java.time.ZoneId.systemDefault()
        runCatching { camera.setUtcTimeDiff(java.time.Instant.now(), zone) }
            .onSuccess { log("カメラの時計を合わせました（${zone.id}）") }
            .onFailure { log("時計合わせ失敗: ${it.message}") }
    }

    private fun onEvent(e: CameraEvent) {
        log("event: $e")
        if (e.event == A01Event.BATTERY_CHANGED) scope.launch { refreshBattery() }
        events.tryEmit(e)
    }

    private suspend fun switchMode(mode: CameraMode, lvqty: LiveViewSize? = null) {
        if (_state.value.mode == mode && lvqty == null) return
        camera.switchCameraMode(mode, lvqty)
        _state.update { it.copy(mode = mode) }
        log("モード: ${mode.value}")
        delay(300)
    }

    private fun refreshState() {
        runCatching { camera.getState() }.onSuccess { st -> _state.update { it.copy(cameraState = st) } }
        refreshBattery()
    }

    private fun refreshBattery() {
        runCatching { camera.getCameraProperty("BATTERY_LEVEL") }
            .onSuccess { v -> _state.update { it.copy(battery = batteryLabel(v)) } }
    }

    private fun batteryLabel(raw: String?): String? {
        val v = raw?.trim()?.removePrefix("<")?.removeSuffix(">")?.substringAfterLast('/') ?: return null
        return when (v) {
            "FULL" -> "満充電"; "LOW" -> "中"; "WARNING" -> "残りわずか"; "EMPTY" -> "空"; "CHARGE" -> "充電中"
            "SUPPLY_FULL" -> "満充電/給電"; "SUPPLY_LOW" -> "中/給電"; "SUPPLY_WARNING" -> "残りわずか/給電"; "EMPTY_AC" -> "空/給電"
            else -> v
        }
    }

    // ---- ライブビュー・撮影 ----

    fun startLiveView() = launchOp("ライブビュー開始") {
        requireConnected()
        stopLiveViewInternal()
        switchMode(CameraMode.REC, LiveViewSize.VGA)
        val n = network
        val r = LiveViewReceiver(bindSocket = { s -> n?.bindSocket(s) })
        val port = r.start(
            port = 5555,
            onFrame = { f ->
                BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size)?.let { _liveImage.value = LiveImage(it, f.info) }
            },
            onError = { log("ライブビュー受信エラー: ${it.message}") },
        )
        liveView = r
        camera.startLiveView(port)
        _state.update { it.copy(liveViewRunning = true) }
        log("ライブビュー開始 (UDP $port)")
        refreshRaw()
    }

    fun stopLiveView() = launchOp("ライブビュー停止") {
        stopLiveViewInternal()
        if (_state.value.conn == ConnState.CONNECTED) switchMode(CameraMode.STANDALONE)
    }

    private fun stopLiveViewInternal() {
        if (liveView != null) {
            runCatching { camera.stopLiveView() }
            liveView?.stop()
            liveView = null
        }
        _state.update { it.copy(liveViewRunning = false) }
        _liveImage.value = null
    }

    private fun refreshRaw() {
        runCatching { camera.getCameraProperty("RAW") }
            .onSuccess { v ->
                val on = v?.let { raw -> RawEdit.plainValue(raw) == "ON" }
                _state.update { it.copy(raw = on) }
            }
            .onFailure { log("RAW 設定を読めません: ${it.message}") }
    }

    /** RAW 同時記録（JPEG+RAW）のオン・オフ。撮影モードで呼ぶ */
    fun setRaw(on: Boolean) = launchOp("RAW 設定") {
        requireConnected()
        camera.setCameraProperty("RAW", if (on) "ON" else "OFF")
        refreshRaw()
        log(if (_state.value.raw == true) "記録: JPEG+RAW" else "記録: JPEG")
    }

    /** 1 枚撮影（AF → レリーズ）。point はライブビュー画像の座標 */
    fun takePicture(pointX: Int? = null, pointY: Int? = null) = launchOp("撮影中") {
        requireConnected()
        if (System.currentTimeMillis() - lastGeoSentAt > 60_000) geo.last()?.let { sendLocation(it) }
        camera.takeStart(pointX, pointY)
        // 撮影開始/完了を待ってからレリーズ終了を送る（来なくても最大 3 秒で進める）
        withTimeoutOrNull(3_000) {
            events.first { it.event == A01Event.TAKE_STARTED || it.event == A01Event.TAKE_COMPLETED || it.event == A01Event.TAKE_FINISHED }
        }
        runCatching { camera.takeStop() }.onFailure { log("newstoptake: ${it.message}") }
        withTimeoutOrNull(5_000) { events.first { it.event == A01Event.TAKE_FINISHED } }
        log("撮影しました")
        refreshState()
    }

    // ---- アルバム ----

    fun loadAlbum() = launchOp("画像一覧の取得") {
        requireConnected()
        stopLiveViewInternal()
        switchMode(CameraMode.PLAY)
        val list = camera.listAllMedia()
        _media.value = list
        log("画像 ${list.size} 件")
    }

    /** サムネイル（キャッシュ付き）。I/O スレッドで実行 */
    suspend fun thumbnail(file: OpcFile): Bitmap? = withContext(Dispatchers.IO) {
        thumbCache.get(file.path) ?: runCatching { camera.getThumbnail(file.path) }.getOrNull()
            ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            ?.also { thumbCache.put(file.path, it) }
    }

    /** 大きめのプレビュー（デバイス用再生画像） */
    suspend fun preview(file: OpcFile): Bitmap? = withContext(Dispatchers.IO) {
        if (_state.value.mode != CameraMode.PLAY) opMutex.withLock { switchMode(CameraMode.PLAY) }
        runCatching { camera.getScreennail(file.path) }
            .onFailure { log("プレビュー取得失敗: ${it.message}") }
            .getOrNull()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }

    /** オリジナルを端末の Pictures/OlympusAir に保存 */
    fun saveToPhone(file: OpcFile) = launchOp("保存中") {
        requireConnected()
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(
                MediaStore.MediaColumns.MIME_TYPE,
                when { file.isJpeg -> "image/jpeg"; file.isMovie -> "video/quicktime"; else -> "image/x-olympus-orf" },
            )
            val dir = if (file.isMovie) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/OlympusAir")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (file.isMovie) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else if (file.isJpeg) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("保存先を作れません")
        try {
            resolver.openOutputStream(uri)!!.use { out ->
                camera.downloadOriginal(file.path) { _, input -> input.copyTo(out, 256 * 1024) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            log("保存しました: ${file.name}")
            countSaved()
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    // ---- 位置情報（send_locationinfo.cgi） ----

    /** 設定がオンなら位置情報の監視を始め、届くたびに A01 へ登録する（撮影した写真の Exif に入る） */
    fun startGeotagIfEnabled() {
        if (!A01Settings.load(context).geotag) {
            geo.stop()
            return
        }
        if (_state.value.conn != ConnState.CONNECTED) return
        geo.start { loc -> scope.launch { sendLocation(loc) } }
    }

    /** 設定をオフにしたとき: 監視をやめ、カメラに登録済みの位置も消す */
    fun stopGeotag() {
        geo.stop()
        if (_state.value.conn == ConnState.CONNECTED) {
            scope.launch { runCatching { camera.clearLocationInfo() }.onSuccess { log("位置情報の登録を消しました") } }
        }
    }

    private fun sendLocation(loc: android.location.Location) {
        if (_state.value.conn != ConnState.CONNECTED) return
        val nmea = Nmea.sentences(
            loc.latitude, loc.longitude,
            altitudeM = if (loc.hasAltitude()) loc.altitude else null,
            time = java.time.Instant.ofEpochMilli(loc.time),
            speedMps = if (loc.hasSpeed()) loc.speed.toDouble() else null,
            bearingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else null,
        )
        runCatching { camera.sendLocationInfo(nmea) }
            .onSuccess {
                val first = lastGeoSentAt == 0L
                lastGeoSentAt = System.currentTimeMillis()
                if (first) log("位置情報を登録しました（%.5f, %.5f ±%.0fm）".format(loc.latitude, loc.longitude, loc.accuracy))
            }
            .onFailure { log("位置情報の登録失敗: ${it.message}") }
    }

    // ---- カメラ内 RAW 現像（edit_raw.cgi、試験実装） ----

    /** 現像パラメータの候補プロパティの、今の値と選択肢 */
    data class RawParam(val name: String, val current: String, val choices: List<String>)

    suspend fun rawEditParams(): List<RawParam> = withContext(Dispatchers.IO) {
        opMutex.withLock {
            RawEdit.PROPERTY_CANDIDATES.mapNotNull { name ->
                runCatching {
                    val d = camera.getCameraPropertyDesc(name)
                    val cur = RawEdit.plainValue(d["value"] ?: camera.getCameraProperty(name) ?: return@runCatching null)
                    val choices = d["enum"]?.split(' ')?.filter { it.isNotBlank() }.orEmpty()
                    RawParam(name, cur, choices)
                }.onFailure { log("プロパティ $name を読めません: ${it.message}") }.getOrNull()
            }
        }
    }

    /**
     * カメラ内 RAW 現像。preview=true なら結果の JPEG を返す（カードには保存しない）。
     * false ならカードに JPEG を保存し、アルバムを読み直す。onProgress は 0..1。
     */
    suspend fun developRaw(
        file: OpcFile,
        body: String,
        preview: Boolean,
        mode: CameraMode = CameraMode.PLAY,
        onProgress: (Float) -> Unit = {},
    ): Bitmap? =
        withContext(Dispatchers.IO) {
            opMutex.withLock {
                _state.update { it.copy(busy = if (preview) "RAW 現像（プレビュー）" else "RAW 現像（保存）") }
                try {
                    requireConnected()
                    stopLiveViewInternal()
                    switchMode(mode)
                    // 完了通知を取りこぼさないよう、送る前から受け始める
                    val rawEvents = Channel<CameraEvent>(Channel.UNLIMITED)
                    val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                        events.collect { if (it.event == A01Event.PROGRESS || it.event == A01Event.RAW_EDIT_COMPLETED) rawEvents.send(it) }
                    }
                    try {
                    log("edit_raw: ${file.path} method=${if (preview) "preview" else "store"} 本文=${body.replace("\n", " ").take(300)}")
                    val r = camera.editRaw(file.path, body, preview)
                    if (r.body.isNotEmpty()) log("edit_raw 応答: ${r.text().take(300)}")
                    // 公式 SDK と同じく、進捗イベントを受けながら完了イベントを待つ（SDK はイベント間 10 秒で打ち切り。A01 の現像時間が不明なので 30 秒待つ）
                    var done = false
                    while (!done) {
                        val e = withTimeoutOrNull(30_000) { rawEvents.receive() }
                            ?: throw IllegalStateException("カメラから RAW 現像の完了通知が来ません")
                        if (e.event == A01Event.RAW_EDIT_COMPLETED) done = true
                        else RawEdit.progress(e.xml)?.let(onProgress)
                    }
                    } finally {
                        collector.cancel()
                    }
                    log("RAW 現像完了")
                    runCatching { camera.getState() }.onSuccess { st -> _state.update { it.copy(cameraState = st) } }
                    if (preview) {
                        val jpeg = camera.getRawEditPreview()
                        log("現像プレビュー ${jpeg.size / 1024} KB")
                        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    } else {
                        runCatching { _media.value = camera.listAllMedia() }
                        log("カードに保存しました")
                        null
                    }
                } finally {
                    _state.update { it.copy(busy = null) }
                }
            }
        }

    // ---- 電源オフ・切断 ----

    fun powerOff() = launchOp("電源オフ") {
        stopLiveViewInternal()
        runCatching { camera.powerOff() }.onFailure { log("exec_pwoff: ${it.message}") }
        log("電源オフを送りました")
        disconnectInternal()
    }

    fun disconnect() = launchOp("切断") {
        stopLiveViewInternal()
        if (_state.value.conn == ConnState.CONNECTED) {
            runCatching { switchMode(CameraMode.STANDALONE) }
            runCatching { camera.stopPushEvent() }
        }
        disconnectInternal()
    }

    private fun disconnectInternal() {
        geo.stop()
        eventReceiver?.stop()
        eventReceiver = null
        wifi.release()
        network = null
        http.socketFactory = SocketFactory.getDefault()
        _media.value = emptyList()
        thumbCache.evictAll()
        _state.value = UiState()
    }

    /** アプリがバックグラウンドへ行くときはスタンドアロンに戻す（仕様書の注意事項） */
    fun onAppBackground() {
        if (_state.value.conn != ConnState.CONNECTED) return
        launchOp("待機") {
            stopLiveViewInternal()
            runCatching { switchMode(CameraMode.STANDALONE) }
        }
    }

    private fun requireConnected() {
        check(_state.value.conn == ConnState.CONNECTED) { "A01 に接続していません" }
    }
}
