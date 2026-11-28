package io.github.haoling.airhome

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper

/**
 * 撮影位置の付加用に、スマホの現在地を監視する（Google Play 開発者サービスは使わない）。
 * A01 接続中だけ動かし、届いた位置を [A01Controller] が send_locationinfo.cgi で登録する。
 */
class GeoTagger(private val context: Context, private val log: (String) -> Unit) {
    private val lm = context.getSystemService(LocationManager::class.java)
    private var listener: LocationListener? = null
    @Volatile private var latest: Location? = null

    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** 直近の位置（10 分以内のもの） */
    fun last(): Location? = latest?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000 }

    @SuppressLint("MissingPermission")
    fun start(onLocation: (Location) -> Unit) {
        if (listener != null) return
        if (lm == null) return
        if (!hasPermission()) {
            log("位置情報の権限がないため、撮影位置は付きません（設定画面で許可してください）")
            return
        }
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                add(LocationManager.FUSED_PROVIDER)
            } else {
                if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
            }
        }
        if (providers.isEmpty()) {
            log("端末の位置情報がオフです")
            return
        }
        val l = LocationListener { loc ->
            val prev = latest
            // 精度の悪い古い位置で上書きしない
            if (prev == null || loc.time >= prev.time) {
                latest = loc
                onLocation(loc)
            }
        }
        listener = l
        providers.forEach { p ->
            runCatching { lm.getLastKnownLocation(p) }.getOrNull()?.let { if (latest == null || it.time > latest!!.time) latest = it }
            runCatching { lm.requestLocationUpdates(p, 30_000L, 10f, l, Looper.getMainLooper()) }
                .onFailure { log("位置情報の取得を始められません（$p）: ${it.message}") }
        }
        last()?.let(onLocation)
        log("撮影位置の付加: オン（${providers.joinToString()}）")
    }

    fun stop() {
        listener?.let { l -> runCatching { lm?.removeUpdates(l) } }
        listener = null
    }
}
