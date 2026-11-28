package io.github.haoling.airhome

import android.content.Context

/** 接続設定（試作なので SharedPreferences に平文保存） */
data class A01Settings(
    val bleAddress: String = "",
    val bleName: String = "",
    val passcode: String = "",
    val ssid: String = "",
    val wifiPassword: String = "",
    /** true なら Wi-Fi はアプリから要求せず、手動で接続済みのものを使う */
    val manualWifi: Boolean = false,
    /** BLE 電源オンを使う */
    val useBle: Boolean = true,
    /** ロック解除（画面オン）で A01 の電源を入れて接続する */
    val autoConnectOnUnlock: Boolean = true,
    /** 画面オフで A01 の電源も切る（false なら接続はそのまま、スタンドアロンに戻すだけ） */
    val powerOffOnScreenOff: Boolean = false,
    /** デバイスオーナーのとき画面固定（キオスク）にする */
    val kioskEnabled: Boolean = true,
    /** アップロード用（インターネット側）Wi-Fi */
    val internetSsid: String = "",
    val internetPassword: String = "",
    /** アップロード開始時に Google フォトを開く（同期のきっかけ） */
    val openPhotosOnUpload: Boolean = true,
    /** 「ほかのホーム」ボタンで開くホームアプリのパッケージ名 */
    val otherLauncherPackage: String = "",
    /** 撮影した写真にスマホの位置情報を付ける（A01 に send_locationinfo.cgi で登録） */
    val geotag: Boolean = false,
) {
    companion object {
        private const val PREF = "a01"

        fun load(context: Context): A01Settings {
            val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val d = A01Settings()
            return A01Settings(
                bleAddress = p.getString("bleAddress", "") ?: "",
                bleName = p.getString("bleName", "") ?: "",
                passcode = p.getString("passcode", "") ?: "",
                ssid = p.getString("ssid", "") ?: "",
                wifiPassword = p.getString("wifiPassword", "") ?: "",
                manualWifi = p.getBoolean("manualWifi", d.manualWifi),
                useBle = p.getBoolean("useBle", d.useBle),
                autoConnectOnUnlock = p.getBoolean("autoConnectOnUnlock", d.autoConnectOnUnlock),
                powerOffOnScreenOff = p.getBoolean("powerOffOnScreenOff", d.powerOffOnScreenOff),
                kioskEnabled = p.getBoolean("kioskEnabled", d.kioskEnabled),
                internetSsid = p.getString("internetSsid", "") ?: "",
                internetPassword = p.getString("internetPassword", "") ?: "",
                openPhotosOnUpload = p.getBoolean("openPhotosOnUpload", d.openPhotosOnUpload),
                otherLauncherPackage = p.getString("otherLauncherPackage", "") ?: "",
                geotag = p.getBoolean("geotag", d.geotag),
            )
        }
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("bleAddress", bleAddress.trim())
            .putString("bleName", bleName.trim())
            .putString("passcode", passcode.trim())
            .putString("ssid", ssid.trim())
            .putString("wifiPassword", wifiPassword)
            .putBoolean("manualWifi", manualWifi)
            .putBoolean("useBle", useBle)
            .putBoolean("autoConnectOnUnlock", autoConnectOnUnlock)
            .putBoolean("powerOffOnScreenOff", powerOffOnScreenOff)
            .putBoolean("kioskEnabled", kioskEnabled)
            .putString("internetSsid", internetSsid.trim())
            .putString("internetPassword", internetPassword)
            .putBoolean("openPhotosOnUpload", openPhotosOnUpload)
            .putString("otherLauncherPackage", otherLauncherPackage)
            .putBoolean("geotag", geotag)
            .apply()
    }
}
