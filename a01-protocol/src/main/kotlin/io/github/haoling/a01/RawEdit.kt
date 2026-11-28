package io.github.haoling.a01

/**
 * カメラ内 RAW 現像（非公開 CGI）。公式 SDK olycamerakit.jar の
 * OLYCameraPlaybackTrait.developRawImage(path, parameters, preview, callback) を逆コンパイルして得た手順:
 *
 * 1. 再生モード（play）にする
 * 2. `POST /edit_raw.cgi?DIR=<ORF のパス>&method=preview|store`、Content-Type: text/plain、本文 = 現像パラメータ
 * 3. イベント 111（進捗 `<processing>n/m</processing>`）を受けながら、イベント 121（RAW 現像完了）を待つ
 *    （SDK はイベント間 10 秒で打ち切り）
 * 4. `GET /get_state.cgi`
 * 5. preview なら `GET /get_raweditprev.cgi` → image/jpeg（現像結果のプレビュー）。store ならカードに JPEG が保存される
 *
 * 本文の書式は SDK が素通しするだけなので不明。[RawEditBodyFormat] の候補を実機で試して確かめる。
 */
object RawEdit {
    /** 現像パラメータの候補になるカメラプロパティ（A01 の desclist にあるもの） */
    val PROPERTY_CANDIDATES = listOf(
        "COLORTONE", "WB", "EXPREV", "ASPECT_RATIO", "IMAGESIZE", "COMPRESSIBILITY_RATIO",
        "TONE_CONTROL_HIGH", "TONE_CONTROL_MIDDLE", "TONE_CONTROL_LOW",
        "COLOR_CREATOR_COLOR", "COLOR_CREATOR_VIVID",
        "MONOTONEFILTER_MONOCHROME", "MONOTONECOLOR_MONOCHROME",
    )

    /** 現像パラメータの本文を組み立てる。values は「プロパティ名 → 値」（値は WB_AUTO のような素の値） */
    fun body(format: RawEditBodyFormat, values: Map<String, String>): String = when (format) {
        // set_camprop.cgi?com=setlist と同じ書式（SDK の setCameraPropertyValues が使う）
        RawEditBodyFormat.SETLIST_XML -> buildString {
            append("<?xml version=\"1.0\"?>\n<set>\n")
            values.forEach { (k, v) -> append("<prop name=\"").append(k).append("\"><value>").append(v).append("</value></prop>\n") }
            append("</set>\n")
        }
        // SDK の公開 API が使う "<NAME/VALUE>" をつなげた書式
        RawEditBodyFormat.SDK_PROPERTY_STRING -> values.entries.joinToString("") { (k, v) -> "<$k/$v>" }
        RawEditBodyFormat.EMPTY -> ""
    }

    /** 進捗イベント（111）の付帯 XML `<processing>n/m</processing>` を 0..1 に変換 */
    fun progress(xml: String): Float? {
        val p = Xml.value(xml, "processing") ?: return null
        val parts = p.split('/')
        if (parts.size != 2) return null
        val n = parts[0].trim().toFloatOrNull() ?: return null
        val m = parts[1].trim().toFloatOrNull() ?: return null
        return if (m == 0f) null else n / m
    }

    /** "<WB/WB_AUTO>" や "WB_AUTO" から素の値を取り出す（get_camprop の value はどちらの形でも来うる） */
    fun plainValue(raw: String): String =
        raw.trim().removePrefix("<").removeSuffix(">").substringAfterLast('/')
}

enum class RawEditBodyFormat(val label: String) {
    SETLIST_XML("XML（setlist 形式）"),
    SDK_PROPERTY_STRING("<名前/値> 形式"),
    EMPTY("空（撮影時の設定で現像）"),
}
