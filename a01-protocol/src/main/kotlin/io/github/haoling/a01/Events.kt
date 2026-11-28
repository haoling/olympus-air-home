package io.github.haoling.a01

import java.io.DataInputStream
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/** カメライベント（appID=2 の event 番号） */
object A01Event {
    const val BATTERY_CHANGED = 5
    const val RECORD_IMAGE_REQUEST_OLD = 6
    const val FOCUS_RESULT = 101
    const val READY_TO_TAKE = 102
    const val TAKE_STARTED = 103
    const val TAKE_COMPLETED = 106
    const val TAKE_FINISHED = 107
    const val RECVIEW_READY = 108
    const val MOVIE_STOPPED = 110
    const val PROGRESS = 111
    const val RECORD_IMAGE_REQUEST = 117
    const val LENS_CHANGED = 120
    /** カメラ内 RAW 現像の完了（EDIT_RAW_CMP） */
    const val RAW_EDIT_COMPLETED = 121
    const val ZOOM_STOPPED = 122
    const val MEDIA_CHANGED = 132
    const val TEMPERATURE_CHANGED = 133
    const val ALL_PROTECT_RELEASED = 134
    const val MOVIE_STARTED = 135
    const val MODE_SWITCHED = 201
    const val PROPERTY_CHANGED = 206

    fun name(event: Int): String = when (event) {
        BATTERY_CHANGED -> "バッテリー残量変化"
        FOCUS_RESULT -> "合焦結果"
        READY_TO_TAKE -> "撮影準備完了"
        TAKE_STARTED -> "撮影開始"
        TAKE_COMPLETED -> "撮影完了"
        TAKE_FINISHED -> "撮影終了処理完了"
        RECVIEW_READY -> "撮影確認画像生成完了"
        MOVIE_STOPPED -> "動画撮影停止"
        PROGRESS -> "進捗"
        RECORD_IMAGE_REQUEST, RECORD_IMAGE_REQUEST_OLD -> "記録画像転送要求"
        LENS_CHANGED -> "レンズ状態変化"
        RAW_EDIT_COMPLETED -> "RAW現像完了"
        ZOOM_STOPPED -> "ズーム駆動停止"
        MEDIA_CHANGED -> "メディア状態変化"
        TEMPERATURE_CHANGED -> "撮像温度変化"
        ALL_PROTECT_RELEASED -> "全プロテクト解除完了"
        MOVIE_STARTED -> "動画撮影開始"
        MODE_SWITCHED -> "動作モード切替完了"
        PROPERTY_CHANGED -> "プロパティ変化"
        else -> "イベント$event"
    }
}

data class CameraEvent(val appId: Int, val event: Int, val xml: String) {
    val values: Map<String, String> get() = Xml.allValues(xml)
    override fun toString(): String = "${A01Event.name(event)}($appId/$event)${if (xml.isNotBlank()) " " + values else ""}"
}

/**
 * イベント通知の TCP セッション。start_pushevent.cgi を送ってからカメラ側の [port] に接続する。
 * フォーマット: [appID:1][event:1][length:2][付帯情報 XML]
 */
class EventReceiver(
    private val host: String = OpcHttp.DEFAULT_HOST,
    private val port: Int = DEFAULT_PORT,
    private val socketFactory: SocketFactory = SocketFactory.getDefault(),
) {
    companion object { const val DEFAULT_PORT = 65000 }

    private var socket: Socket? = null
    private var thread: Thread? = null

    fun start(onEvent: (CameraEvent) -> Unit, onClosed: (Throwable?) -> Unit = {}) {
        stop()
        val s = socketFactory.createSocket()
        s.connect(InetSocketAddress(host, port), 5_000)
        s.soTimeout = 0
        socket = s
        val t = Thread({
            var error: Throwable? = null
            try {
                val input = DataInputStream(s.getInputStream().buffered())
                while (!Thread.currentThread().isInterrupted) {
                    val appId = input.readUnsignedByte()
                    val event = input.readUnsignedByte()
                    val len = input.readUnsignedShort()
                    val data = ByteArray(len)
                    input.readFully(data)
                    onEvent(CameraEvent(appId, event, String(data, Charsets.UTF_8)))
                }
            } catch (_: EOFException) {
            } catch (e: Throwable) {
                if (!s.isClosed) error = e
            }
            onClosed(error)
        }, "A01-Events")
        t.isDaemon = true
        t.start()
        thread = t
    }

    fun stop() {
        thread?.interrupt()
        runCatching { socket?.close() }
        socket = null
        thread = null
    }
}
