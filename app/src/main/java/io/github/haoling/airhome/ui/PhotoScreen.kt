package io.github.haoling.airhome.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.haoling.airhome.A01Controller

@Composable
fun PhotoScreen(controller: A01Controller, path: String?, onBack: () -> Unit, onDevelopRaw: (String) -> Unit = {}) {
    val state by controller.state.collectAsStateWithLifecycle()
    val media by controller.media.collectAsStateWithLifecycle()
    val file = media.firstOrNull { it.path == path }
    // RAW そのもの、または同じ名前の ORF がある JPEG なら、カメラ内 RAW 現像を出す
    val raw = file?.let { f ->
        if (f.isRaw) f else media.firstOrNull { it.isRaw && it.path.substringBeforeLast('.') == f.path.substringBeforeLast('.') }
    }
    var bmp by remember(path) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    LaunchedEffect(path) {
        if (file != null) bmp = controller.preview(file)
        loading = false
    }

    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        TopBar(file?.name ?: "", onBack = onBack, busy = state.busy) {
            if (raw != null) {
                IconButton(onClick = { onDevelopRaw(raw.path) }, enabled = state.busy == null) {
                    Icon(Icons.Default.Tune, "カメラ内 RAW 現像")
                }
            }
            if (file != null) {
                IconButton(onClick = { controller.saveToPhone(file) }, enabled = state.busy == null) {
                    Icon(Icons.Default.Download, "スマホに保存")
                }
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            when {
                bmp != null -> Image(bmp!!.asImageBitmap(), file?.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                loading -> CircularProgressIndicator()
                else -> Text("表示できません", color = Color.White)
            }
        }
        file?.let {
            Text(
                "${it.timestamp ?: "日時不明"} ・ ${"%.1f".format(it.size / 1024.0 / 1024.0)} MB",
                color = Color.White, modifier = Modifier.padding(8.dp),
            )
        }
    }
}
