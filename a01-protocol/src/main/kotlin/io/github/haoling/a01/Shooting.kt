package io.github.haoling.a01

/** 撮影設定 1 項目（スーパーコンパネのマス、下端バーの値） */
data class SettingItem(val prop: String, val label: String)

/**
 * 撮影設定の並びと表示名。どの項目を出すかは、カメラが返したディスクリプタ（[PropDesc]）といまの値で決める。
 * - 撮影モードで使えないプロパティはカメラの desclist に含まれないので、含まれるものだけ出す
 * - WB 補正・仕上がり設定・アートフィルターのタイプなどは、いま選ばれている WB／ピクチャーモード／アートに対応するものだけ出す
 * 値の一覧と意味は公式 SDK ドキュメント（PropertyList）と OA.Central の A01 用 prop-list による。
 */
object Shooting {
    val ART_FILTERS = listOf(
        "POPART", "FANTASIC_FOCUS", "DAYDREAM", "LIGHT_TONE", "ROUGH_MONOCHROME", "TOY_PHOTO", "MINIATURE",
        "CROSS_PROCESS", "GENTLE_SEPIA", "DRAMATIC_TONE", "LIGNE_CLAIR", "PASTEL", "VINTAGE", "PARTCOLOR",
    )

    /** ピクチャーモード → 仕上がり設定プロパティのサフィックス */
    private val PICTURE_SUFFIX = mapOf(
        "I_FINISH" to "I_FINISH", "VIVID" to "VIVID", "NATURAL" to "NATURAL", "FLAT" to "FLAT",
        "Portrait" to "SOFT", "Monotone" to "MONOCHROME",
    )

    /** WB → WB 補正プロパティのサフィックス */
    private val WB_REV_SUFFIX = mapOf(
        "WB_AUTO" to "AUTO", "MWB_FINE" to "5300K", "MWB_SHADE" to "7500K", "MWB_CLOUD" to "6000K",
        "MWB_LAMP" to "3000K", "MWB_FLUORESCENCE1" to "4000K", "MWB_WATER_1" to "AUTO_UNDER_WATER",
    )

    private val PICTURE_PREFIX = listOf("CONTRAST_", "SHARP_", "SATURATION_LEVEL_", "TONE_", "EFFECT_LEVEL_")

    /** 作らない機能の値（動画、ブラケット）は選択肢から外す */
    private val HIDDEN_CHOICES = mapOf(
        "TAKEMODE" to setOf("movie"),
        "RECENTLY_ART_FILTER" to setOf("ART_BKT"),
    )

    /** マイセットで保存しないもの（カメラの状態や、撮影ごとに変わるもの） */
    private val NOT_FOR_MYSET = setOf("BATTERY_LEVEL", "AE_LOCK_STATE", "AF_LOCK_STATE", "DESTINATION_FILE")

    fun takeMode(values: Map<String, String>): String? = values["TAKEMODE"]

    /** いま効いているアートフィルター（ART モードなら RECENTLY_ART_FILTER、P などでピクチャーモードにアートを選んだ場合はそれ） */
    fun currentArt(values: Map<String, String>): String? {
        if (takeMode(values) == "ART") return values["RECENTLY_ART_FILTER"]?.takeIf { it in ART_FILTERS }
        return values["COLORTONE"]?.takeIf { it in ART_FILTERS }
    }

    /** モード別に、露出のどの項目を自分で決められるか */
    fun exposureEditable(prop: String, takeMode: String?): Boolean = when (prop) {
        "SHUTTER" -> takeMode == null || takeMode == "S" || takeMode == "M"
        "APERTURE" -> takeMode == null || takeMode == "A" || takeMode == "M"
        "EXPREV" -> takeMode != "M" && takeMode != "iAuto"
        "ISO", "WB", "AE" -> takeMode != "iAuto"
        else -> true
    }

