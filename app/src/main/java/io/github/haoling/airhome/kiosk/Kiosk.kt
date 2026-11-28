package io.github.haoling.airhome.kiosk

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import io.github.haoling.airhome.MainActivity

/**
 * キオスク化（デバイスオーナー権限での設定）。
 * - ホームをこのアプリに固定（ほかのランチャーを選べなくする）
 * - ロックタスク（画面固定）で、許可したアプリ以外に出られなくする
 * - 実行時権限（BLE・通知）を自動で許可
 * デバイスオーナーでなければ何もしない（普通のホームアプリとして動く）。
 */
object Kiosk {
    private const val TAG = "A01Kiosk"

    /** ロックタスク中でも開けるアプリ（入っていないものは無視される） */
    val ALLOWED_PACKAGES = listOf(
        "com.google.android.apps.photos", // Google フォト（アップロード）
        "com.adobe.lrmobile", // Lightroom（写真加工）
        "dev.imranr.obtainium", // Obtainium（このアプリの更新）
        "dev.imranr.obtainium.fdroid",
        "com.android.settings", // Wi-Fi 接続の確認ダイアログなど
        "com.google.android.packageinstaller", // 更新のインストール画面
        "com.android.packageinstaller",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
    )

    fun dpm(context: Context): DevicePolicyManager = context.getSystemService(DevicePolicyManager::class.java)

    fun admin(context: Context) = ComponentName(context, AdminReceiver::class.java)

    fun isDeviceOwner(context: Context) = dpm(context).isDeviceOwnerApp(context.packageName)

    fun isLockTaskActive(context: Context): Boolean =
        context.getSystemService(ActivityManager::class.java).lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE

    fun applyPolicies(context: Context) {
        if (!isDeviceOwner(context)) return
        val dpm = dpm(context)
        val admin = admin(context)
        runCatching {
            dpm.setLockTaskPackages(admin, (listOf(context.packageName) + ALLOWED_PACKAGES).toTypedArray())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // 時計・電池の表示、ロック画面、電源ボタン長押しメニュー、ホームボタンは使えるようにする
                dpm.setLockTaskFeatures(
                    admin,
                    DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO or
                        DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD or
                        DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or
                        DevicePolicyManager.LOCK_TASK_FEATURE_HOME,
                )
            }
        }.onFailure { Log.w(TAG, "lock task policy", it) }

        runCatching {
            val home = IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
            dpm.addPersistentPreferredActivity(admin, home, ComponentName(context, MainActivity::class.java))
        }.onFailure { Log.w(TAG, "home", it) }

        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        perms.forEach { p ->
            runCatching {
                dpm.setPermissionGrantState(admin, context.packageName, p, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
            }.onFailure { Log.w(TAG, "grant $p", it) }
        }
    }

    /** 画面固定を始める（デバイスオーナーで、キオスクが有効なときだけ） */
    fun enterIfEnabled(activity: Activity, enabled: Boolean) {
        if (!enabled || !isDeviceOwner(activity) || isLockTaskActive(activity)) return
        runCatching { activity.startLockTask() }.onFailure { Log.w(TAG, "startLockTask", it) }
    }

    fun exit(activity: Activity) {
        if (isLockTaskActive(activity)) runCatching { activity.stopLockTask() }
    }

    /**
     * デバイスオーナーをやめる（アンインストールや別端末への移行の前に使う）。
     * ホーム固定・画面固定も外す。
     */
    fun releaseDeviceOwner(activity: Activity) {
        if (!isDeviceOwner(activity)) return
        exit(activity)
        val dpm = dpm(activity)
        val admin = admin(activity)
        runCatching { dpm.clearPackagePersistentPreferredActivities(admin, activity.packageName) }
        runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
        @Suppress("DEPRECATION")
        runCatching { dpm.clearDeviceOwnerApp(activity.packageName) }
    }
}
