package io.github.haoling.airhome.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import io.github.haoling.a01.OpcFile
import io.github.haoling.airhome.A01Controller

@Composable
fun AlbumScreen(controller: A01Controller, onBack: () -> Unit, onOpen: (OpcFile) -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val media by controller.media.collectAsStateWithLifecycle()
    // JPEG+RAW は JPEG だけ並べる
    val shown = remember(media) {
        val jpegBases = media.filter { it.isJpeg }.map { it.path.substringBeforeLast('.') }.toSet()
        media.filter { !(it.isRaw && it.path.substringBeforeLast('.') in jpegBases) }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        TopBar("アルバム（${shown.size}）", onBack = onBack, busy = state.busy) {
            IconButton(onClick = { controller.loadAlbum() }) { Icon(Icons.Default.Refresh, "再読み込み") }
        }
        LazyVerticalGrid(columns = GridCells.Adaptive(110.dp), modifier = Modifier.fillMaxSize().padding(2.dp)) {
            items(shown, key = { it.path }) { f -> Thumb(controller, f) { onOpen(f) } }
        }
    }
}

@Composable
private fun Thumb(controller: A01Controller, file: OpcFile, onClick: () -> Unit) {
    var bmp by remember(file.path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file.path) { bmp = controller.thumbnail(file) }
    Box(
        Modifier.padding(2.dp).aspectRatio(4f / 3f).background(Color.DarkGray).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let { Image(it.asImageBitmap(), file.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            ?: Text(file.name, color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
        if (!file.isJpeg) {
            Text(file.extension, color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomEnd).background(Color(0x88000000)).padding(2.dp))
        }
    }
}