    /**
     * スーパーコンパネに並べる項目（上から順）。descs にあり、書き込めて、いまの設定で意味のあるものだけ。
     */
    fun panelItems(descs: Map<String, PropDesc>): List<SettingItem> {
        val values = descs.mapValues { it.value.value }
        val mode = takeMode(values)
        val out = ArrayList<SettingItem>()
        fun add(prop: String?) {
            if (prop == null) return
            val d = descs[prop] ?: return
            if (!d.settable || !exposureEditable(prop, mode)) return
            if (out.any { it.prop == prop }) return
            out += SettingItem(prop, propLabel(prop))
        }
        add("TAKEMODE")
        listOf("SHUTTER", "APERTURE", "EXPREV", "ISO").forEach(::add)

        add("WB")
        val wb = values["WB"]
        if (mode != "iAuto") {
            WB_REV_SUFFIX[wb]?.let { s -> add("WB_REV_$s"); add("WB_REV_G_$s") }
            if (wb == "WB_CUSTOM1") add("CUSTOM_WB_KELVIN_1")
            add("AUTO_WB_DENKYU_COLORED_LEAVING".takeIf { wb == "WB_AUTO" })
        }
        add("AE")
        add("FOCUS_STILL"); add("FACE_SCAN")
        add("TAKE_DRIVE")
        add("CONTINUOUS_SHOOTING_VELOCITY".takeIf { values["TAKE_DRIVE"] == "DRIVE_CONTINUE" })

        // 仕上がり（ピクチャーモード／アート）
        if (mode == "ART") add("RECENTLY_ART_FILTER") else add("COLORTONE")
        val tone = values["COLORTONE"]
        if (mode != "ART") PICTURE_SUFFIX[tone]?.let { s -> PICTURE_PREFIX.forEach { add(it + s) } }
        if (mode != "ART" && tone == "COLOR_CREATOR") { add("COLOR_CREATOR_COLOR"); add("COLOR_CREATOR_VIVID") }
        val art = currentArt(values)
        if (art != null) {
            add("ART_EFFECT_TYPE_$art")
            add("ART_EFFECT_HYBRID_$art")
            add("COLOR_PHASE".takeIf { art == "PARTCOLOR" })
        }
        val mono = when {
            mode != "ART" && tone == "Monotone" -> "MONOCHROME"
            art == "ROUGH_MONOCHROME" || art == "DRAMATIC_TONE" -> art
            else -> null
        }
        if (mono != null) { add("MONOTONEFILTER_$mono"); add("MONOTONECOLOR_$mono") }
        listOf("TONE_CONTROL_HIGH", "TONE_CONTROL_MIDDLE", "TONE_CONTROL_LOW").forEach(::add)

        listOf("ASPECT_RATIO", "IMAGESIZE", "COMPRESSIBILITY_RATIO", "RAW").forEach(::add)
        return out
    }

    /**
     * desclist が使えないとき 1 つずつ読むプロパティ名。いまの値（分かっている分）に応じて、
     * WB 補正・仕上がり設定・アートのタイプなど依存するものも足す。値が増えるたびに呼び直すと全部そろう。
     */
    fun candidateProps(values: Map<String, String>): List<String> {
        val out = linkedSetOf(
            "TAKEMODE", "SHUTTER", "APERTURE", "EXPREV", "ISO", "WB", "AE", "FOCUS_STILL", "FACE_SCAN",
            "TAKE_DRIVE", "COLORTONE", "RECENTLY_ART_FILTER",
            "TONE_CONTROL_HIGH", "TONE_CONTROL_MIDDLE", "TONE_CONTROL_LOW",
            "ASPECT_RATIO", "IMAGESIZE", "COMPRESSIBILITY_RATIO", "RAW",
        )
        val wb = values["WB"]
        WB_REV_SUFFIX[wb]?.let { s -> out += "WB_REV_$s"; out += "WB_REV_G_$s" }
        if (wb == "WB_CUSTOM1") out += "CUSTOM_WB_KELVIN_1"
        if (wb == "WB_AUTO") out += "AUTO_WB_DENKYU_COLORED_LEAVING"
        if (values["TAKE_DRIVE"] == "DRIVE_CONTINUE") out += "CONTINUOUS_SHOOTING_VELOCITY"
        val tone = values["COLORTONE"]
        PICTURE_SUFFIX[tone]?.let { s -> PICTURE_PREFIX.forEach { out += it + s } }
        if (tone == "COLOR_CREATOR") { out += "COLOR_CREATOR_COLOR"; out += "COLOR_CREATOR_VIVID" }
        if (tone == "Monotone") { out += "MONOTONEFILTER_MONOCHROME"; out += "MONOTONECOLOR_MONOCHROME" }
        currentArt(values)?.let { art ->
            out += "ART_EFFECT_TYPE_$art"; out += "ART_EFFECT_HYBRID_$art"
            if (art == "PARTCOLOR") out += "COLOR_PHASE"
            if (art == "ROUGH_MONOCHROME" || art == "DRAMATIC_TONE") { out += "MONOTONEFILTER_$art"; out += "MONOTONECOLOR_$art" }
        }
        return out.toList()
    }

