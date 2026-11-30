package io.github.haoling.airhome.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.haoling.a01.MySet
import io.github.haoling.a01.PropDesc
import io.github.haoling.a01.SettingItem
import io.github.haoling.a01.Shooting

/** PEN の画面に寄せた、選択中を示す色 */
val Accent = Color(0xFFFFB300)
private val Panel = Color(0xCC1A1A1A)

/**
 * ライブビュー下端の設定バー（PEN の下段表示）。値を押すと目盛りが出る。上にスワイプでスーパーコンパネ。
 */
@Composable
fun SettingsBar(
    descs: Map<String, PropDesc>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onSwipeUp: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    onReload: () -> Unit = {},
) {
    val items = Shooting.barItems(descs)
    Column(
        modifier.fillMaxWidth().background(Panel).pointerInput(Unit) {
            var dy = 0f
            detectVerticalDragGestures(
                onDragStart = { dy = 0f },
                onDragEnd = { if (dy < -60f) onSwipeUp() },
            ) { change, amount -> dy += amount; change.consume() }
        },
    ) {
        // つまみ（上にスワイプできることを示す）
        Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(36.dp).height(4.dp).background(Color(0x66FFFFFF), RoundedCornerShape(2.dp)))
        }
        if (items.isEmpty()) {
            Text(
                if (error != null) "撮影設定を読めませんでした（押すと読み直します）\n$error" else "撮影設定を読み込み中…（押すと読み直します）",
                color = if (error != null) Color(0xFFFF8A80) else Color.Gray,
                fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onReload).padding(12.dp),
            )
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(items, key = { _, it -> it.prop }) { _, item ->
                    val d = descs[item.prop] ?: return@itemsIndexed
                    SettingCell(item, d, item.prop == selected, compact = true) {
                        onSelect(if (selected == item.prop) null else item.prop)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingCell(item: SettingItem, desc: PropDesc, selected: Boolean, compact: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .border(1.dp, if (selected) Accent else Color(0x33FFFFFF), RoundedCornerShape(6.dp))
            .background(if (selected) Color(0x33FFB300) else Color.Transparent, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = if (compact) 4.dp else 8.dp),
        horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Text(item.label, fontSize = 10.sp, color = Color(0xFFBBBBBB), maxLines = 1)
        Text(
            Shooting.valueLabel(item.prop, desc.value),
            fontSize = if (compact) 15.sp else 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Accent else Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 横スクロールの目盛り。押した値をすぐカメラに設定する（ダイヤルの代わり）。
 */
@Composable
fun ValueScale(desc: PropDesc, enabled: Boolean, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val choices = Shooting.choices(desc)
    val current = choices.indexOf(desc.value)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    val haptic = LocalHapticFeedback.current
    // 値が変わったら（スワイプや他の操作でも）選択中の値が見えるように寄せる
    LaunchedEffect(desc.name, current) {
        if (current >= 0) state.animateScrollToItem((current - 2).coerceAtLeast(0))
    }
    Column(modifier.fillMaxWidth().background(Panel).padding(vertical = 6.dp)) {
        Text(
            Shooting.propLabel(desc.name),
            color = Accent, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp),
        )
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = 12.dp)) {
            itemsIndexed(choices) { i, v ->
                val sel = i == current
                Column(
                    Modifier
                        .clickable(enabled = enabled && !sel) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPick(v)
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        Shooting.valueLabel(desc.name, v),
                        color = if (sel) Accent else Color.White,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        fontSize = if (sel) 18.sp else 15.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    // 目盛り
                    Box(Modifier.width(2.dp).height(if (sel) 14.dp else 8.dp).background(if (sel) Accent else Color(0x99FFFFFF)))
                }
            }
        }
    }
}

/**
 * スーパーコンパネ（PEN の OK ボタンで出る一覧）。下から出すシートにして、項目を押すと上に目盛りが出る。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuperControlPanel(
    descs: Map<String, PropDesc>,
    enabled: Boolean,
    onPick: (String, String) -> Unit,
    onSaveMySet: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selected by remember { mutableStateOf<String?>(null) }
    val items = Shooting.panelItems(descs)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Color(0xFF151515)) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("スーパーコンパネ", style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.weight(1f))
                Button(onClick = onSaveMySet, enabled = items.isNotEmpty()) { Text("マイセットに保存") }
            }
            val sel = selected?.let { descs[it] }
            if (sel != null) {
                ValueScale(sel, enabled, onPick = { v -> onPick(sel.name, v) }, modifier = Modifier.padding(top = 8.dp))
            } else {
                Text(
                    "項目を押すと値を選べます",
                    color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.heightIn(max = 460.dp).padding(horizontal = 8.dp),
                contentPadding = PaddingValues(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(items, key = { it.prop }) { item ->
                    val d = descs[item.prop] ?: return@items
                    SettingCell(item, d, item.prop == selected, compact = false) {
                        selected = if (selected == item.prop) null else item.prop
                    }
                }
            }
        }
    }
}

/** マイセットの保存ダイアログ。新しい名前で保存するか、既存のものを上書きする */
@Composable
fun SaveMySetDialog(existing: List<MySet>, summary: String, onSave: (String, MySet?) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("マイセット ${existing.size + 1}") }
    var overwrite by remember { mutableStateOf<MySet?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("マイセットに保存") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(summary, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名前") }, singleLine = true)
                if (existing.isNotEmpty()) {
                    Text("上書きするなら選ぶ", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(existing, key = { _, it -> it.id }) { _, s ->
                            FilterChip(
                                selected = overwrite?.id == s.id,
                                onClick = {
                                    if (overwrite?.id == s.id) { overwrite = null } else { overwrite = s; name = s.name }
                                },
                                label = { Text(s.name) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim().ifEmpty { "マイセット" }, overwrite) }) {
                Text(if (overwrite != null) "上書き保存" else "保存")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
    )
}

/** スワイプで切り替えたときに画面中央へ一瞬出す表示 */
@Composable
fun SwipeToast(text: String?, modifier: Modifier = Modifier) {
    if (text == null) return
    Box(modifier.background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text(text, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}
