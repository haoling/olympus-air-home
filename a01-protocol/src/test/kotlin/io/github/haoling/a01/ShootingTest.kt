package io.github.haoling.a01

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShootingTest {
    private fun desc(name: String, value: String, enum: String, attr: String = "getset") =
        "<desc><propname>$name</propname><attribute>$attr</attribute><value>$value</value><enum>$enum</enum></desc>\n"

    private fun list(vararg d: String) = "<?xml version=\"1.0\"?>\n<desclist ver=\"1000\" name=\"AIR-A01\">\n${d.joinToString("")}</desclist>"

    private val pMode = list(
        desc("TAKEMODE", "A", "iAuto P A S M ART movie Genius"),
        desc("APERTURE", "5.6", "2.8 4.0 5.6 8.0"),
        desc("SHUTTER", "250", "4\" 1\" 2 125 250 500"),
        desc("EXPREV", "0.0", "-0.3 0.0 +0.3"),
        desc("ISO", "Auto", "Auto Low 200 400"),
        desc("WB", "MWB_LAMP", "WB_AUTO MWB_FINE MWB_LAMP WB_CUSTOM1"),
        desc("WB_REV_3000K", "+2", "-1 0 +1 +2"),
        desc("WB_REV_G_3000K", "-1", "-1 0 +1"),
        desc("WB_REV_AUTO", "0", "-1 0 +1"),
        desc("COLORTONE", "Monotone", "VIVID NATURAL Monotone POPART PARTCOLOR"),
        desc("CONTRAST_MONOCHROME", "0", "-1 0 +1"),
        desc("SATURATION_LEVEL_VIVID", "0", "-1 0 +1"),
        desc("MONOTONEFILTER_MONOCHROME", "RED", "NORMAL YELLOW RED"),
        desc("MONOTONECOLOR_MONOCHROME", "NORMAL", "NORMAL LIKE_SEPIA"),
        desc("TAKE_DRIVE", "DRIVE_NORMAL", "DRIVE_NORMAL DRIVE_CONTINUE"),
        desc("CONTINUOUS_SHOOTING_VELOCITY", "10", "1 5 10"),
        desc("BATTERY_LEVEL", "FULL", "FULL LOW", attr = "get"),
        desc("ASPECT_RATIO", "16_09", "04_03 16_09 03_02 06_06 03_04"),
        desc("RAW", "ON", "OFF ON"),
    )

    @Test fun parseDescList() {
        val d = CameraProps.parseDescList(pMode)
        assertEquals("A", d["TAKEMODE"]!!.value)
        assertEquals(listOf("4\"", "1\"", "2", "125", "250", "500"), d["SHUTTER"]!!.choices)
        assertFalse(d["BATTERY_LEVEL"]!!.settable)
        assertTrue(d["WB"]!!.settable)
    }

    @Test fun parseWrappedValue() {
        val d = CameraProps.parseDescList(desc("WB", "&lt;WB/WB_AUTO&gt;", "WB_AUTO"))
        assertEquals("WB_AUTO", d["WB"]!!.value)
    }

    @Test fun panelDependsOnCurrentSettings() {
        val items = Shooting.panelItems(CameraProps.parseDescList(pMode)).map { it.prop }
        // A モードなので絞りは出てシャッターは出ない
        assertTrue("APERTURE" in items)
        assertFalse("SHUTTER" in items)
        // 電球の WB 補正だけ出る
        assertTrue("WB_REV_3000K" in items && "WB_REV_G_3000K" in items)
        assertFalse("WB_REV_AUTO" in items)
        // モノトーンの仕上がりとフィルター・調色が出て、Vivid の彩度は出ない
        assertTrue("CONTRAST_MONOCHROME" in items && "MONOTONEFILTER_MONOCHROME" in items && "MONOTONECOLOR_MONOCHROME" in items)
        assertFalse("SATURATION_LEVEL_VIVID" in items)
        // 単写なので連写速度は出ない。読むだけのものも出ない
        assertFalse("CONTINUOUS_SHOOTING_VELOCITY" in items)
        assertFalse("BATTERY_LEVEL" in items)
    }

    @Test fun hiddenChoicesAndStep() {
        val d = CameraProps.parseDescList(pMode)
        assertFalse("movie" in Shooting.choices(d["TAKEMODE"]!!))
        assertEquals("8.0", Shooting.step(d["APERTURE"]!!, 1))
        assertEquals(null, Shooting.step(d["APERTURE"]!!.copy(value = "8.0"), 1)) // 端で止まる
    }

    @Test fun labels() {
        assertEquals("1/250", Shooting.valueLabel("SHUTTER", "250"))
        assertEquals("4\"", Shooting.valueLabel("SHUTTER", "4\""))
        assertEquals("A2", Shooting.valueLabel("WB_REV_3000K", "+2"))
        assertEquals("M1", Shooting.valueLabel("WB_REV_G_3000K", "-1"))
        assertEquals("16:9", Shooting.valueLabel("ASPECT_RATIO", "16_09"))
        assertEquals("±0.0", Shooting.valueLabel("EXPREV", "0.0"))
        assertEquals("ウォーターカラー", Shooting.valueLabel("RECENTLY_ART_FILTER", "PASTEL"))
        assertEquals("階調", Shooting.propLabel("TONE_VIVID"))
        assertEquals("シャドウ", Shooting.propLabel("TONE_CONTROL_LOW"))
    }

    @Test fun mySetValuesAndSummary() {
        val v = Shooting.mySetValues(CameraProps.parseDescList(pMode))
        assertEquals("A", v["TAKEMODE"])
        assertFalse("SHUTTER" in v)
        assertFalse("BATTERY_LEVEL" in v)
        assertEquals("A ・ F5.6 ・ ISO AUTO ・ WB 電球 ・ モノトーン ・ 16:9 ・ RAW", Shooting.summary(v))
    }

    @Test fun setListOrder() {
        val xml = CameraProps.setListXml(linkedMapOf("WB" to "WB_AUTO", "TAKEMODE" to "P", "SHUTTER" to "4\"", "COLORTONE" to "VIVID"))
        assertEquals(
            "<?xml version=\"1.0\"?>\n<set>\n" +
                "<prop name=\"COLORTONE\"><value>VIVID</value></prop>\n" +
                "<prop name=\"TAKEMODE\"><value>P</value></prop>\n" +
                "<prop name=\"WB\"><value>WB_AUTO</value></prop>\n" +
                "<prop name=\"SHUTTER\"><value>4\"</value></prop>\n" +
                "</set>\n",
            xml,
        )
    }

    @Test fun parseNotSetAndGetList() {
        assertEquals(listOf("APERTURE", "SHUTTER"), CameraProps.parseNotSet("<notset>\n<prop name=\"APERTURE\"/>\n<prop name=\"SHUTTER\"/>\n</notset>"))
        assertEquals(emptyList(), CameraProps.parseNotSet("<notset></notset>"))
        val g = CameraProps.parseGetList("<get><prop name=\"WB\">\n <value> WB_AUTO </value>\n</prop><prop name=\"ISO\"><value>200</value></prop></get>")
        assertEquals(mapOf("WB" to "WB_AUTO", "ISO" to "200"), g)
    }

    @Test fun mySetRoundTrip() {
        val sets = listOf(
            MySet("1", "夜\tの=街", linkedMapOf("TAKEMODE" to "S", "SHUTTER" to "4\"", "X" to "a\\b=c\nd")),
            MySet("2", "モノクロ", linkedMapOf()),
        )
        assertEquals(sets, MySet.decodeAll(MySet.encodeAll(sets)))
    }

    @Test fun chunkedBody() {
        val raw = "4\r\n<des\r\n7;x=1\r\nclist/>\r\n0\r\n\r\nGARBAGE"
        val text = ChunkedInputStream(raw.byteInputStream()).readBytes().toString(Charsets.UTF_8)
        assertEquals("<desclist/>", text)
    }

    @Test fun candidatesFollowValues() {
        val base = Shooting.candidateProps(emptyMap())
        assertTrue("TAKEMODE" in base && "WB" in base)
        val more = Shooting.candidateProps(mapOf("TAKEMODE" to "ART", "RECENTLY_ART_FILTER" to "PARTCOLOR", "WB" to "MWB_LAMP"))
        assertTrue("ART_EFFECT_TYPE_PARTCOLOR" in more && "COLOR_PHASE" in more && "WB_REV_3000K" in more)
    }
}
