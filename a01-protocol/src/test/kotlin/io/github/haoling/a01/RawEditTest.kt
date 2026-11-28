package io.github.haoling.a01

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RawEditTest {
    @Test fun setlistBody() {
        val b = RawEdit.body(RawEditBodyFormat.SETLIST_XML, linkedMapOf("WB" to "WB_AUTO", "EXPREV" to "+0.3"))
        assertEquals(
            "<?xml version=\"1.0\"?>\n<set>\n<prop name=\"WB\"><value>WB_AUTO</value></prop>\n<prop name=\"EXPREV\"><value>+0.3</value></prop>\n</set>\n",
            b,
        )
    }

    @Test fun sdkStringBody() {
        assertEquals("<WB/WB_AUTO><COLORTONE/VIVID>", RawEdit.body(RawEditBodyFormat.SDK_PROPERTY_STRING, linkedMapOf("WB" to "WB_AUTO", "COLORTONE" to "VIVID")))
    }

    @Test fun progress() {
        assertEquals(0.25f, RawEdit.progress("<processing>1/4</processing>"))
        assertNull(RawEdit.progress("<processing>1/0</processing>"))
        assertNull(RawEdit.progress(""))
    }

    @Test fun plainValue() {
        assertEquals("WB_AUTO", RawEdit.plainValue("<WB/WB_AUTO>"))
        assertEquals("+0.3", RawEdit.plainValue("+0.3"))
    }
}

class NmeaTest {
    @Test fun checksumMatchesKnownSentence() {
        // よく知られた例文: $GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47
        assertEquals("\$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47",
            Nmea.withChecksum("GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,"))
    }

    @Test fun coordinates() {
        assertEquals("3540.8720,N", Nmea.latField(35.6812))
        assertEquals("13945.9020,E", Nmea.lonField(139.76503333333))
        assertEquals("3352.0000,S", Nmea.latField(-33.866666666667))
    }

    @Test fun sentences() {
        val s = Nmea.sentences(35.6812, 139.7671, 40.0, Instant.parse("2026-11-28T03:04:05.67Z"))
        val lines = s.split("\r\n")
        assertEquals(3, lines.size)
        assert(lines[0].startsWith("\$GPGGA,030405.67,3540.8720,N,13946.0260,E,1,08,1.0,40.0,M,")) { lines[0] }
        assert(lines[1].startsWith("\$GPRMC,030405.67,A,3540.8720,N,13946.0260,E,,,281126,,,A*")) { lines[1] }
        assertEquals("", lines[2])
    }
}
