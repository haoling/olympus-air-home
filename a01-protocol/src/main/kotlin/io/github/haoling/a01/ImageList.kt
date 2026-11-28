package io.github.haoling.a01

import java.time.LocalDateTime

/** get_imglist.cgi の 1 行分 */
data class OpcFile(
    val directory: String,
    val name: String,
    val size: Long,
    val attribute: Int,
    val date: Int,
    val time: Int,
) {
    val path: String get() = if (directory.endsWith("/")) "$directory$name" else "$directory/$name"
    val isDirectory: Boolean get() = attribute and 0x10 != 0
    val extension: String get() = name.substringAfterLast('.', "").uppercase()
    val isJpeg: Boolean get() = extension == "JPG"
    val isRaw: Boolean get() = extension == "ORF"
    val isMovie: Boolean get() = extension == "MOV" || extension == "AVI"

    /** FAT の日時。日付未設定などで不正なら null */
    val timestamp: LocalDateTime?
        get() = runCatching {
            LocalDateTime.of(
                ((date shr 9) and 0x7F) + 1980, (date shr 5) and 0x0F, date and 0x1F,
                (time shr 11) and 0x1F, (time shr 5) and 0x3F, (time and 0x1F) * 2,
            )
        }.getOrNull()
}

object ImageList {
    /**
     * ```
     * VER_100
     * /DCIM/100OLYMP,P6230001.JPG,269117,32,18324,25692
     * ```
     */
    fun parse(text: String): List<OpcFile> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("VER_") }
            .mapNotNull { line ->
                val c = line.split(',')
                if (c.size < 6) return@mapNotNull null
                OpcFile(
                    directory = c[0],
                    name = c[1],
                    size = c[2].toLongOrNull() ?: 0,
                    attribute = c[3].toIntOrNull() ?: 0,
                    date = c[4].toIntOrNull() ?: 0,
                    time = c[5].toIntOrNull() ?: 0,
                )
            }
            .toList()
}
