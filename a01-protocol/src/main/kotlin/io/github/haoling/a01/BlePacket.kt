package io.github.haoling.a01

import java.util.UUID

/**
 * A01 の BLE コマンドのパケット組み立て・解析（GATT 部分は持たない純粋なコード）。
 * 仕様: docs/ble-poweron.md
 */
object A01Ble {
    val SERVICE: UUID = UUID.fromString("0391d26e-625b-4736-b4da-3bb0910ecec5")
    /** コマンド書き込み / ACK 通知 */
    val CMD_CHAR: UUID = UUID.fromString("d15464da-de00-41d4-bec8-7c2b2cc8b2ee")
    /** 詳細レスポンス通知 / ACK 書き込み */
    val RESP_CHAR: UUID = UUID.fromString("59168c27-b5cd-40c7-9ee0-f5ec2e927346")
    /** カメラからのプッシュ通知 / ACK 書き込み */
    val PUSH_CHAR: UUID = UUID.fromString("5f5248ff-d66b-40b8-a8cc-833bbf3226c3")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    const val CID_EXEC_PWOFF = 1
    const val CID_GET_STATE = 10
    const val CID_SET_PASSWORD = 12 // OID 1=設定, 2=認証
    const val CID_EXEC_PWON = 15    // param 1=撮影準備して起動, 2=通常起動
    const val CID_GET_PASSWORD_ENABLE = 27

    const val PWON_PREPARE = 1
    const val PWON_NORMAL = 2

    const val STATUS_OK = 0
    const val STATUS_OK1 = 1
    const val STATUS_DENIED = 2

    /** `[01][seq][len][cid][01][oid][param...][sum][00]` */
    fun buildCommand(seq: Int, cid: Int, oid: Int, param: ByteArray = ByteArray(0)): ByteArray {
        val app = byteArrayOf(cid.toByte(), 1, oid.toByte()) + param
        val sum = app.fold(0) { acc, b -> acc + (b.toInt() and 0xFF) } and 0xFF
        return byteArrayOf(1, seq.toByte(), app.size.toByte()) + app + byteArrayOf(sum.toByte(), 0)
    }

    /** レスポンス/プッシュに返す ACK（ok=false なら NG） */
    fun buildAck(seq: Int, ok: Boolean = true): ByteArray =
        byteArrayOf(if (ok) 2 else 3, seq.toByte(), 0, 0, 0)

    fun isCommandAck(data: ByteArray, seq: Int): Boolean =
        data.size >= 2 && data[0].toInt() == 5 && (data[1].toInt() and 0xFF) == (seq and 0xFF)

    data class Response(val seq: Int, val cid: Int, val oid: Int, val status: Int, val content: ByteArray)

    /**
     * `[04][seq][len][cid][01][oid][status][内容...][sum]` を解析する。壊れていれば null。
     */
    fun parseResponse(data: ByteArray, expectCid: Int? = null, expectOid: Int? = null): Response? {
        if (data.size < 4 || data[0].toInt() != 4) return null
        val n = data[2].toInt() and 0xFF
        if (n < 4 || data.size < 4 + n) return null
        val cid = data[3].toInt() and 0xFF
        val oid = data[5].toInt() and 0xFF
        var sum = 0
        for (i in 3 until 3 + n) sum += data[i].toInt() and 0xFF
        if ((sum and 0xFF) != (data[3 + n].toInt() and 0xFF)) return null
        if (expectCid != null && cid != expectCid) return null
        if (expectOid != null && oid != expectOid) return null
        return Response(
            seq = data[1].toInt() and 0xFF,
            cid = cid,
            oid = oid,
            status = data[6].toInt() and 0xFF,
            content = data.copyOfRange(7, 3 + n),
        )
    }
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02x".format(it.toInt() and 0xFF) }
