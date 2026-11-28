package io.github.haoling.airhome.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import io.github.haoling.a01.A01Ble
import io.github.haoling.a01.toHex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.coroutines.resume

class BleException(message: String) : IOException(message)

/** BLE 電源オンの結果 */
enum class PowerOnResult { OK, NEED_PASSCODE, WRONG_PASSCODE }

/**
 * BLE で A01 を電源オンする（OLYCamera.wakeup() 相当）。
 * 手順は docs/ble-poweron.md を参照。ボンディング不要。
 */
@SuppressLint("MissingPermission")
class A01BleWaker(private val context: Context, private val log: (String) -> Unit) {

    private val adapter get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    /**
     * @param address BLE アドレス（分かっていればスキャンを省ける）
     * @param name BLE 名の一部（アドレスがないとき、スキャン結果の絞り込みに使う）
     * @param passcode OA.Central で設定した 6 文字
     */
    suspend fun powerOn(address: String?, name: String?, passcode: String?, prepare: Boolean = false): PowerOnResult {
        val a = adapter ?: throw BleException("Bluetooth が使えません")
        if (!a.isEnabled) throw BleException("Bluetooth がオフです")
        val device = if (!address.isNullOrBlank()) {
            a.getRemoteDevice(address.trim().uppercase())
        } else {
            scan(name) ?: throw BleException("A01 が見つかりませんでした")
        }
        log("BLE 接続: ${device.address}")

        var lastError: Exception? = null
        repeat(3) { attempt ->
            val session = GattSession(device)
            try {
                session.open()
                return session.wakeup(passcode, prepare)
            } catch (e: Exception) {
                lastError = e
                log("BLE 失敗 (${attempt + 1}/3): ${e.message}")
                delay(800)
            } finally {
                session.close()
            }
        }
        throw lastError ?: BleException("BLE 接続に失敗しました")
    }

