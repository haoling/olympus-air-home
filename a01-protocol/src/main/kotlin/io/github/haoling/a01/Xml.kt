package io.github.haoling.a01

/** カメラの返す小さな XML から値を拾うだけの簡易パーサ（入れ子の深い構造は扱わない） */
object Xml {
    fun value(xml: String, element: String): String? =
        Regex("<$element(?:\\s[^>]*)?>([^<]*)</$element>").find(xml)?.groupValues?.get(1)?.trim()

    /** 葉の要素（テキストだけを持つ要素）を名前→値で返す。同名は最初のもの */
    fun allValues(xml: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        Regex("<([A-Za-z_][\\w-]*)(?:\\s[^>]*)?>([^<]*)</\\1>").findAll(xml).forEach {
            map.putIfAbsent(it.groupValues[1], it.groupValues[2].trim())
        }
        return map
    }
}
