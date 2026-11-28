package io.github.haoling.airhome.ui

import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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

@Composable
fun SettingsScreen(context: Context, onBack: () -> Unit) {
    var s by remember { mutableStateOf(A01Settings.load(context)) }
    val save = { s.save(context); onBack() }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        TopBar("設定", onBack = onBack)
        Column(
            Modifier.padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("BLE（電源オン）", style = MaterialTheme.typography.titleMedium)
            SwitchRow("BLE で電源オンする", s.useBle) { s = s.copy(useBle = it) }
            OutlinedTextField(s.bleAddress, { s = s.copy(bleAddress = it) }, Modifier.fillMaxWidth(),
                label = { Text("BLE アドレス（例 FC:C2:DE:32:DB:51）") }, singleLine = true)
            OutlinedTextField(s.bleName, { s = s.copy(bleName = it) }, Modifier.fillMaxWidth(),
                label = { Text("BLE 名（アドレス未入力時にスキャンで使用）") }, singleLine = true)
            OutlinedTextField(s.passcode, { s = s.copy(passcode = it) }, Modifier.fillMaxWidth(),
                label = { Text("パスコード（6文字）") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation())

            Text("Wi-Fi", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            SwitchRow("手動で接続した Wi-Fi を使う", s.manualWifi) { s = s.copy(manualWifi = it) }
            OutlinedTextField(s.ssid, { s = s.copy(ssid = it) }, Modifier.fillMaxWidth(),
                label = { Text("A01 の SSID（例 AIR-A01-xxxxxxxx）") }, singleLine = true, enabled = !s.manualWifi)
            OutlinedTextField(s.wifiPassword, { s = s.copy(wifiPassword = it) }, Modifier.fillMaxWidth(),
                label = { Text("A01 の Wi-Fi パスワード") }, singleLine = true, enabled = !s.manualWifi,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))

            Button(onClick = save, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) { Text("保存") }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange)
    }
}
