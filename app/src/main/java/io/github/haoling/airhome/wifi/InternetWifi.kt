package io.github.haoling.airhome.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import io.github.haoling.airhome.kiosk.Kiosk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.IOException

/**
 * インターネット側 Wi-Fi（自宅のルーターなど）。アップロードの間だけ使う。
 *
 * デバイスオーナーなら、接続するときに端末へネットワークを登録し、終わったら削除する。
 * 普段は端末に保存されていないので、勝手につながって Google フォトが同期し始めることはない。
 * （WifiManager.addNetwork などは Android 10 以降デバイスオーナーにだけ許されている）
 *
 * デバイスオーナーでなければ登録・削除はできないので、Android の Wi-Fi 画面で手動で選んでもらう。
 */
class InternetWifi(context: Context, private val log: (String) -> Unit) {
    private val app = context.applicationContext
    private val wm = app.getSystemService(WifiManager::class.java)
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val prefs = app.getSharedPreferences("internet_wifi", Context.MODE_PRIVATE)

    val canManage: Boolean get() = Kiosk.isDeviceOwner(app)

    @Suppress("DEPRECATION")
    fun ensureWifiOn() {
        if (!wm.isWifiEnabled && canManage) {
            log("Wi-Fi をオンにします")
            wm.setWifiEnabled(true)
        }
    }

    /** 登録して接続し、インターネットに出られる（VALIDATED）まで待つ */
    @Suppress("DEPRECATION")
    suspend fun connect(ssid: String, passphrase: String, timeoutMs: Long = 60_000): Network {
        check(canManage) { "デバイスオーナーでないので Wi-Fi を切り替えられません" }
        ensureWifiOn()
        remove()
        val conf = WifiConfiguration().apply {
            SSID = "\"$ssid\""
            if (passphrase.isEmpty()) {
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            } else {
                preSharedKey = "\"$passphrase\""
            }
        }
        val id = wm.addNetwork(conf)
        if (id == -1) throw IOException("Wi-Fi「$ssid」を登録できませんでした")
        prefs.edit().putInt("netId", id).apply()
        log("インターネット側 Wi-Fi に接続: $ssid")
        wm.enableNetwork(id, true)
        wm.reconnect()
        return waitForInternet(timeoutMs)
    }

    /** いまインターネットに出られる Wi-Fi がつながるまで待つ（手動で選んだ場合用） */
    suspend fun waitForInternet(timeoutMs: Long): Network {
        current()?.let { return it }
        val result = CompletableDeferred<Network>()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) result.complete(n)
            }
        }
        cm.registerNetworkCallback(request, cb)
        try {
            return withTimeout(timeoutMs) { result.await() }
        } finally {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
    }

    /** インターネットに出られる Wi-Fi */
    fun current(): Network? {
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull {
            val c = cm.getNetworkCapabilities(it) ?: return@firstOrNull false
            c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }

    /** 登録したネットワークを削除して切断する（起動時にも呼んで消し忘れを掃除する） */
    @Suppress("DEPRECATION")
    fun remove() {
        val id = prefs.getInt("netId", -1)
        if (id == -1 || !canManage) return
        runCatching { wm.disableNetwork(id) }
        runCatching { wm.removeNetwork(id) }
        prefs.edit().remove("netId").apply()
        log("インターネット側 Wi-Fi を切断しました")
    }
}