    /** 下端バーに並べる項目（PEN のライブビュー下段に近い並び）。押すと目盛りで選べる */
    fun barItems(descs: Map<String, PropDesc>): List<SettingItem> {
        val panel = panelItems(descs).map { it.prop }.toSet()
        val values = descs.mapValues { it.value.value }
        val color = if (takeMode(values) == "ART") "RECENTLY_ART_FILTER" else "COLORTONE"
        return listOf("TAKEMODE", "SHUTTER", "APERTURE", "EXPREV", "ISO", "WB", color, "TAKE_DRIVE", "ASPECT_RATIO", "RAW")
            .filter { it in panel }.map { SettingItem(it, propLabel(it)) }
    }

    /** 左右スワイプで切り替える項目（ART ならアートフィルター、それ以外はピクチャーモード） */
    fun swipeProp(values: Map<String, String>): String =
        if (takeMode(values) == "ART") "RECENTLY_ART_FILTER" else "COLORTONE"

    /** 画面に出す選択肢（作らない機能の値は外す） */
    fun choices(desc: PropDesc): List<String> {
        val hidden = HIDDEN_CHOICES[desc.name] ?: emptySet()
        return desc.choices.filter { it !in hidden }
    }

    /** 選択肢を step だけ進めた値（端で止まる）。値が選択肢に無ければ null */
    fun step(desc: PropDesc, step: Int): String? {
        val c = choices(desc)
        val i = c.indexOf(desc.value)
        if (i < 0) return null
        return c.getOrNull((i + step).coerceIn(0, c.size - 1))?.takeIf { it != desc.value }
    }

