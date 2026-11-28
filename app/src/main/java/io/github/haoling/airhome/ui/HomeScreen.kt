package io.github.haoling.airhome.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.haoling.airhome.A01Controller
import io.github.haoling.airhome.ConnState
import io.github.haoling.airhome.Screen

@Composable
fun HomeScreen(controller: A01Controller, onNavigate: (Screen) -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val log by controller.log.collectAsStateWithLifecycle()
    val connected = state.conn == ConnState.CONNECTED
    val idle = state.busy == null

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        TopBar("OLYMPUS AIR", onBack = null, busy = state.busy) {
            IconButton(onClick = { onNavigate(Screen.SETTINGS) }) { Icon(Icons.Default.Settings, "設定") }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                when (state.conn) {
                    ConnState.DISCONNECTED -> "未接続"
                    ConnState.CONNECTING -> "接続中…"
                    ConnState.CONNECTED -> "接続中" + (state.battery?.let { " ・ バッテリー $it" } ?: "")
                } + (state.busy?.let { "（$it）" } ?: ""),
                style = MaterialTheme.typography.titleMedium,
            )
            state.cameraState["cardremainnum"]?.let {
                Text("残り ${it} 枚 ・ カード ${state.cameraState["cardstatus"] ?: "?"} ・ レンズ ${state.cameraState["lensmountstatus"] ?: "?"}")
            }
            if (!connected) {
                BigButton("電源オン＆接続", Icons.Default.Wifi, enabled = idle) { controller.powerOnAndConnect() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigButton("ライブビュー", Icons.Default.CameraAlt, enabled = connected && idle, modifier = Modifier.weight(1f)) {
                    onNavigate(Screen.LIVEVIEW)
                }
                BigButton("アルバム", Icons.Default.PhotoLibrary, enabled = connected && idle, modifier = Modifier.weight(1f)) {
                    controller.loadAlbum(); onNavigate(Screen.ALBUM)
                }
            }
            if (connected) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(onClick = { controller.powerOff() }, enabled = idle, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PowerSettingsNew, null); Spacer(Modifier.padding(4.dp)); Text("電源オフ")
                    }
                    FilledTonalButton(onClick = { controller.disconnect() }, enabled = idle, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.WifiOff, null); Spacer(Modifier.padding(4.dp)); Text("切断のみ")
                    }
                }
            }
        }
        Text("ログ", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelLarge)
        val listState = rememberLazyListState()
        LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.scrollToItem(log.size - 1) }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f).padding(8.dp).background(Color(0xFF111111)).padding(8.dp),
        ) {
            items(log) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFB0FFB0)) }
        }
    }
}

@Composable
private fun BigButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onClick: () -> Unit,
) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.height(96.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}