    private suspend fun scan(name: String?): BluetoothDevice? {
        val scanner = adapter?.bluetoothLeScanner ?: return null
        log("BLE スキャン中…")
        return withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { cont ->
                val cb = object : ScanCallback() {
                    override fun onScanResult(callbackType: Int, result: ScanResult) {
                        val n = result.scanRecord?.deviceName ?: result.device.name ?: ""
                        if (name.isNullOrBlank() || n.contains(name)) {
                            log("見つかりました: ${result.device.address} \"$n\" rssi=${result.rssi}")
                            scanner.stopScan(this)
                            if (cont.isActive) cont.resume(result.device)
                        }
                    }

                    override fun onScanFailed(errorCode: Int) {
                        log("スキャン失敗 code=$errorCode")
                        if (cont.isActive) cont.resume(null)
                    }
                }
                val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(A01Ble.SERVICE)).build()
                val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
                scanner.startScan(listOf(filter), settings, cb)
                cont.invokeOnCancellation { runCatching { scanner.stopScan(cb) } }
            }
        }
    }

    private inner class GattSession(private val device: BluetoothDevice) : BluetoothGattCallback() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var gatt: BluetoothGatt? = null
        private val connected = CompletableDeferred<Unit>()
        private val discovered = CompletableDeferred<Unit>()
        private val opMutex = Mutex()
        @Volatile private var pendingOp: CompletableDeferred<Int>? = null
        private val cmdAck = Channel<ByteArray>(Channel.UNLIMITED)
        private val resp = Channel<ByteArray>(Channel.UNLIMITED)
        private var seq = 1

        private lateinit var cmdChar: BluetoothGattCharacteristic
        private lateinit var respChar: BluetoothGattCharacteristic
        private lateinit var pushChar: BluetoothGattCharacteristic

        suspend fun open() {
            gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)
            withTimeout(10_000) { connected.await() }
            gatt!!.discoverServices()
            withTimeout(10_000) { discovered.await() }
            val service = gatt!!.getService(A01Ble.SERVICE) ?: throw BleException("A01 のサービスがありません")
            cmdChar = service.getCharacteristic(A01Ble.CMD_CHAR) ?: throw BleException("コマンドキャラがありません")
            respChar = service.getCharacteristic(A01Ble.RESP_CHAR) ?: throw BleException("レスポンスキャラがありません")
            pushChar = service.getCharacteristic(A01Ble.PUSH_CHAR) ?: throw BleException("プッシュキャラがありません")
            for (c in listOf(cmdChar, respChar, pushChar)) enableNotify(c)
        }

        suspend fun wakeup(passcode: String?, prepare: Boolean): PowerOnResult {
            runCatching {
                val r = request(A01Ble.CID_GET_PASSWORD_ENABLE, 1, timeoutMs = 10_000)
                log("パスコード保護: ${if (r.content.firstOrNull()?.toInt() == 1) "ON" else "OFF"}")
            }.onFailure { log("パスコード状態の取得に失敗: ${it.message}") }

            val mode = byteArrayOf((if (prepare) A01Ble.PWON_PREPARE else A01Ble.PWON_NORMAL).toByte())
            var r = request(A01Ble.CID_EXEC_PWON, 1, mode)
            if (r.status == A01Ble.STATUS_DENIED) {
                if (passcode.isNullOrBlank()) return PowerOnResult.NEED_PASSCODE
                val auth = request(A01Ble.CID_SET_PASSWORD, 2, passcode.toByteArray(Charsets.US_ASCII))
                if (auth.status != A01Ble.STATUS_OK) return PowerOnResult.WRONG_PASSCODE
                r = request(A01Ble.CID_EXEC_PWON, 1, mode)
            }
            if (r.status != A01Ble.STATUS_OK && r.status != A01Ble.STATUS_OK1) {
                throw BleException("電源オンが拒否されました (status=${r.status})")
            }
            log("BLE 電源オン OK")
            return PowerOnResult.OK
        }

        private suspend fun request(cid: Int, oid: Int, param: ByteArray = ByteArray(0), timeoutMs: Long = 15_000): A01Ble.Response {
            while (cmdAck.tryReceive().isSuccess) { /* 古い通知を捨てる */ }
            while (resp.tryReceive().isSuccess) { }
            val s = seq
            seq = (seq + 1) and 0xFF
            val pkt = A01Ble.buildCommand(s, cid, oid, param)
            log("cmd  -> ${pkt.toHex()}")
            write(cmdChar, pkt)
            val ack = withTimeout(3_000) { cmdAck.receive() }
            if (!A01Ble.isCommandAck(ack, s)) throw BleException("ACK が想定外: ${ack.toHex()}")
            val raw = withTimeout(timeoutMs) { resp.receive() }
            log("resp <- ${raw.toHex()}")
            val parsed = A01Ble.parseResponse(raw, cid, oid)
            write(respChar, A01Ble.buildAck(raw.getOrElse(1) { 0 }.toInt() and 0xFF, parsed != null))
            return parsed ?: throw BleException("レスポンスが壊れています: ${raw.toHex()}")
        }

        private suspend fun enableNotify(c: BluetoothGattCharacteristic) = opMutex.withLock {
            val g = gatt!!
            if (!g.setCharacteristicNotification(c, true)) throw BleException("通知を有効にできません ${c.uuid}")
            val d = c.getDescriptor(A01Ble.CCCD) ?: throw BleException("CCCD がありません ${c.uuid}")
            val op = CompletableDeferred<Int>().also { pendingOp = it }
            val started = if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                g.writeDescriptor(d)
            }
            if (!started) throw BleException("CCCD 書き込みを開始できません")
            val st = withTimeout(5_000) { op.await() }
            if (st != BluetoothGatt.GATT_SUCCESS) throw BleException("CCCD 書き込み失敗 status=$st")
        }

        private suspend fun write(c: BluetoothGattCharacteristic, value: ByteArray) = opMutex.withLock {
            val g = gatt ?: throw BleException("切断されています")
            val op = CompletableDeferred<Int>().also { pendingOp = it }
            val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            val started = if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, value, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = value
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
            if (!started) throw BleException("書き込みを開始できません")
            val st = withTimeout(5_000) { op.await() }
            if (st != BluetoothGatt.GATT_SUCCESS) throw BleException("書き込み失敗 status=$st")
        }

        fun close() {
            runCatching { gatt?.disconnect() }
            runCatching { gatt?.close() }
            gatt = null
            scope.cancel()
        }

        // ---- コールバック ----

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(Unit)
            } else {
                val e = BleException("切断されました (status=$status, state=$newState)")
                connected.completeExceptionally(e)
                discovered.completeExceptionally(e)
                pendingOp?.completeExceptionally(e)
                cmdAck.close(e)
                resp.close(e)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) discovered.complete(Unit)
            else discovered.completeExceptionally(BleException("サービス探索失敗 status=$status"))
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            pendingOp?.complete(status)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            pendingOp?.complete(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            onNotify(c, value.copyOf())
        }

        @Deprecated("Android 12 以前用")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            // Android 13 以降は上のオーバーロードも呼ばれるので二重処理しない
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                onNotify(c, c.value?.copyOf() ?: return)
            }
        }

        private fun onNotify(c: BluetoothGattCharacteristic, value: ByteArray) {
            when (c.uuid) {
                A01Ble.CMD_CHAR -> cmdAck.trySend(value)
                A01Ble.RESP_CHAR -> resp.trySend(value)
                A01Ble.PUSH_CHAR -> {
                    log("push <- ${value.toHex()}")
                    if (value.size >= 2) scope.launch {
                        runCatching { write(pushChar, A01Ble.buildAck(value[1].toInt() and 0xFF)) }
                    }
                }
            }
        }
    }
}
