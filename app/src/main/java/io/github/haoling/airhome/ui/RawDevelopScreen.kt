package io.github.haoling.airhome.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.haoling.a01.CameraMode
import io.github.haoling.a01.RawEdit
import io.github.haoling.a01.RawEditBodyFormat
import io.github.haoling.airhome.A01Controller
import kotlinx.coroutines.launch

/** 画面に出すプロパティの日本語名 */
private val PARAM_LABELS = mapOf(
    "COLORTONE" to "仕上がり（ピクチャーモード）",
    "WB" to "ホワイトバランス",
    "EXPREV" to "露出補正",
    "ASPECT_RATIO" to "アスペクト比",
    "IMAGESIZE" to "画像サイズ",
    "COMPRESSIBILITY_RATIO" to "圧縮率",
    "TONE_CONTROL_HIGH" to "ハイライト",
    "TONE_CONTROL_MIDDLE" to "中間",
    "TONE_CONTROL_LOW" to "シャドウ",
    "COLOR_CREATOR_COLOR" to "カラークリエーター 色相",
    "COLOR_CREATOR_VIVID" to "カラークリエーター 彩度",
    "MONOTONEFILTER_MONOCHROME" to "モノトーン フィルター",
    "MONOTONECOLOR_MONOCHROME" to "モノトーン 調色",
)

/**
 * カメラ内 RAW 現像（試験版）。edit_raw.cgi の本文の書式がまだ分からないので、
 * 書式を切り替えたり本文を直接書き換えたりして試せるようにしている。
 */
