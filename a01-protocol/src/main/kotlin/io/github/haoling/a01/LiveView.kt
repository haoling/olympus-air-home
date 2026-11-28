package io.github.haoling.a01

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException

/** RTP 拡張ヘッダから取り出したライブビューの付帯情報 */
data class LiveViewInfo(
    /** EXIF orientation（1=水平, 3=180°, 6=時計回り90°, 8=時計回り270°） */
    val orientation: Int? = null,
    /** 合焦結果 0=なし 1=合焦 2=失敗 と AF 枠 (x, y, w, h) */
    val focus: Int? = null,
    val focusRect: IntArray? = null,
    val remainingShots: Int? = null,
    /** シャッター速度の現在値（分子, 分母） */
    val shutter: Pair<Int, Int>? = null,
    /** F 値 ×10 */
    val aperture10: Int? = null,
    /** 露出補正 ×10 */
    val expComp10: Int? = null,
    val iso: Int? = null,
    val isoAuto: Boolean? = null,
    /** 生の個別情報（function ID → 32bit ワード列） */
    val raw: Map<Int, IntArray> = emptyMap(),
) {
    companion object {
        fun parse(ext: ByteArray): LiveViewInfo {
            val raw = HashMap<Int, IntArray>()
            var off = 0
            while (off + 4 <= ext.size) {
                val id = u16(ext, off)
                val len = u16(ext, off + 2)
                off += 4
                if (off + len * 4 > ext.size) break
                raw[id] = IntArray(len) { i32(ext, off + it * 4) }
                off += len * 4
            }
            val shut = raw[8]
            val iso = raw[12]
            return LiveViewInfo(
                orientation = raw[4]?.getOrNull(0),
                focus = raw[2]?.getOrNull(0),
                focusRect = raw[2]?.takeIf { it.size >= 5 }?.copyOfRange(1, 5),
                remainingShots = raw[5]?.getOrNull(0),
                shutter = shut?.getOrNull(2)?.let { (it ushr 16) to (it and 0xFFFF) },
                aperture10 = raw[9]?.getOrNull(2),
                expComp10 = raw[10]?.getOrNull(2),
                iso = iso?.getOrNull(0),
                isoAuto = iso?.getOrNull(1)?.let { (it ushr 16) != 0 },
                raw = raw,
            )
        }
    }
}

class LiveViewFrame(val jpeg: ByteArray, val info: LiveViewInfo, val timestamp: Long)

/**
 * RTP パケット列から JPEG フレームを組み立てる。
 * - 拡張ヘッダ (X=1) 付きパケットがフレームの先頭、マーカー (M=1) が末尾
 * - シーケンス番号が飛んだフレームは捨てる
 */
class RtpJpegAssembler {
    private val buf = java.io.ByteArrayOutputStream(256 * 1024)
    private var inFrame = false
    private var lastSeq = -1
    private var info = LiveViewInfo()
    private var ts = 0L

    var droppedFrames = 0
        private set

    fun accept(data: ByteArray, length: Int = data.size): LiveViewFrame? {
        if (length < 12) return null
        val b0 = data[0].toInt() and 0xFF
        if (b0 ushr 6 != 2) return null
        val hasExt = (b0 shr 4) and 1 == 1
        val cc = b0 and 0x0F
        val marker = (data[1].toInt() and 0x80) != 0
        val seq = u16(data, 2)
        var off = 12 + cc * 4

        if (hasExt) {
            if (off + 4 > length) return null
            val words = u16(data, off + 2)
            val extStart = off + 4
            val extEnd = extStart + words * 4
            if (extEnd > length) return null
            if (inFrame) droppedFrames++
            buf.reset()
            inFrame = true
            info = LiveViewInfo.parse(data.copyOfRange(extStart, extEnd))
            ts = u32(data, 4)
            off = extEnd
        } else {
            if (!inFrame) { lastSeq = seq; return null }
            if (seq != ((lastSeq + 1) and 0xFFFF)) {
                inFrame = false
                droppedFrames++
                lastSeq = seq
                return null
            }
        }
        lastSeq = seq
        if (off < length) buf.write(data, off, length - off)

        if (marker && inFrame) {
            inFrame = false
            val jpeg = buf.toByteArray()
            val ok = jpeg.size > 4 &&
                (jpeg[0].toInt() and 0xFF) == 0xFF && (jpeg[1].toInt() and 0xFF) == 0xD8 &&
                (jpeg[jpeg.size - 2].toInt() and 0xFF) == 0xFF && (jpeg[jpeg.size - 1].toInt() and 0xFF) == 0xD9
            if (!ok) { droppedFrames++; return null }
            return LiveViewFrame(jpeg, info, ts)
        }
        return null
    }
}

/**
 * UDP でライブビューを受信するスレッド。
 * [bindSocket] で Android の Network.bindSocket(socket) を呼べば A01 の Wi-Fi に固定できる。
 */
class LiveViewReceiver(
    private val bindSocket: (DatagramSocket) -> Unit = {},
) {
    private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    /** ポートを開いて受信を始め、実際のポート番号を返す（port=0 なら空きポート） */
    fun start(port: Int, onFrame: (LiveViewFrame) -> Unit, onError: (Throwable) -> Unit = {}): Int {
        stop()
        val s = DatagramSocket(null)
        s.reuseAddress = true
        s.receiveBufferSize = 1 shl 20
        bindSocket(s)
        s.bind(InetSocketAddress(port))
        socket = s
        val t = Thread({
            val asm = RtpJpegAssembler()
            val buf = ByteArray(65_536)
            val pkt = DatagramPacket(buf, buf.size)
            try {
                while (!Thread.currentThread().isInterrupted) {
                    pkt.setLength(buf.size)
                    s.receive(pkt)
                    asm.accept(buf, pkt.length)?.let(onFrame)
                }
            } catch (e: SocketException) {
                if (!s.isClosed) onError(e)
            } catch (e: Throwable) {
                onError(e)
            }
        }, "A01-LiveView")
        t.isDaemon = true
        t.start()
        thread = t
        return s.localPort
    }

    fun stop() {
        thread?.interrupt()
        socket?.close()
        socket = null
        thread = null
    }
}

internal fun u16(b: ByteArray, off: Int): Int = ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)
internal fun i32(b: ByteArray, off: Int): Int =
    ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
        ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)
internal fun u32(b: ByteArray, off: Int): Long = i32(b, off).toLong() and 0xFFFFFFFFL
