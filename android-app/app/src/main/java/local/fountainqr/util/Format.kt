package local.fountainqr.util

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

object Format {
    fun bytes(n: Int): String = when {
        n < 1024 -> "$n B"
        else -> "%.1f KB".format(n / 1024.0)
    }

    fun frame(seq: Int): String = "#%03d".format(seq)

    fun frameLine(seq: Int, fps: Int, blockCount: Int, crc: String): String =
        "帧 ${frame(seq)} · $fps FPS · K=$blockCount 块 · CRC $crc"

    /** 严格 UTF-8 解码；非法序列或含二进制控制字符时返回 null（按文件处理）。 */
    fun utf8OrNull(data: ByteArray): String? = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(data))
            .toString()
    }.getOrNull()?.takeIf { s -> s.none { it < ' ' && it != '\n' && it != '\r' && it != '\t' } }

    /** 取液滴的会话指纹；格式或前缀不符返回 null。 */
    fun sessionKey(droplet: String, prefix: String): String? {
        val p = droplet.split(':')
        if (p.size != 8 || p[0] != prefix || p[1].length != 4) return null
        if (p[1].toIntOrNull(16) == null || p[5].toLongOrNull(16) == null || p[6].toLongOrNull(16) == null) return null
        if (listOf(p[2], p[3], p[4]).any { (it.toIntOrNull() ?: 0) <= 0 }) return null
        return "${p[1]}:${p[2]}:${p[3]}:${p[4]}:${p[6]}"
    }
}
