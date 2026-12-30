package local.fountainqr.engine

import org.json.JSONObject

data class SessionInfo(
    val ok: Boolean,
    val sessionId: String = "",
    val totalBytes: Int = 0,
    val blockSize: Int = 0,
    val blockCount: Int = 0,
    val crc32Hex: String = "",
    val error: String = "",
)

data class DecodeProgress(
    val ok: Boolean,
    val accepted: Boolean = false,
    val sessionId: String = "",
    val blockCount: Int = 0,
    val solvedCount: Int = 0,
    val dropletsReceived: Int = 0,
    val complete: Boolean = false,
    val crcValid: Boolean = false,
    val solvedBlocks: Set<Int> = emptySet(),
    val error: String = "",
)

data class DropReport(
    val ok: Boolean,
    val blockCount: Int = 0,
    val sentDroplets: Int = 0,
    val droppedDroplets: Int = 0,
    val receivedDroplets: Int = 0,
    val overheadPct: Double = 0.0,
    val crcMatched: Boolean = false,
    val elapsedMs: Double = 0.0,
    val error: String = "",
)

/** Rust 返回 JSON 的解析；字段名与 CONTRACT.md 一致，畸形输入一律返回 ok=false。 */
object EngineJson {
    fun session(json: String): SessionInfo = runCatching {
        val o = JSONObject(json)
        SessionInfo(
            ok = o.optBoolean("ok"),
            sessionId = o.optString("sessionId"),
            totalBytes = o.optInt("totalBytes"),
            blockSize = o.optInt("blockSize"),
            blockCount = o.optInt("blockCount"),
            crc32Hex = o.optString("crc32Hex"),
            error = o.optString("error"),
        )
    }.getOrElse { SessionInfo(ok = false, error = "会话 JSON 无法解析") }

    fun progress(json: String): DecodeProgress = runCatching {
        val o = JSONObject(json)
        val solved = o.optJSONArray("solvedBlocks")
        DecodeProgress(
            ok = o.optBoolean("ok"),
            accepted = o.optBoolean("accepted"),
            sessionId = o.optString("sessionId"),
            blockCount = o.optInt("blockCount"),
            solvedCount = o.optInt("solvedCount"),
            dropletsReceived = o.optInt("dropletsReceived"),
            complete = o.optBoolean("complete"),
            crcValid = o.optBoolean("crcValid"),
            solvedBlocks = if (solved == null) emptySet() else
                (0 until solved.length()).map { solved.getInt(it) }.toSet(),
            error = o.optString("error"),
        )
    }.getOrElse { DecodeProgress(ok = false, error = "进度 JSON 无法解析") }

    fun drop(json: String): DropReport = runCatching {
        val o = JSONObject(json)
        DropReport(
            ok = o.optBoolean("ok"),
            blockCount = o.optInt("blockCount"),
            sentDroplets = o.optInt("sentDroplets"),
            droppedDroplets = o.optInt("droppedDroplets"),
            receivedDroplets = o.optInt("receivedDroplets"),
            overheadPct = o.optDouble("overheadPct", 0.0),
            crcMatched = o.optBoolean("crcMatched"),
            elapsedMs = o.optDouble("elapsedMs", 0.0),
            error = o.optString("error"),
        )
    }.getOrElse { DropReport(ok = false, error = "仿真 JSON 无法解析") }
}