@Composable
fun RawDevelopScreen(controller: A01Controller, path: String?, onBack: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val media by controller.media.collectAsStateWithLifecycle()
    val log by controller.log.collectAsStateWithLifecycle()
    val file = media.firstOrNull { it.path == path }
    val scope = rememberCoroutineScope()

    val params = remember { mutableStateListOf<A01Controller.RawParam>() }
    val values = remember { mutableStateMapOf<String, String>() }
    val enabled = remember { mutableStateMapOf<String, Boolean>() }
    var loading by remember { mutableStateOf(true) }
    var format by remember { mutableStateOf(RawEditBodyFormat.SETLIST_XML) }
    var customBody by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Bitmap?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val list = controller.rawEditParams()
        params.clear(); params.addAll(list)
        list.forEach { p ->
            values[p.name] = p.current
            // 最初は主な 3 つだけ送る
            enabled[p.name] = p.name in setOf("COLORTONE", "WB", "EXPREV")
        }
        loading = false
    }

    val generated = RawEdit.body(format, params.filter { enabled[it.name] == true }.associate { it.name to (values[it.name] ?: it.current) })
    val body = customBody ?: generated

    val run = { preview: Boolean ->
        val f = file
        if (f != null) scope.launch {
            message = null
            progress = 0f
            runCatching { controller.developRaw(f, body, preview, onProgress = { progress = it }) }
                .onSuccess { bmp ->
                    if (preview) {
                        result = bmp
                        message = if (bmp != null) "プレビューを受け取りました" else "プレビューを表示できません"
                    } else {
                        message = "カードに JPEG を保存しました。アルバムに出ます"
                    }
                }
                .onFailure {
                    controller.log("RAW 現像失敗: ${it.javaClass.simpleName}: ${it.message}")
                    message = "失敗: ${it.message}"
                }
            progress = null
        }
    }

    // 書式の候補を順にプレビューで試し、結果を並べる（実機での書式探し用）
    val tryAll = {
        val f = file
        if (f != null) scope.launch {
            val values0 = params.filter { enabled[it.name] == true }.associate { it.name to (values[it.name] ?: it.current) }
            val results = mutableListOf<String>()
            for (fmt in RawEditBodyFormat.entries) {
                message = "試験中: ${fmt.label}"
                progress = 0f
                val r = runCatching { controller.developRaw(f, RawEdit.body(fmt, values0), true, onProgress = { progress = it }) }
                r.getOrNull()?.let { result = it }
                val line = "${fmt.label}: " + r.fold({ if (it != null) "成功" else "完了したが画像なし" }, { "失敗 ${it.message?.take(80)}" })
                controller.log("書式試験 $line")
                results += line
            }
            progress = null
            message = results.joinToString("\n")
        }
    }

    // 本文以外の原因（モード・本文の中身の有無）を切り分けるための試験
    val probe = {
        val f = file
        if (f != null) scope.launch {
            val wb = values["WB"] ?: "WB_AUTO"
            val cases = listOf(
                Triple("play / 意味のない本文 x", CameraMode.PLAY, "x"),
                Triple("play / setlist 項目なし", CameraMode.PLAY, RawEdit.body(RawEditBodyFormat.SETLIST_XML, emptyMap())),
                Triple("play / setlist WB だけ", CameraMode.PLAY, RawEdit.body(RawEditBodyFormat.SETLIST_XML, mapOf("WB" to wb))),
                Triple("play / set+value 形式", CameraMode.PLAY, "<?xml version=\"1.0\"?>\r\n<set><value>$wb</value></set>"),
                Triple("playmaintenance / setlist", CameraMode.PLAY_MAINTENANCE, RawEdit.body(RawEditBodyFormat.SETLIST_XML, mapOf("WB" to wb))),
                Triple("playmaintenance / <名前/値>", CameraMode.PLAY_MAINTENANCE, "<WB/$wb>"),
            )
            val results = mutableListOf<String>()
            for ((label, mode, b) in cases) {
                message = "試験中: $label"
                progress = 0f
                val r = runCatching { controller.developRaw(f, b, true, mode, onProgress = { progress = it }) }
                r.getOrNull()?.let { result = it }
                val err = r.exceptionOrNull()?.message
                val short = err?.let { e ->
                    val code = Regex("HTTP (\\d+)").find(e)?.groupValues?.get(1) ?: "?"
                    val ec = Regex("<errorcode>([^<]*)</errorcode>", RegexOption.IGNORE_CASE).find(e)?.groupValues?.get(1)
                    "失敗 HTTP $code${ec?.let { " $it" } ?: ""}" + if (code == "?") " ${e.take(60)}" else ""
                } ?: if (r.getOrNull() != null) "成功" else "完了したが画像なし"
                controller.log("切り分け $label: $short")
                results += "$label: $short"
            }
            progress = null
            message = results.joinToString("\n")
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        TopBar("RAW 現像（試験）", onBack = onBack, busy = state.busy)
        Column(
            Modifier.padding(12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(file?.name ?: "ファイルが見つかりません", style = MaterialTheme.typography.titleMedium)

            Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(Color.Black), contentAlignment = Alignment.Center) {
                result?.let { Image(it.asImageBitmap(), "現像結果", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                    ?: Text("「プレビュー」で現像結果をここに表示", color = Color.LightGray)
            }
            progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            message?.let { Text(it) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { run(true) }, enabled = file != null && state.busy == null, modifier = Modifier.weight(1f)) { Text("プレビュー") }
                OutlinedButton(onClick = { run(false) }, enabled = file != null && state.busy == null, modifier = Modifier.weight(1f)) { Text("カードに保存") }
            }

            OutlinedButton(onClick = { tryAll() }, enabled = file != null && state.busy == null, modifier = Modifier.fillMaxWidth()) {
                Text("書式を全部試す（プレビュー）")
            }
            OutlinedButton(onClick = { probe() }, enabled = file != null && state.busy == null, modifier = Modifier.fillMaxWidth()) {
                Text("原因の切り分け（6 通り）")
            }

            Text("現像の設定（チェックしたものだけ送ります。初期値はカメラの今の設定）", style = MaterialTheme.typography.titleSmall)
            if (loading) Text("カメラから設定を読み込み中…")
            if (!loading && params.isEmpty()) Text("カメラの設定を読めませんでした。下の本文を直接書いて試せます")
            params.forEach { p ->
                ParamRow(
                    label = PARAM_LABELS[p.name] ?: p.name,
                    checked = enabled[p.name] == true,
                    onChecked = { enabled[p.name] = it; customBody = null },
                    value = values[p.name] ?: p.current,
                    choices = p.choices,
                    onValue = { values[p.name] = it; customBody = null },
                )
            }

            Text("本文の書式（どれが通るか試験中）", style = MaterialTheme.typography.titleSmall)
            RawEditBodyFormat.entries.forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = format == f, onClick = { format = f; customBody = null })
                    Text(f.label)
                }
            }
            OutlinedTextField(
                value = body,
                onValueChange = { customBody = it },
                label = { Text("送る本文（直接書き換えられます）") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
            )
            if (customBody != null) TextButton(onClick = { customBody = null }) { Text("設定から作り直す") }

            Text("ログ（直近）", style = MaterialTheme.typography.titleSmall)
            Text(
                log.takeLast(15).joinToString("\n"),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
}

@Composable
private fun ParamRow(
    label: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    value: String,
    choices: List<String>,
    onValue: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChecked)
        Text(label, Modifier.weight(1f))
        Box {
            TextButton(onClick = { open = true }, enabled = choices.isNotEmpty()) { Text(value) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                choices.forEach { c ->
                    DropdownMenuItem(text = { Text(c) }, onClick = { onValue(c); open = false })
                }
            }
        }
    }
}
