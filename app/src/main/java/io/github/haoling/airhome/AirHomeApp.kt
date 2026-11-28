package io.github.haoling.airhome

import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import io.github.haoling.airhome.kiosk.Kiosk
import io.github.haoling.airhome.upload.UploadController
import io.github.haoling.airhome.wifi.InternetWifi

class AirHomeApp : Application() {
    lateinit var controller: A01Controller
        private set
    lateinit var internetWifi: InternetWifi
        private set
    lateinit var uploader: UploadController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = A01Controller(this)
        internetWifi = InternetWifi(this, controller::log)
        uploader = UploadController(this, controller, internetWifi)

        Kiosk.applyPolicies(this)
        // 前回アップロード中に落ちていたら、インターネット側 Wi-Fi が残っているので消す
        internetWifi.remove()

        registerScreenEvents()
    }

    /**
     * ロック解除＝A01 起動。
     * - USER_PRESENT: ロック画面を解除した
     * - SCREEN_ON: ロック画面がない設定のときは画面オンで解除扱い
     * - SCREEN_OFF: 設定によって A01 の電源を切る
     * これらはマニフェストでは受け取れないので、プロセス内で登録する（ホームアプリなので普段は生きている）。
     */
    private fun registerScreenEvents() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_USER_PRESENT -> controller.autoConnect("ロック解除")
                    Intent.ACTION_SCREEN_ON -> if (!keyguard.isKeyguardLocked) controller.autoConnect("画面オン")
                    Intent.ACTION_SCREEN_OFF -> onScreenOff()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun onScreenOff() {
        if (uploader.active) return
        if (A01Settings.load(this).powerOffOnScreenOff && controller.state.value.conn == ConnState.CONNECTED) {
            controller.log("画面オフなので A01 の電源を切ります")
            controller.powerOff()
        }
    }
}
