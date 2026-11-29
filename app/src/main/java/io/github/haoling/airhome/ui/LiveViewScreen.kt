package io.github.haoling.airhome.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.haoling.a01.Shooting
import io.github.haoling.airhome.A01Controller
import kotlinx.coroutines.delay

@Composable
fun LiveViewScreen(controller: A01Controller, onBack: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val live by controller.liveImage.collectAsStateWithLifecycle()
    val descs by controller.props.collectAsStateWithLifecycle()
    val mySets by controller.mySets.list.collectAsStateWithLifecycle()
    val propsError by controller.propsError.collectAsStateWithLifecycle()

    var selected by remember { mutableStateOf<String?>(null) }
    var showPanel by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    val canSet = state.liveViewRunning && state.busy == null
    // ジェスチャーの中から最新の値を読むため
    val currentDescs by rememberUpdatedState(descs)

    // 画面に戻るたびにライブビューを開始（バックグラウンドに行くと自動で止まる）
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.startLiveView() }

    LaunchedEffect(toast) { if (toast != null) { delay(1_200); toast = null } }

    /** 左右スワイプ: ART ならアートフィルター、それ以外はピクチャーモードを 1 つ送る */
    fun swipe(dir: Int) {
        val values = currentDescs.mapValues { it.value.value }
        val prop = Shooting.swipeProp(values)
        val d = currentDescs[prop]?.takeIf { it.settable } ?: return
        val next = Shooting.step(d, dir) ?: return
        controller.setProp(prop, next)
        toast = Shooting.valueLabel(prop, next)
    }

    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        TopBar("ライブビュー", onBack = onBack, busy = state.busy) {
            IconButton(onClick = { showPanel = true }, enabled = descs.isNotEmpty()) {
                Icon(Icons.Default.Tune, contentDescription = "スーパーコンパネ")
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val img = live
            if (img == null) {
                Text(if (state.liveViewRunning) "受信待ち…" else "停止中", color = Color.White)
            } else {
                val bmp = img.bitmap
                val deg = when (img.info.orientation) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "ライブビュー",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().rotate(deg)
                        .pointerInput(bmp.width, bmp.height) {
                            // タップした位置で AF して撮影（回転なしのときだけ座標を渡す）
                            detectTapGestures { p ->
                                if (selected != null) { selected = null; return@detectTapGestures }
                                if (deg != 0f) { controller.takePicture(); return@detectTapGestures }
                                val scale = minOf(size.width.toFloat() / bmp.width, size.height.toFloat() / bmp.height)
                                val ox = (size.width - bmp.width * scale) / 2
                                val oy = (size.height - bmp.height * scale) / 2
                                val x = ((p.x - ox) / scale).toInt()
                                val y = ((p.y - oy) / scale).toInt()
                                if (x in 0 until bmp.width && y in 0 until bmp.height) controller.takePicture(x, y)
                            }
                        }
                        .pointerInput(Unit) {
                            var dx = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dx = 0f },
                                onDragEnd = { if (dx > 120f) swipe(-1) else if (dx < -120f) swipe(1) },
                            ) { change, amount -> dx += amount; change.consume() }
                        },
                )
            }
            SwipeToast(toast)
        }
        live?.info?.let { info ->
            val ss = info.shutter?.let { (n, d) -> if (d <= 1) "${n}\"" else if (n == 1) "1/$d" else "$n/$d" } ?: "-"
            val f = info.aperture10?.let { "F%.1f".format(it / 10f) } ?: "-"
            val ev = info.expComp10?.let { "%+.1f".format(it / 10f) } ?: "-"
            val iso = info.iso?.let { "ISO $it" + if (info.isoAuto == true) " (A)" else "" } ?: "-"
            Text("$ss   $f   $ev   $iso   残り ${info.remainingShots ?: "-"}", color = Color.White,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium)
        }
        selected?.let { p -> descs[p] }?.let { d ->
            ValueScale(d, enabled = canSet, onPick = { v -> controller.setProp(d.name, v) })
        }
        SettingsBar(descs, selected, onSelect = { selected = it }, onSwipeUp = { if (descs.isNotEmpty()) showPanel = true },
            error = propsError, onReload = { controller.reloadProps() })
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
            Button(
                onClick = { controller.takePicture() },
                enabled = state.liveViewRunning && state.busy == null,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                modifier = Modifier.size(88.dp),
            ) { Text("撮影") }
        }
    }

    if (showPanel) {
        SuperControlPanel(
            descs = descs,
            enabled = canSet,
            onPick = { p, v -> controller.setProp(p, v) },
            onSaveMySet = { showSave = true },
            onDismiss = { showPanel = false },
        )
    }
    if (showSave) {
        SaveMySetDialog(
            existing = mySets,
            summary = Shooting.summary(Shooting.mySetValues(descs)),
            onSave = { name, over -> controller.saveMySet(name, over); showSave = false },
            onDismiss = { showSave = false },
        )
    }
}
