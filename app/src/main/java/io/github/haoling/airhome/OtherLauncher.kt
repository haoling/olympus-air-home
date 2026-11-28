package io.github.haoling.airhome

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import io.github.haoling.airhome.kiosk.Kiosk

/** 端末に入っているほかのホームアプリ（ランチャー） */
data class LauncherApp(val packageName: String, val activityName: String, val label: String)

object OtherLauncher {
    fun list(context: Context): List<LauncherApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        return pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .map { it.activityInfo }
            .filter { it.packageName != context.packageName && it.exported }
            // 「ホーム選択」用の Android 内部の画面（ResolverActivity / FallbackHome）は除く
            .filter { it.packageName != "android" && !it.name.endsWith("FallbackHome") }
            .map { LauncherApp(it.packageName, it.name, it.loadLabel(pm).toString()) }
            .distinctBy { it.packageName + "/" + it.activityName }
            .sortedBy { it.label }
    }

    /** 設定で選んだホームアプリを開く。画面固定中なら一時的に外す（戻ってくると再び固定される） */
    fun launch(activity: Activity) {
        val s = A01Settings.load(activity)
        val target = list(activity).firstOrNull { it.packageName == s.otherLauncherPackage }
            ?: list(activity).singleOrNull()
        if (target == null) {
            Toast.makeText(activity, "設定画面で開くホームアプリを選んでください", Toast.LENGTH_LONG).show()
            return
        }
        Kiosk.exit(activity)
        val i = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setComponent(ComponentName(target.packageName, target.activityName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { activity.startActivity(i) }
            .onFailure { Toast.makeText(activity, "${target.label} を開けませんでした", Toast.LENGTH_LONG).show() }
    }
}
