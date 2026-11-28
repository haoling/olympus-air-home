package io.github.haoling.airhome.wifi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import io.github.haoling.airhome.kiosk.Kiosk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.IOException

/**
 * A01 のアクセスポイント（インターネットなし）に接続する。
 * - WifiNetworkSpecifier で要求する（初回は Android の確認ダイアログが出る）
 * - 返した Network の socketFactory / bindSocket を使えば、モバイル回線や他の Wi-Fi に流れない
 * - [release] するまで接続を保持する
 */
class A01WifiConnector(private val context: Context, private val log: (String) -> Unit) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    /** Wi-Fi がオフならオンにする（デバイスオーナーのときだけできる） */
    @Suppress("DEPRECATION")
    fun ensureWifiOn() {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
        if (!wm.isWifiEnabled && Kiosk.isDeviceOwner(context)) {
            log("Wi-Fi をオンにします")
            wm.setWifiEnabled(true)
        }
    }
    private var callback: ConnectivityManager.NetworkCallback? = null

    @Volatile var network: Network? = null
        private set

    suspend fun connect(ssid: String, passphrase: String, timeoutMs: Long = 60_000): Network {
        release()
        val spec = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .apply { if (passphrase.isNotEmpty()) setWpa2Passphrase(passphrase) }
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()
        val result = CompletableDeferred<Network>()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) {
                network = n
                log("Wi-Fi 接続: $ssid")
                result.complete(n)
            }

            override fun onUnavailable() {
                result.completeExceptionally(IOException("Wi-Fi「$ssid」に接続できませんでした"))
            }

            override fun onLost(n: Network) {
                if (n == network) {
                    log("Wi-Fi 切断: $ssid")
                    network = null
                }
            }
        }
        callback = cb
        log("Wi-Fi 接続要求: $ssid")
        cm.requestNetwork(request, cb, timeoutMs.toInt())
        return withTimeout(timeoutMs + 5_000) { result.await() }
    }

    /** すでに手動で接続している Wi-Fi（インターネットなしのものを優先）を探す */
    fun findCurrentWifi(): Network? {
        @Suppress("DEPRECATION")
        val wifis = cm.allNetworks.filter {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        return wifis.firstOrNull {
            cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true
        } ?: wifis.firstOrNull()
    }

    fun release() {
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        network = null
    }
}
