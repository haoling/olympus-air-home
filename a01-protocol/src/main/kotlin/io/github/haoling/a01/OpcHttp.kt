package io.github.haoling.a01

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

class OpcException(val statusCode: Int, message: String) : IOException(message)

/**
 * A01 の HTTP コマンド通信だけを行う最小の HTTP/1.1 クライアント。
 * - Socket を自前で張るので、Android の Network.socketFactory を渡せば A01 の Wi-Fi に固定できる
 * - 1 リクエスト 1 接続（Connection: close）。カメラが同時接続に弱いのでリクエストは直列化する
 */
class OpcHttp(
    val host: String = DEFAULT_HOST,
    val port: Int = 80,
    @Volatile var socketFactory: SocketFactory = SocketFactory.getDefault(),
    var connectTimeoutMs: Int = 5_000,
    var readTimeoutMs: Int = 20_000,
) {
    companion object {
        const val DEFAULT_HOST = "192.168.0.10"
        const val USER_AGENT = "OlympusCameraKit"
    }

    class Response(val code: Int, val headers: Map<String, String>, val body: ByteArray) {
        fun header(name: String): String? = headers[name.lowercase()]
        fun text(): String = String(body, Charsets.UTF_8)
    }

    private val lock = Any()

    fun get(target: String, timeoutMs: Int = readTimeoutMs): Response =
        execute("GET", target, null, timeoutMs) { code, headers, input, length ->
            Response(code, headers, readBody(input, length))
        }

    fun postXml(target: String, xml: String, timeoutMs: Int = readTimeoutMs): Response =
        post(target, xml, "text/xml", timeoutMs)

    /** 任意の Content-Type で POST する（非公開 CGI は text/plain を使う） */
    fun post(target: String, body: String, contentType: String, timeoutMs: Int = readTimeoutMs): Response =
        execute("POST", target, body.toByteArray(Charsets.UTF_8), timeoutMs, contentType) { code, headers, input, length ->
            Response(code, headers, readBody(input, length))
        }

    /**
     * 本体をストリームで受け取る（オリジナル画像など大きいファイル向け）。
     * [handler] には Content-Length（不明なら -1）とストリームが渡される。
     */
    fun <T> getStream(target: String, timeoutMs: Int = readTimeoutMs, handler: (Long, InputStream) -> T): T =
        execute("GET", target, null, timeoutMs) { code, headers, input, length ->
            if (code != 200) throw OpcException(code, "HTTP $code: $target ${String(readBody(input, length))}")
            handler(length, input)
        }

    private fun <T> execute(
        method: String,
        target: String,
        body: ByteArray?,
        timeoutMs: Int,
        contentType: String = "text/xml",
        handler: (Int, Map<String, String>, InputStream, Long) -> T,
    ): T = synchronized(lock) {
        require(target.startsWith("/")) { "target は / で始めてください: $target" }
        val socket: Socket = socketFactory.createSocket()
        socket.use { s ->
            s.soTimeout = timeoutMs
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), connectTimeoutMs)
            val req = StringBuilder()
                .append(method).append(' ').append(target).append(" HTTP/1.1\r\n")
                .append("Host: ").append(host).append("\r\n")
                .append("User-Agent: ").append(USER_AGENT).append("\r\n")
                .append("X-Protocol: ").append(USER_AGENT).append("\r\n")
                .append("Connection: close\r\n")
            if (body != null) {
                req.append("Content-Type: ").append(contentType).append("\r\n")
                req.append("Content-Length: ").append(body.size).append("\r\n")
            }
            req.append("\r\n")
            val out = s.getOutputStream()
            out.write(req.toString().toByteArray(Charsets.US_ASCII))
            if (body != null) out.write(body)
            out.flush()

            val input = BufferedInputStream(s.getInputStream(), 64 * 1024)
            val status = readLine(input) ?: throw IOException("応答がありません: $target")
            val parts = status.split(' ', limit = 3)
            val code = parts.getOrNull(1)?.toIntOrNull() ?: throw IOException("不正なステータス行: $status")
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val i = line.indexOf(':')
                if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
            }
            // 大きい応答（desclist など）は chunked で来ることがある。最後のチャンクで終わりにする（切断を待たない）
            if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
                handler(code, headers, ChunkedInputStream(input), -1L)
            } else {
                val length = headers["content-length"]?.toLongOrNull() ?: -1L
                handler(code, headers, input, length)
            }
        }
    }

    /** CRLF / LF / CR のどれで終わる行も読む（仕様書に「すべて解釈する」とあるため） */
    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val c = input.read()
            if (c < 0) return if (buf.size() == 0) null else buf.toString(Charsets.ISO_8859_1.name())
            if (c == '\n'.code) break
            if (c == '\r'.code) {
                input.mark(1)
                val n = input.read()
                if (n != '\n'.code && n >= 0) input.reset()
                break
            }
            buf.write(c)
        }
        return buf.toString(Charsets.UTF_8.name())
    }

    private fun readBody(input: InputStream, length: Long): ByteArray {
        if (length == 0L) return ByteArray(0)
        if (length > 0) {
            val data = ByteArray(length.toInt())
            var off = 0
            while (off < data.size) {
                val r = input.read(data, off, data.size - off)
                if (r < 0) throw IOException("本体が途中で切れました ($off/$length)")
                off += r
            }
            return data
        }
        return input.readBytes() // Content-Length なし: 切断まで読む
    }
}

/** HTTP/1.1 の chunked 転送を解く。サイズ 0 のチャンクで EOF を返す */
internal class ChunkedInputStream(private val input: InputStream) : InputStream() {
    private var remaining = 0L
    private var done = false

    private fun nextChunk(): Boolean {
        if (done) return false
        var line = readAsciiLine() ?: run { done = true; return false }
        if (line.isEmpty()) line = readAsciiLine() ?: run { done = true; return false } // 前のチャンクの後ろの CRLF
        val size = line.substringBefore(';').trim().toLongOrNull(16) ?: throw IOException("不正なチャンク: $line")
        if (size == 0L) {
            // トレーラーを読み飛ばす
            while (true) { val t = readAsciiLine() ?: break; if (t.isEmpty()) break }
            done = true
            return false
        }
        remaining = size
        return true
    }

    private fun readAsciiLine(): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    override fun read(): Int {
        if (remaining == 0L && !nextChunk()) return -1
        val c = input.read()
        if (c < 0) { done = true; return -1 }
        remaining--
        return c
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (remaining == 0L && !nextChunk()) return -1
        val n = input.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n < 0) { done = true; return -1 }
        remaining -= n
        return n
    }
}
