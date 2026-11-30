package io.github.haoling.a01

/**
 * マイセット（撮影設定一式）。スマホ側に保存し、set_camprop.cgi?com=setlist で一括適用する。
 * [values] はプロパティ名 → 値（[Shooting.mySetValues] で取った順）。
 */
data class MySet(val id: String, val name: String, val values: LinkedHashMap<String, String>) {
    val summary: String get() = Shooting.summary(values)

    companion object {
        /**
         * 1 件 1 行の文字列にする: `id<TAB>name<TAB>KEY=VALUE<TAB>…`。
         * タブ・改行・"="・"\" は "\" でエスケープする（SHUTTER の 4" などの値をそのまま持てるように）。
         */
        fun encodeAll(sets: List<MySet>): String = sets.joinToString("\n") { s ->
            (listOf(esc(s.id), esc(s.name)) + s.values.map { (k, v) -> esc(k) + "=" + esc(v) }).joinToString("\t")
        }

        fun decodeAll(text: String): List<MySet> = text.split('\n').filter { it.isNotBlank() }.mapNotNull { line ->
            val f = splitUnescaped(line, '\t')
            if (f.size < 2) return@mapNotNull null
            val values = LinkedHashMap<String, String>()
            f.drop(2).forEach { kv ->
                val p = splitUnescaped(kv, '=', limit = 2)
                if (p.size == 2) values[unesc(p[0])] = unesc(p[1])
            }
            MySet(unesc(f[0]), unesc(f[1]), values)
        }

        private fun esc(s: String) = buildString {
            s.forEach { c ->
                when (c) {
                    '\\' -> append("\\\\"); '\t' -> append("\\t"); '\n' -> append("\\n"); '\r' -> append("\\r"); '=' -> append("\\=")
                    else -> append(c)
                }
            }
        }

        private fun unesc(s: String) = buildString {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (val n = s[i + 1]) { 't' -> append('\t'); 'n' -> append('\n'); 'r' -> append('\r'); else -> append(n) }
                    i += 2
                } else {
                    append(c); i++
                }
            }
        }

        /** エスケープされていない sep で分ける（各片はまだエスケープされたまま） */
        private fun splitUnescaped(s: String, sep: Char, limit: Int = Int.MAX_VALUE): List<String> {
            val out = ArrayList<String>()
            val cur = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    cur.append(c).append(s[i + 1]); i += 2; continue
                }
                if (c == sep && out.size < limit - 1) {
                    out += cur.toString(); cur.setLength(0)
                } else {
                    cur.append(c)
                }
                i++
            }
            out += cur.toString()
            return out
        }
    }
}
