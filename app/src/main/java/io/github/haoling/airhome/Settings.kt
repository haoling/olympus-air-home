package io.github.haoling.airhome

import android.content.Context

/** 接続設定（試作なので SharedPreferences に平文保存。キオスク化の段階で見直す） */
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
) {
    companion object {
        private const val PREF = "a01"

        fun load(context: Context): A01Settings {
            val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            return A01Settings(
                bleAddress = p.getString("bleAddress", "") ?: "",
                bleName = p.getString("bleName", "") ?: "",
                passcode = p.getString("passcode", "") ?: "",
                ssid = p.getString("ssid", "") ?: "",
                wifiPassword = p.getString("wifiPassword", "") ?: "",
                manualWifi = p.getBoolean("manualWifi", false),
                useBle = p.getBoolean("useBle", true),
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
            .apply()
    }
}
