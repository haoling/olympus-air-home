package io.github.haoling.airhome.ui

import android.Manifest
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import io.github.haoling.airhome.AirHomeApp
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.haoling.airhome.A01Settings
import io.github.haoling.airhome.OtherLauncher
import io.github.haoling.airhome.kiosk.Kiosk

@Composable
fun SettingsScreen(activity: Activity, onBack: () -> Unit) {
    var s by remember { mutableStateOf(A01Settings.load(activity)) }
    val isOwner = remember { Kiosk.isDeviceOwner(activity) }
    var confirmRelease by remember { mutableStateOf(false) }
    val launchers = remember { OtherLauncher.list(activity) }
    val controller = (activity.application as AirHomeApp).controller
    val wasGeotag = remember { s.geotag }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.none { it }) {
            s = s.copy(geotag = false)
            controller.log("位置情報の権限が許可されなかったので、撮影位置の付加はオフにしました")
        }
    }
    val save = {
        s.save(activity)
        if (s.geotag) controller.startGeotagIfEnabled() else if (wasGeotag) controller.stopGeotag()
        if (isOwner) {
            if (s.kioskEnabled) Kiosk.enterIfEnabled(activity, true) else Kiosk.exit(activity)
        }
        onBack()
    }
    val open = { i: Intent -> runCatching { activity.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    val openApp = { pkg: String -> activity.packageManager.getLaunchIntentForPackage(pkg)?.let { open(it) } }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        TopBar("設定", onBack = onBack)
        Column(
            Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Section("BLE（電源オン）")
            SwitchRow("BLE で電源オンする", s.useBle) { s = s.copy(useBle = it) }
            OutlinedTextField(s.bleAddress, { s = s.copy(bleAddress = it) }, Modifier.fillMaxWidth(),
                label = { Text("BLE アドレス（例 AA:BB:CC:DD:EE:FF）") }, singleLine = true)
            OutlinedTextField(s.bleName, { s = s.copy(bleName = it) }, Modifier.fillMaxWidth(),
                label = { Text("BLE 名（アドレス未入力時にスキャンで使用）") }, singleLine = true)
            OutlinedTextField(s.passcode, { s = s.copy(passcode = it) }, Modifier.fillMaxWidth(),
                label = { Text("パスコード（6文字）") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation())

            Section("A01 の Wi-Fi")
            SwitchRow("手動で接続した Wi-Fi を使う", s.manualWifi) { s = s.copy(manualWifi = it) }
            OutlinedTextField(s.ssid, { s = s.copy(ssid = it) }, Modifier.fillMaxWidth(),
                label = { Text("A01 の SSID（例 AIR-A01-xxxxxxxx）") }, singleLine = true, enabled = !s.manualWifi)
            PasswordField("A01 の Wi-Fi パスワード", s.wifiPassword, enabled = !s.manualWifi) { s = s.copy(wifiPassword = it) }

            Section("ホーム")
            SwitchRow("ロック解除で A01 を起動して接続", s.autoConnectOnUnlock) { s = s.copy(autoConnectOnUnlock = it) }
            SwitchRow("画面オフで A01 の電源を切る", s.powerOffOnScreenOff) { s = s.copy(powerOffOnScreenOff = it) }

            Section("撮影")
            SwitchRow("撮影した写真に位置情報を付ける", s.geotag) {
                s = s.copy(geotag = it)
                if (it) locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            Text("A01 に接続している間、スマホの現在地をカメラに送ります。写真の Exif に撮影場所が入ります（試験中）",
                style = MaterialTheme.typography.bodySmall)

            Section("アップロード（インターネット側 Wi-Fi）")
            Text(
                if (isOwner) "アップロードの間だけこの Wi-Fi を登録して接続し、終わったら削除します"
                else "デバイスオーナーでないので、インターネット側 Wi-Fi は Android の Wi-Fi 設定に保存しておいてください。アップロード時に A01 から離れると自動でそちらにつながります（30 秒つながらなければ Wi-Fi 画面が開きます）。普段も A01 につないでいないときはその Wi-Fi につながります",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(s.internetSsid, { s = s.copy(internetSsid = it) }, Modifier.fillMaxWidth(),
                label = { Text("SSID") }, singleLine = true, enabled = isOwner)
            PasswordField("パスワード", s.internetPassword, enabled = isOwner) { s = s.copy(internetPassword = it) }
            SwitchRow("アップロード時に Google フォトを開く", s.openPhotosOnUpload) { s = s.copy(openPhotosOnUpload = it) }

            Section("ほかのホーム")
            Text("ホーム画面の「ほかのホーム」で開くホームアプリ", style = MaterialTheme.typography.bodySmall)
            if (launchers.isEmpty()) {
                Text("ほかのホームアプリが入っていません", style = MaterialTheme.typography.bodyMedium)
            }
            launchers.forEach { l ->
                Row(
                    Modifier.fillMaxWidth().clickable { s = s.copy(otherLauncherPackage = l.packageName) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.otherLauncherPackage == l.packageName, onClick = { s = s.copy(otherLauncherPackage = l.packageName) })
                    Text(l.label)
                }
            }

            Section("キオスク")
            Text(
                if (isOwner) "デバイスオーナー: はい（ホーム固定・画面固定が使えます）"
                else "デバイスオーナー: いいえ（普通のホームアプリとして動きます。設定手順は docs/kiosk-setup.md）",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (isOwner) {
                SwitchRow("画面固定（ほかのアプリに出られなくする）", s.kioskEnabled) { s = s.copy(kioskEnabled = it) }
            } else {
                OutlinedButton(onClick = { open(Intent(Settings.ACTION_HOME_SETTINGS)) }, Modifier.fillMaxWidth()) {
                    Text("ホームアプリを選ぶ")
                }
            }

            Button(onClick = save, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("保存") }

            Section("ほかのアプリ")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { openApp("dev.imranr.obtainium") ?: openApp("dev.imranr.obtainium.fdroid") }, Modifier.weight(1f)) {
                    Text("Obtainium")
                }
                OutlinedButton(onClick = { openApp("com.google.android.apps.photos") }, Modifier.weight(1f)) { Text("Google フォト") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { open(Intent(Settings.ACTION_WIFI_SETTINGS)) }, Modifier.weight(1f)) { Text("Wi-Fi 設定") }
                OutlinedButton(onClick = { open(Intent(Settings.ACTION_SETTINGS)) }, Modifier.weight(1f)) { Text("Android 設定") }
            }
            if (isOwner) {
                TextButton(onClick = { confirmRelease = true }, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    Text("デバイスオーナーを解除する")
                }
            }
        }
    }

    if (confirmRelease) {
        AlertDialog(
            onDismissRequest = { confirmRelease = false },
            title = { Text("デバイスオーナーを解除") },
            text = { Text("ホーム固定・画面固定・Wi-Fi の自動切り替えが使えなくなります。アンインストールする前に使います。元に戻すには端末の初期化と adb での再設定が必要です。") },
            confirmButton = {
                TextButton(onClick = { confirmRelease = false; Kiosk.releaseDeviceOwner(activity); onBack() }) { Text("解除する") }
            },
            dismissButton = { TextButton(onClick = { confirmRelease = false }) { Text("やめる") } },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
}

@Composable
private fun PasswordField(label: String, value: String, enabled: Boolean = true, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange)
    }
}
