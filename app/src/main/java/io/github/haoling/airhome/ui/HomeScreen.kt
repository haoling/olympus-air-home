package io.github.haoling.airhome.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.remember
import androidx.compose.ui.text.style.TextOverflow
import io.github.haoling.a01.MySet
import io.github.haoling.a01.Shooting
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
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.haoling.airhome.AirHomeApp
import io.github.haoling.airhome.ConnState
import io.github.haoling.airhome.OtherLauncher
import io.github.haoling.airhome.Screen
import io.github.haoling.airhome.upload.UploadPhase
import io.github.haoling.airhome.upload.UploadState

private const val LIGHTROOM = "com.adobe.lrmobile"

@Composable
fun HomeScreen(app: AirHomeApp, onNavigate: (Screen) -> Unit) {
    val controller = app.controller
    val context = LocalContext.current
    val state by controller.state.collectAsStateWithLifecycle()
    val upload by app.uploader.state.collectAsStateWithLifecycle()
    val saved by controller.savedSinceUpload.collectAsStateWithLifecycle()
    val connected = state.conn == ConnState.CONNECTED
    val uploading = upload.phase != UploadPhase.IDLE
    val idle = state.busy == null && !uploading
    var showLog by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        TopBar("OLYMPUS AIR", onBack = null, busy = state.busy) {
            IconButton(onClick = { onNavigate(Screen.SETTINGS) }) { Icon(Icons.Default.Settings, "設定") }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (uploading) {
                UploadCard(upload) { app.uploader.stop() }
            } else {
                StatusCard(
                    title = when (state.conn) {
                        ConnState.DISCONNECTED -> "未接続"
                        ConnState.CONNECTING -> "接続中…"
                        ConnState.CONNECTED -> "接続中" + (state.battery?.let { " ・ バッテリー $it" } ?: "")
                    } + (state.busy?.let { "（$it）" } ?: ""),
                    detail = state.cameraState["cardremainnum"]?.let {
                        "残り $it 枚 ・ カード ${state.cameraState["cardstatus"] ?: "?"} ・ レンズ ${state.cameraState["lensmountstatus"] ?: "?"}"
                    },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigButton("ライブビュー", Icons.Default.CameraAlt, enabled = connected && idle, modifier = Modifier.weight(1f)) {
                    onNavigate(Screen.LIVEVIEW)
                }
                BigButton("アルバム", Icons.Default.PhotoLibrary, enabled = connected && idle, modifier = Modifier.weight(1f)) {
                    controller.loadAlbum(); onNavigate(Screen.ALBUM)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigButton("写真加工", Icons.Default.AutoFixHigh, enabled = !uploading, modifier = Modifier.weight(1f)) {
                    openPhotoEditor(context)
                }
                BigButton(
                    if (saved > 0) "アップロード（$saved）" else "アップロード",
                    Icons.Default.CloudUpload,
                    enabled = idle,
                    modifier = Modifier.weight(1f),
                ) { app.uploader.start() }
            }

            MySetRow(app, enabled = connected && idle, onApplied = { onNavigate(Screen.LIVEVIEW) })

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!connected) {
                    FilledTonalButton(onClick = { controller.powerOnAndConnect() }, enabled = idle, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Wifi, null); Spacer(Modifier.padding(4.dp)); Text("電源オン＆接続")
                    }
                } else {
                    FilledTonalButton(onClick = { controller.powerOff() }, enabled = idle, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PowerSettingsNew, null); Spacer(Modifier.padding(4.dp)); Text("電源オフ")
                    }
                    FilledTonalButton(onClick = { controller.disconnect() }, enabled = idle, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.WifiOff, null); Spacer(Modifier.padding(4.dp)); Text("切断のみ")
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showLog = !showLog }) { Text(if (showLog) "ログを隠す" else "ログを表示") }
                Spacer(Modifier.weight(1f))
                // 控えめな位置に、ほかのホームアプリを開くボタン（どれを開くかは設定で選ぶ）
                TextButton(onClick = { (context as? Activity)?.let { OtherLauncher.launch(it) } }) {
                    Icon(Icons.Default.Apps, null); Spacer(Modifier.padding(2.dp)); Text("ほかのホーム")
                }
            }
        }
        if (showLog) LogView(controller.log.collectAsStateWithLifecycle().value, Modifier.weight(1f))
    }
}

