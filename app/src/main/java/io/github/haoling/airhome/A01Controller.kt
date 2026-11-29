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
import io.github.haoling.a01.Nmea
import io.github.haoling.a01.CameraProps
import io.github.haoling.a01.MySet
import io.github.haoling.a01.PropDesc
import io.github.haoling.a01.Shooting
import io.github.haoling.airhome.ble.A01BleWaker
import io.github.haoling.airhome.ble.PowerOnResult
import io.github.haoling.airhome.wifi.A01WifiConnector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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

    private val _props = MutableStateFlow<Map<String, PropDesc>>(emptyMap())
    /** いまの撮影モードで使えるプロパティの値と選択肢（desclist）。ライブビュー中に更新する */
    val props: StateFlow<Map<String, PropDesc>> = _props.asStateFlow()
    private var propsRefreshJob: Job? = null

    val mySets = MySetStore(context)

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
        if (e.event == A01Event.PROPERTY_CHANGED && _state.value.liveViewRunning) schedulePropsRefresh()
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
        loadProps()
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

    // ---- 撮影設定（desclist / setlist） ----

    private val _propsError = MutableStateFlow<String?>(null)
    /** 撮影設定が読めなかったときの理由（設定バーに出す） */
    val propsError: StateFlow<String?> = _propsError.asStateFlow()
    /** desclist で読めるか（だめなら 1 項目ずつ読む） */
    @Volatile private var descListOk = true
    /** 1 項目ずつ読むとき、いまのモードで無かったもの（モードが変わったら忘れる） */
    private val missingProps = HashSet<String>()
    private var missingForMode: String? = null

    /** 撮影設定を読み直す（撮影モードで項目が変わるので、設定を変えるたびに読む） */
    private fun loadProps() {
        if (descListOk) {
            val r = runCatching { camera.getDescList() }
            val d = r.getOrNull()
            if (d != null && "TAKEMODE" in d) {
                publishProps(d, "desclist")
                return
            }
            log("desclist が使えないので 1 項目ずつ読みます（" +
                (r.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "${d?.size ?: 0} 項目、TAKEMODE なし") + "）")
            descListOk = false
        }
        val map = LinkedHashMap<String, PropDesc>()
        var lastError: Throwable? = null
        repeat(4) {
            val mode = map["TAKEMODE"]?.value
            if (mode != null && mode != missingForMode) { missingProps.clear(); missingForMode = mode }
            val names = Shooting.candidateProps(map.mapValues { it.value.value }).filter { it !in map && it !in missingProps }
            if (names.isEmpty()) return@repeat
            names.forEach { n ->
                runCatching { camera.getPropDesc(n) }
                    .onSuccess { d -> if (d != null) map[n] = d else missingProps += n }
                    .onFailure { e -> missingProps += n; if (n == "TAKEMODE") lastError = e }
            }
        }
        if ("TAKEMODE" !in map) {
            val msg = lastError?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "TAKEMODE を読めません"
            log("撮影設定を読めません: $msg")
            _propsError.value = msg
            return
        }
        publishProps(map, "1 項目ずつ")
    }

    private fun publishProps(d: Map<String, PropDesc>, how: String) {
        val first = _props.value.isEmpty()
        _props.value = d
        _propsError.value = null
        _state.update { it.copy(raw = d["RAW"]?.value?.let { v -> v == "ON" }) }
        if (first) log("撮影設定 ${d.size} 項目を読みました（$how、設定できる項目 ${Shooting.panelItems(d).size}）")
    }

    /** 設定バーの「再読み込み」 */
    fun reloadProps() = launchOp("撮影設定の読み込み") {
        requireConnected()
        descListOk = true
        loadProps()
    }

    /** カメラ側で値が変わった（イベント 206）ときは、まとめて 1 回読み直す */
    private fun schedulePropsRefresh() {
        propsRefreshJob?.cancel()
        propsRefreshJob = scope.launch {
            delay(1_500)
            if (_state.value.busy == null && _state.value.liveViewRunning) opMutex.withLock { loadProps() }
        }
    }

    /** 撮影設定を 1 つ変える */
    fun setProp(name: String, value: String) = launchOp("設定変更") {
        requireConnected()
        propsRefreshJob?.cancel()
        camera.setCameraProperty(name, value)
        log("${Shooting.propLabel(name)}: ${Shooting.valueLabel(name, value)}")
        loadProps()
    }

    /** いまの撮影設定をマイセットとして保存（overwrite を渡せばそれを上書き） */
    fun saveMySet(name: String, overwrite: MySet? = null): MySet? {
        val values = Shooting.mySetValues(_props.value)
        if (values.isEmpty()) { log("撮影設定をまだ読めていません"); return null }
        val set = MySet(overwrite?.id ?: System.currentTimeMillis().toString(), name, values)
        mySets.put(set)
        log("マイセット「$name」を保存しました（${values.size} 項目）")
        return set
    }

    /**
     * マイセットを一括で適用する（set_camprop.cgi?com=setlist）。撮影モードでないと書けないので rec にする。
     * 設定できなかった項目は、モード変更のあとに 1 つずつ設定し直す。
     */
    fun applyMySet(set: MySet) = launchOp("マイセット適用") {
        requireConnected()
        propsRefreshJob?.cancel()
        if (_state.value.mode != CameraMode.REC) switchMode(CameraMode.REC)
        val notSet = try {
            camera.setCameraProperties(set.values)
        } catch (e: Exception) {
            log("一括設定できないので 1 つずつ設定します: ${e.message}")
            set.values.keys.toList()
        }
        val failed = ArrayList<String>()
        if (notSet.isNotEmpty()) {
            loadProps()
            CameraProps.orderForSet(set.values.filterKeys { it in notSet }).forEach { (k, v) ->
                if (_props.value[k]?.value == v) return@forEach
                runCatching { camera.setCameraProperty(k, v) }.onFailure { failed += Shooting.propLabel(k) }
            }
        }
        loadProps()
        log("マイセット「${set.name}」を適用しました" + if (failed.isNotEmpty()) "（設定できなかった項目: ${failed.joinToString()}）" else "")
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
        _props.value = emptyMap()
        _propsError.value = null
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