    /** マイセットに保存する値（スーパーコンパネに出ているもの＝いまの設定で意味のあるもの） */
    fun mySetValues(descs: Map<String, PropDesc>): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        panelItems(descs).forEach { item ->
            if (item.prop !in NOT_FOR_MYSET) descs[item.prop]?.let { out[item.prop] = it.value }
        }
        return out
    }

    /** マイセットの中身を 1 行で（カードに表示） */
    fun summary(values: Map<String, String>): String {
        val mode = takeMode(values)
        val parts = ArrayList<String>()
        mode?.let { parts += valueLabel("TAKEMODE", it) }
        values["SHUTTER"]?.takeIf { exposureEditable("SHUTTER", mode) }?.let { parts += valueLabel("SHUTTER", it) }
        values["APERTURE"]?.takeIf { exposureEditable("APERTURE", mode) }?.let { parts += valueLabel("APERTURE", it) }
        values["EXPREV"]?.takeIf { exposureEditable("EXPREV", mode) && it != "0.0" }?.let { parts += valueLabel("EXPREV", it) }
        values["ISO"]?.let { parts += "ISO " + valueLabel("ISO", it) }
        values["WB"]?.let { parts += "WB " + valueLabel("WB", it) }
        val art = currentArt(values)
        if (art != null) parts += valueLabel("COLORTONE", art)
        else values["COLORTONE"]?.let { parts += valueLabel("COLORTONE", it) }
        values["ASPECT_RATIO"]?.takeIf { it != "04_03" }?.let { parts += valueLabel("ASPECT_RATIO", it) }
        if (values["RAW"] == "ON") parts += "RAW"
        return parts.joinToString(" ・ ")
    }

    // ---- 表示名 ----

    fun propLabel(prop: String): String = when {
        prop == "TAKEMODE" -> "撮影モード"
        prop == "SHUTTER" -> "シャッター速度"
        prop == "APERTURE" -> "絞り"
        prop == "EXPREV" -> "露出補正"
        prop == "ISO" -> "ISO 感度"
        prop == "WB" -> "WB"
        prop.startsWith("WB_REV_G_") -> "WB 補正 G-M"
        prop.startsWith("WB_REV_") -> "WB 補正 A-B"
        prop == "CUSTOM_WB_KELVIN_1" -> "色温度"
        prop == "AUTO_WB_DENKYU_COLORED_LEAVING" -> "電球色残し"
        prop == "AE" -> "測光"
        prop == "FOCUS_STILL" -> "AF 方式"
        prop == "FACE_SCAN" -> "顔優先"
        prop == "TAKE_DRIVE" -> "ドライブ"
        prop == "CONTINUOUS_SHOOTING_VELOCITY" -> "連写速度"
        prop == "ASPECT_RATIO" -> "アスペクト"
        prop == "IMAGESIZE" -> "画像サイズ"
        prop == "COMPRESSIBILITY_RATIO" -> "圧縮率"
        prop == "RAW" -> "記録形式"
        prop == "COLORTONE" -> "ピクチャーモード"
        prop == "RECENTLY_ART_FILTER" -> "アートフィルター"
        prop.startsWith("ART_EFFECT_TYPE_") -> "タイプ"
        prop.startsWith("ART_EFFECT_HYBRID_") -> "アートエフェクト"
        prop == "COLOR_PHASE" -> "残す色"
        prop == "COLOR_CREATOR_COLOR" -> "色相"
        prop == "COLOR_CREATOR_VIVID" -> "彩度"
        prop.startsWith("MONOTONEFILTER_") -> "フィルター効果"
        prop.startsWith("MONOTONECOLOR_") -> "調色"
        prop == "TONE_CONTROL_HIGH" -> "ハイライト"
        prop == "TONE_CONTROL_MIDDLE" -> "中間"
        prop == "TONE_CONTROL_LOW" -> "シャドウ"
        prop.startsWith("CONTRAST_") -> "コントラスト"
        prop.startsWith("SHARP_") -> "シャープネス"
        prop.startsWith("SATURATION_LEVEL_") -> "彩度"
        prop.startsWith("EFFECT_LEVEL_") -> "効果"
        prop.startsWith("TONE_") -> "階調"
        else -> prop
    }

    private val ART_LABEL = mapOf(
        "POPART" to "ポップアート", "FANTASIC_FOCUS" to "ファンタジックフォーカス", "DAYDREAM" to "デイドリーム",
        "LIGHT_TONE" to "ライトトーン", "ROUGH_MONOCHROME" to "ラフモノクローム", "TOY_PHOTO" to "トイフォト",
        "MINIATURE" to "ジオラマ", "CROSS_PROCESS" to "クロスプロセス", "GENTLE_SEPIA" to "ジェントルセピア",
        "DRAMATIC_TONE" to "ドラマチックトーン", "LIGNE_CLAIR" to "リーニュクレール", "PASTEL" to "ウォーターカラー",
        "VINTAGE" to "ヴィンテージ", "PARTCOLOR" to "パートカラー", "ART_BKT" to "ART BKT",
    )

    fun valueLabel(prop: String, v: String): String = when {
        prop == "TAKEMODE" -> when (v) { "iAuto" -> "iAUTO"; "movie" -> "動画"; else -> v }
        prop == "SHUTTER" -> if (v.endsWith("\"")) v else "1/$v"
        prop == "APERTURE" -> "F$v"
        prop == "EXPREV" -> if (v.trimStart('+', '-') == "0.0") "±0.0" else v
        prop == "ISO" -> when (v) { "Auto" -> "AUTO"; "Low" -> "LOW"; else -> v }
        prop == "WB" -> when (v) {
            "WB_AUTO" -> "AUTO"; "MWB_FINE" -> "晴天"; "MWB_SHADE" -> "日陰"; "MWB_CLOUD" -> "曇天"
            "MWB_LAMP" -> "電球"; "MWB_FLUORESCENCE1" -> "蛍光灯"; "MWB_WATER_1" -> "水中"; "WB_CUSTOM1" -> "CWB"
            else -> v
        }
        prop.startsWith("WB_REV_G_") -> signed(v, "G", "M")
        prop.startsWith("WB_REV_") -> signed(v, "A", "B")
        prop == "CUSTOM_WB_KELVIN_1" -> "${v}K"
        prop == "AUTO_WB_DENKYU_COLORED_LEAVING" -> if (v == "ON") "残す" else "残さない"
        prop == "AE" -> when (v) { "AE_ESP" -> "ESP"; "AE_CENTER" -> "中央重点"; "AE_PINPOINT" -> "スポット"; else -> v }
        prop == "FOCUS_STILL" -> when (v) { "FOCUS_SAF" -> "S-AF"; "FOCUS_MF" -> "MF"; "FOCUS_CAF" -> "C-AF"; else -> v }
        prop == "FACE_SCAN" -> when (v) { "FACE_SCAN_OFF" -> "オフ"; "FACE_SCAN_ON" -> "顔優先"; "FACE_SCAN_NEAR" -> "近い瞳"; else -> v }
        prop == "TAKE_DRIVE" -> when (v) { "DRIVE_NORMAL" -> "単写"; "DRIVE_CONTINUE" -> "連写"; else -> v }
        prop == "CONTINUOUS_SHOOTING_VELOCITY" -> "${v}コマ/秒"
        prop == "ASPECT_RATIO" -> v.split('_').joinToString(":") { it.trimStart('0').ifEmpty { "0" } }
        prop == "IMAGESIZE" -> v.replace('x', '×')
        prop == "COMPRESSIBILITY_RATIO" -> when (v) {
            "CMP_2_7" -> "SF 1/2.7"; "CMP_4" -> "F 1/4"; "CMP_8" -> "N 1/8"; "CMP_12" -> "B 1/12"; else -> v
        }
        prop == "RAW" -> if (v == "ON") "JPEG+RAW" else "JPEG"
        prop == "COLORTONE" || prop == "RECENTLY_ART_FILTER" -> ART_LABEL[v] ?: when (v) {
            "I_FINISH" -> "i-Finish"; "VIVID" -> "Vivid"; "NATURAL" -> "Natural"; "FLAT" -> "Flat"
            "Portrait" -> "Portrait"; "Monotone" -> "モノトーン"; "ePortrait" -> "e-Portrait"
            "COLOR_CREATOR" -> "カラークリエーター"; "CUSTOM" -> "カスタム"
            else -> v
        }
        prop.startsWith("ART_EFFECT_TYPE_") -> when (v) { "TYPE1" -> "I"; "TYPE2" -> "II"; "TYPE3" -> "III"; else -> v }
        prop.startsWith("ART_EFFECT_HYBRID_") -> when (v) {
            "OFF" -> "なし"; "FANTASIC_FOCUS" -> "ソフトフォーカス"; "TOY_PHOTO" -> "周辺減光"; "WHITE_EDGE" -> "ホワイトエッジ"
            "FRAME_JAGGY" -> "フレーム"; "STARLIGHT" -> "スターライト"; "MINIATURE_VERTICAL" -> "ジオラマ（縦）"
            "MINIATURE_HORIZON" -> "ジオラマ（横）"; "SHADING_HORIZON" -> "シェーディング（上下）"
            "SHADING_VERTICAL" -> "シェーディング（左右）"
            else -> v
        }
        prop == "COLOR_PHASE" -> "色 $v"
        prop == "COLOR_CREATOR_COLOR" -> "色相 $v"
        prop.startsWith("MONOTONEFILTER_") -> when (v) {
            "NORMAL" -> "なし"; "YELLOW" -> "黄"; "ORANGE" -> "オレンジ"; "RED" -> "赤"; "GREEN" -> "緑"; else -> v
        }
        prop.startsWith("MONOTONECOLOR_") -> when (v) {
            "NORMAL" -> "なし"; "LIKE_SEPIA" -> "セピア"; "LIKE_BLUE" -> "青"; "LIKE_PURPLE" -> "紫"; "LIKE_GREEN" -> "緑"; else -> v
        }
        prop.startsWith("EFFECT_LEVEL_") -> when (v) { "HIGH" -> "強"; "STANDARD" -> "標準"; "LOW" -> "弱"; else -> v }
        prop.startsWith("TONE_") && !prop.startsWith("TONE_CONTROL_") -> when (v) {
            "AUTO" -> "オート"; "NORMAL" -> "標準"; "HIGHKEY" -> "ハイキー"; "LOWKEY" -> "ローキー"; else -> v
        }
        else -> if (v == "0") "±0" else v
    }

    /** "+3" → "A3"、"-2" → "B2"、"0" → "0" */
    private fun signed(v: String, plus: String, minus: String): String = when {
        v.startsWith("+") -> plus + v.drop(1)
        v.startsWith("-") -> minus + v.drop(1)
        else -> v
    }
}
