package io.github.haoling.airhome.kiosk

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/** デバイスオーナー（adb shell dpm set-device-owner）の受け口 */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        Kiosk.applyPolicies(context)
    }
}