/** 写真加工はステップ4で作る。いまは Lightroom があれば開くだけ */
private fun openPhotoEditor(context: Context) {
    val i = context.packageManager.getLaunchIntentForPackage(LIGHTROOM)
    if (i != null) {
        context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } else {
        Toast.makeText(context, "写真加工は準備中です（Lightroom を入れるとここから開けます）", Toast.LENGTH_LONG).show()
    }
}

/**
 * マイセットをレシピカードとして横に並べる。押すと一括適用してライブビューへ。長押しで名前変更・並べ替え・削除。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MySetRow(app: AirHomeApp, enabled: Boolean, onApplied: () -> Unit) {
    val sets by app.controller.mySets.list.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<MySet?>(null) }
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("マイセット", style = MaterialTheme.typography.titleSmall)
        if (sets.isEmpty()) {
            Text(
                "ライブビューのスーパーコンパネ（下の設定バーを上にスワイプ）で「マイセットに保存」すると、ここにカードで並びます",
                style = MaterialTheme.typography.bodySmall, color = Color.Gray,
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(sets, key = { it.id }) { s ->
                    Card(
                        modifier = Modifier.width(168.dp).height(96.dp).combinedClickable(
                            enabled = true,
                            onClick = {
                                if (enabled) {
                                    app.controller.applyMySet(s); onApplied()
                                } else {
                                    Toast.makeText(context, "A01 に接続してから使えます", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onLongClick = { editing = s },
                        ),
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(s.name, style = MaterialTheme.typography.titleSmall, color = if (enabled) Accent else Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(s.summary, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    editing?.let { s -> MySetEditDialog(app, s, onDismiss = { editing = null }) }
}

@Composable
private fun MySetEditDialog(app: AirHomeApp, set: MySet, onDismiss: () -> Unit) {
    val store = app.controller.mySets
    var name by remember { mutableStateOf(set.name) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("マイセットの編集") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名前") }, singleLine = true)
                Text(set.summary, style = MaterialTheme.typography.bodySmall)
                Text("${set.values.size} 項目: " + set.values.entries.joinToString("、") { (k, v) -> Shooting.propLabel(k) + " " + Shooting.valueLabel(k, v) },
                    style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { store.move(set.id, -1) }) { Text("← 前へ") }
                    TextButton(onClick = { store.move(set.id, 1) }) { Text("後ろへ →") }
                    TextButton(onClick = { if (confirmDelete) { store.delete(set.id); onDismiss() } else confirmDelete = true }) {
                        Text(if (confirmDelete) "本当に削除" else "削除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) store.rename(set.id, name.trim()); onDismiss() }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

@Composable
private fun StatusCard(title: String, detail: String?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun UploadCard(s: UploadState, onStop: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                when (s.phase) {
                    UploadPhase.SWITCHING -> "インターネット側 Wi-Fi に切り替え中…"
                    UploadPhase.WAITING_MANUAL_WIFI -> "Wi-Fi 画面でインターネット側の Wi-Fi を選んでください"
                    UploadPhase.UPLOADING -> "アップロード中（Google フォトの同期待ち）"
                    UploadPhase.RETURNING -> "A01 の Wi-Fi に戻しています…"
                    UploadPhase.IDLE -> ""
                },
                style = MaterialTheme.typography.titleMedium,
            )
            if (s.phase == UploadPhase.UPLOADING) {
                Text("送信 ${human(s.sent)} ・ ${human(s.rate)}/秒 ・ ${s.elapsedSec / 60}分${s.elapsedSec % 60}秒")
                Text("送信が 1 分止まったら自動で A01 に戻ります", style = MaterialTheme.typography.bodySmall)
            }
            if (s.phase != UploadPhase.RETURNING) {
                Button(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text("終了して A01 に戻る") }
            }
        }
    }
}

private fun human(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

@Composable
private fun LogView(log: List<String>, modifier: Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.scrollToItem(log.size - 1) }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth().padding(8.dp).background(Color(0xFF111111)).padding(8.dp),
    ) {
        items(log) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFB0FFB0)) }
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
    Button(onClick = onClick, enabled = enabled, modifier = modifier.height(120.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}
