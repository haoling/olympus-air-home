package io.github.haoling.a01

import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlePacketTest {
    private fun hex(s: String) = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    @Test fun execPwonPacketMatchesSpec() {
        assertContentEquals(hex("01 01 04 0f 01 01 02 13 00"), A01Ble.buildCommand(1, 15, 1, byteArrayOf(2)))
    }

    @Test fun setPasswordPacketMatchesSpec() {
        assertContentEquals(
            hex("01 01 09 0c 01 02 31 32 33 34 35 36 44 00"),
            A01Ble.buildCommand(1, 12, 2, "123456".toByteArray()),
        )
    }

    @Test fun parseResponse() {
        // [04][seq][len=5][cid=15][01][oid=1][status=2][content=00][sum]
        val body = byteArrayOf(15, 1, 1, 2, 0)
        val sum = body.sumOf { it.toInt() and 0xFF } and 0xFF
        val pkt = byteArrayOf(4, 7, 5) + body + byteArrayOf(sum.toByte())
        val r = assertNotNull(A01Ble.parseResponse(pkt, 15, 1))
        assertEquals(7, r.seq)
        assertEquals(A01Ble.STATUS_DENIED, r.status)
        assertContentEquals(byteArrayOf(0), r.content)
        pkt[pkt.size - 1] = (sum + 1).toByte()
        assertNull(A01Ble.parseResponse(pkt))
    }
}

class ImageListTest {
    @Test fun parseSample() {
        val list = ImageList.parse("VER_100\r\n/DCIM/100OLYMP,P6230001.JPG,269117,32,18324,25692\r\n/DCIM,100OLYMP,0,16,18324,25692\r\n")
        assertEquals(2, list.size)
        val f = list[0]
        assertEquals("/DCIM/100OLYMP/P6230001.JPG", f.path)
        assertTrue(f.isJpeg)
        // 18324 = 2015-12-20, 25692 = 12:34:56
        assertEquals("2015-12-20T12:34:56", f.timestamp.toString())
        assertTrue(list[1].isDirectory)
        assertEquals("/DCIM/100OLYMP", list[1].path)
    }
}

class RtpTest {
    private fun rtp(seq: Int, marker: Boolean, ext: ByteArray?, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x80 or (if (ext != null) 0x10 else 0))
        out.write((if (marker) 0x80 else 0) or 96)
        out.write(seq shr 8); out.write(seq and 0xFF)
        repeat(8) { out.write(0) }
        if (ext != null) {
            out.write(0); out.write(1)
            out.write(0); out.write(ext.size / 4)
            out.write(ext)
        }
        out.write(payload)
        return out.toByteArray()
    }

    private fun word(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    @Test fun assemblesFrameAndParsesExtension() {
        // framesize(1)=10 / orientation(4)=6
        val ext = byteArrayOf(0, 1, 0, 1) + word(10) + byteArrayOf(0, 4, 0, 1) + word(6)
        val a = RtpJpegAssembler()
        assertNull(a.accept(rtp(100, false, ext, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3))))
        val f = assertNotNull(a.accept(rtp(101, true, null, byteArrayOf(4, 5, 6, 0xFF.toByte(), 0xD9.toByte()))))
        assertEquals(10, f.jpeg.size)
        assertEquals(6, f.info.orientation)
    }

    @Test fun dropsFrameOnSequenceGap() {
        val a = RtpJpegAssembler()
        a.accept(rtp(1, false, ByteArray(0), byteArrayOf(0xFF.toByte(), 0xD8.toByte())))
        assertNull(a.accept(rtp(3, true, null, byteArrayOf(0xFF.toByte(), 0xD9.toByte()))))
        assertEquals(1, a.droppedFrames)
    }
}

class OpcHttpTest {
    @Test fun sendsRequiredHeadersAndParsesResponse() {
        val server = ServerSocket(0)
        var request = ""
        val t = thread {
            server.accept().use { s ->
                val r = s.getInputStream().bufferedReader()
                val lines = generateSequence { r.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                request = lines.joinToString("\n")
                val body = "<?xml version=\"1.0\"?><connectmode>OPC</connectmode>"
                s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/xml\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray())
            }
        }
        val cam = OpcCamera(OpcHttp(host = "127.0.0.1", port = server.localPort))
        assertEquals("OPC", cam.getConnectMode())
        t.join()
        server.close()
        assertTrue(request.startsWith("GET /get_connectmode.cgi HTTP/1.1"))
        assertTrue("User-Agent: OlympusCameraKit" in request)
        assertTrue("Host: 127.0.0.1" in request)
    }
}

class TimeSyncTest {
    private val t = java.time.Instant.parse("2026-11-28T05:02:42Z")

    @Test fun tokyo() {
        assertEquals("utctime=20261128T050242&diff=+0900", utcTimeDiffQuery(t, java.time.ZoneId.of("Asia/Tokyo")))
    }

    @Test fun negativeAndHalfHourOffsets() {
        assertEquals("utctime=20261128T050242&diff=-0330", utcTimeDiffQuery(t, java.time.ZoneId.of("America/St_Johns")))
        assertEquals("utctime=20261128T050242&diff=+0530", utcTimeDiffQuery(t, java.time.ZoneId.of("Asia/Kolkata")))
        assertEquals("utctime=20261128T050242&diff=+0000", utcTimeDiffQuery(t, java.time.ZoneOffset.UTC))
    }

    @Test fun daylightSavingIncluded() {
        val summer = java.time.Instant.parse("2026-07-01T12:00:00Z")
        assertEquals("utctime=20260701T120000&diff=-0400", utcTimeDiffQuery(summer, java.time.ZoneId.of("America/New_York")))
        assertEquals("utctime=20261128T050242&diff=-0500", utcTimeDiffQuery(t, java.time.ZoneId.of("America/New_York")))
    }
}
