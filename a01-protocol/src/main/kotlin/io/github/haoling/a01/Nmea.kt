package io.github.haoling.a01

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * 位置情報の登録（send_locationinfo.cgi）用の NMEA 0183 文。
 * 公式 SDK: OLYCamera.setGeolocation(location) は「GPGGA と GPRMC の 2 文」を受け取り、
 * `POST /send_locationinfo.cgi?location=valid`（text/plain、本文そのまま）で送る。
 * clearGeolocation は `GET /send_locationinfo.cgi?location=void`。
 * 登録した状態で撮影すると、その位置が Exif に入る。
 */
object Nmea {
    private val TIME = DateTimeFormatter.ofPattern("HHmmss.SS", Locale.US).withZone(ZoneOffset.UTC)
    private val DATE = DateTimeFormatter.ofPattern("ddMMyy", Locale.US).withZone(ZoneOffset.UTC)

    /** GPGGA + GPRMC（CRLF 区切り、最後にも CRLF） */
    fun sentences(
        latitude: Double,
        longitude: Double,
        altitudeM: Double? = null,
        time: Instant = Instant.now(),
        speedMps: Double? = null,
        bearingDeg: Double? = null,
    ): String = gga(latitude, longitude, altitudeM, time) + "\r\n" + rmc(latitude, longitude, time, speedMps, bearingDeg) + "\r\n"

    fun gga(lat: Double, lon: Double, altitudeM: Double?, time: Instant): String {
        val alt = altitudeM?.let { "%.1f".format(Locale.US, it) } ?: ""
        val altUnit = if (altitudeM != null) "M" else ""
        return withChecksum("GPGGA,${TIME.format(time)},${latField(lat)},${lonField(lon)},1,08,1.0,$alt,$altUnit,0.0,M,,")
    }

    fun rmc(lat: Double, lon: Double, time: Instant, speedMps: Double?, bearingDeg: Double?): String {
        val knots = speedMps?.let { "%.1f".format(Locale.US, it * 1.943844) } ?: ""
        val course = bearingDeg?.let { "%.1f".format(Locale.US, it) } ?: ""
        return withChecksum("GPRMC,${TIME.format(time)},A,${latField(lat)},${lonField(lon)},$knots,$course,${DATE.format(time)},,,A")
    }

    /** ddmm.mmmm,N|S */
    internal fun latField(lat: Double): String {
        val a = abs(lat)
        val d = a.toInt()
        val m = (a - d) * 60.0
        return "%02d%07.4f,%s".format(Locale.US, d, m, if (lat >= 0) "N" else "S")
    }

    /** dddmm.mmmm,E|W */
    internal fun lonField(lon: Double): String {
        val a = abs(lon)
        val d = a.toInt()
        val m = (a - d) * 60.0
        return "%03d%07.4f,%s".format(Locale.US, d, m, if (lon >= 0) "E" else "W")
    }

    /** "$本体*XX"（XX は $ と * の間の XOR） */
    internal fun withChecksum(body: String): String {
        var c = 0
        for (ch in body) c = c xor ch.code
        return "$" + body + "*" + "%02X".format(c)
    }
}
