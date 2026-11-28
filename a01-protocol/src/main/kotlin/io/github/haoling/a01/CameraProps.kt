package io.github.haoling.a01

/**
 * カメラプロパティ 1 つ分のディスクリプタ（get_camprop.cgi?com=desc の <desc>）。
 * [choices] はカメラが返した設定可能な値（enum）。無いプロパティは空。
 */
data class PropDesc(
    val name: String,
    val settable: Boolean,
    val value: String,
    val choices: List<String>,
)

/**
 * 複数プロパティの読み書きに使う XML の組み立てと解析。
 * - 全ディスクリプタ: `GET /get_camprop.cgi?com=desc&propname=desclist` → `<desclist><desc>…</desc>…</desclist>`
 *   （公式 SDK が接続時に使う要求。撮影モードによって含まれるプロパティが変わる）
 * - 一括設定: `POST /set_camprop.cgi?com=setlist`（text/xml）→ 設定できなかったものが `<notset><prop name=…/>` で返る
 * - 一括取得: `POST /get_camprop.cgi?com=getlist`
 */
object CameraProps {
    /** setlist で先に書かないといけないプロパティ（OPC 通信仕様書「複数カメラプロパティ値設定」の注意） */
    val SET_PRIORITY = listOf("RECENTLY_ART_FILTER", "EXPOSE_MOVIE_SELECT", "COLORTONE", "TAKEMODE", "RAW", "DESTINATION_FILE")

    /** <desclist> または単独の <desc> を解析する（順序は保つ） */
    fun parseDescList(xml: String): LinkedHashMap<String, PropDesc> {
        val map = LinkedHashMap<String, PropDesc>()
        Regex("<desc>(.*?)</desc>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val body = m.groupValues[1]
            val name = Xml.value(body, "propname") ?: return@forEach
            map[name] = PropDesc(
                name = name,
                settable = Xml.value(body, "attribute")?.contains("set") == true,
                value = plainValue(unescape(Xml.value(body, "value") ?: "")),
                choices = Xml.value(body, "enum")?.let(::unescape)?.split(Regex("\\s+"))?.filter { it.isNotEmpty() } ?: emptyList(),
            )
        }
        return map
    }

    /** setlist に送る順に並べる（優先プロパティ → その他は渡された順） */
    fun orderForSet(values: Map<String, String>): List<Pair<String, String>> {
        val first = SET_PRIORITY.mapNotNull { k -> values[k]?.let { k to it } }
        val rest = values.filterKeys { it !in SET_PRIORITY }.map { it.key to it.value }
        return first + rest
    }

    /** set_camprop.cgi?com=setlist の本文（公式 SDK と同じ書式） */
    fun setListXml(values: Map<String, String>): String = buildString {
        append("<?xml version=\"1.0\"?>\n<set>\n")
        orderForSet(values).forEach { (k, v) ->
            append("<prop name=\"").append(k).append("\"><value>").append(escape(v)).append("</value></prop>\n")
        }
        append("</set>\n")
    }

    /** setlist の応答から、設定できなかったプロパティ名を取り出す */
    fun parseNotSet(xml: String): List<String> =
        Regex("<prop\\s+name=\"([^\"]+)\"").findAll(xml.substringAfter("<notset", "")).map { it.groupValues[1] }.toList()

    fun getListXml(names: Collection<String>): String = buildString {
        append("<?xml version=\"1.0\"?>\n<get>\n")
        names.forEach { append("<prop name=\"").append(it).append("\"/>\n") }
        append("</get>\n")
    }

    /** getlist の応答 `<get><prop name="x"><value>v</value></prop>…</get>` */
    fun parseGetList(xml: String): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        Regex("<prop\\s+name=\"([^\"]+)\"\\s*>\\s*<value>([^<]*)</value>").findAll(xml).forEach {
            map[it.groupValues[1]] = plainValue(unescape(it.groupValues[2]))
        }
        return map
    }

    /** "<WB/WB_AUTO>" と "WB_AUTO" のどちらで来ても素の値にする */
    fun plainValue(raw: String): String {
        val t = raw.trim()
        return if (t.startsWith("<") && t.endsWith(">") && '/' in t) t.removePrefix("<").removeSuffix(">").substringAfterLast('/') else t
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun unescape(s: String) =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
