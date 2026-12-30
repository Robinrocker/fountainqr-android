package local.fountainqr.engine

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/*
 * Demo Mode：缺少 .so 时的纯 Kotlin 替身，用于演示界面与流程。
 * 它的 seed→源块索引算法与 Rust 引擎不保证一致，因此液滴前缀用 FQD1（而非 FQ1），
 * 避免两种引擎互扫时静默解出错误数据。
 */

private const val MAX_BYTES = 262_144

internal fun crc32Hex(data: ByteArray): String =
    "%08X".format(CRC32().apply { update(data) }.value)

private fun xorInto(target: ByteArray, other: ByteArray) {
    for (i in target.indices) target[i] = (target[i].toInt() xor other[i].toInt()).toByte()
}

/** Robust Soliton 度分布采样。 */
private fun sampleDegree(k: Int, rnd: Random): Int {
    val c = 0.05
    val delta = 0.5
    val s = maxOf(1.0, c * ln(k / delta) * sqrt(k.toDouble()))
    val spike = ceil(k / s).toInt().coerceIn(1, k)
    val weights = DoubleArray(k) { i ->
        val d = i + 1
        val ideal = if (d == 1) 1.0 / k else 1.0 / (d.toDouble() * (d - 1))
        val extra = when {
            d < spike -> s / (k.toDouble() * d)
            d == spike -> maxOf(0.0, s * ln(s / delta) / k)
            else -> 0.0
        }
        ideal + extra
    }
    var x = rnd.nextDouble() * weights.sum()
    for (i in weights.indices) {
        x -= weights[i]
        if (x <= 0) return i + 1
    }
    return k
}

/** seed < K 为系统块；否则由 seed 确定性地选出 XOR 组合。 */
internal fun demoIndices(seed: Long, k: Int): IntArray {
    if (seed < k) return intArrayOf(seed.toInt())
    val rnd = Random(seed * -7046029254386353131L)
    val degree = sampleDegree(k, rnd)
    val picked = LinkedHashSet<Int>()
    while (picked.size < degree) picked.add(rnd.nextInt(k))
    return picked.toIntArray()
}

internal class DemoEncoder(data: ByteArray, val blockSize: Int, private val sessionId: String) {
    val totalBytes = data.size
    val blockCount = (data.size + blockSize - 1) / blockSize
    val crc = crc32Hex(data)

    // 末块不足部分补零。
    private val blocks = Array(blockCount) { i ->
        ByteArray(blockSize).also { block ->
            val from = i * blockSize
            data.copyInto(block, 0, from, minOf(from + blockSize, data.size))
        }
    }

    fun droplet(seq: Int): String {
        val seed = seq.toLong() and 0xFFFFFFFFL
        val payload = ByteArray(blockSize)
        demoIndices(seed, blockCount).forEach { xorInto(payload, blocks[it]) }
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
        return "FQD1:$sessionId:$totalBytes:$blockSize:$blockCount:${"%08X".format(seed)}:$crc:$b64"
    }
}

/** 信念传播（剥离法）解码器。 */
internal class DemoDecoder {
    private class Pending(val indices: MutableSet<Int>, val data: ByteArray)

    private var key = ""
    private var sessionId = ""
    private var totalBytes = 0
    private var crc = ""
    private var blocks = arrayOfNulls<ByteArray>(0)
    private val pending = ArrayList<Pending>()
    private var solved = 0
    private var received = 0
    private var result = ByteArray(0)

    fun reset() {
        key = ""
        sessionId = ""
        totalBytes = 0
        crc = ""
        blocks = arrayOfNulls(0)
        pending.clear()
        solved = 0
        received = 0
        result = ByteArray(0)
    }

    fun take(): ByteArray = result.copyOf()

    fun feed(text: String): DecodeProgress {
        val p = text.trim().split(':')
        if (p.size != 8 || p[0] != "FQD1") return reject("不是 Demo 液滴（FQD1）")
        val total = p[2].toIntOrNull()
        val size = p[3].toIntOrNull()
        val k = p[4].toIntOrNull()
        val seed = p[5].toLongOrNull(16)
        val payload = runCatching { Base64.getUrlDecoder().decode(p[7]) }.getOrNull()
        if (total == null || size == null || k == null || seed == null || payload == null ||
            total !in 1..MAX_BYTES || size !in 1..2048 || k != (total + size - 1) / size ||
            seed < 0 || payload.size != size
        ) return reject("液滴字段非法")

        val newKey = "${p[1]}:$total:$size:$k:${p[6]}"
        if (newKey != key) {
            reset()
            key = newKey
            sessionId = p[1]
            totalBytes = total
            crc = p[6]
            blocks = arrayOfNulls(k)
        }
        received++
        if (result.isEmpty()) {
            insert(Pending(demoIndices(seed, k).toMutableSet(), payload))
            if (solved == k) finish(size)
        }
        return snapshot()
    }

    private fun insert(first: Pending) {
        val queue = ArrayDeque<Pending>()
        queue.add(first)
        while (queue.isNotEmpty()) {
            val d = queue.removeFirst()
            val known = d.indices.filter { blocks[it] != null }
            known.forEach { xorInto(d.data, blocks[it]!!) }
            d.indices.removeAll(known.toSet())
            when (d.indices.size) {
                0 -> Unit
                1 -> {
                    val index = d.indices.first()
                    blocks[index] = d.data
                    solved++
                    val ready = pending.filter { index in it.indices }
                    pending.removeAll(ready.toSet())
                    queue.addAll(ready)
                }
                else -> pending.add(d)
            }
        }
    }

    private fun finish(blockSize: Int) {
        val out = ByteArray(blocks.size * blockSize)
        blocks.forEachIndexed { i, b -> b!!.copyInto(out, i * blockSize) }
        val data = out.copyOf(totalBytes)
        if (crc32Hex(data).equals(crc, ignoreCase = true)) result = data
    }

    private fun snapshot(): DecodeProgress {
        val valid = result.isNotEmpty()
        val failed = !valid && blocks.isNotEmpty() && solved == blocks.size
        return DecodeProgress(
            ok = true,
            accepted = true,
            sessionId = sessionId,
            blockCount = blocks.size,
            solvedCount = solved,
            dropletsReceived = received,
            complete = valid,
            crcValid = valid,
            solvedBlocks = blocks.indices.filter { blocks[it] != null }.toSet(),
            error = if (failed) "CRC-32 校验失败" else "",
        )
    }

    private fun reject(reason: String) = DecodeProgress(ok = true, accepted = false, error = reason)
}

class DemoBackend : FountainBackend {
    override val isNative = false
    override val dropletPrefix = "FQD1"

    @Volatile
    private var encoder: DemoEncoder? = null
    private val decoder = DemoDecoder()

    private fun validate(data: ByteArray, blockSize: Int): String = when {
        data.isEmpty() -> "数据为空"
        data.size > MAX_BYTES -> "数据超过 256KB"
        blockSize !in 16..512 -> "块大小越界"
        else -> ""
    }

    override fun startEncode(data: ByteArray, blockSize: Int): SessionInfo {
        encoder = null
        val error = validate(data, blockSize)
        if (error.isNotEmpty()) return SessionInfo(ok = false, error = error)
        val sid = "%04X".format(Random.nextInt(0x10000))
        val e = DemoEncoder(data, blockSize, sid)
        encoder = e
        return SessionInfo(true, sid, e.totalBytes, e.blockSize, e.blockCount, e.crc)
    }

    override fun nextDroplet(seqIndex: Int): String = encoder?.droplet(seqIndex).orEmpty()

    override fun renderQr(content: String): IntArray = runCatching {
        val m = Encoder.encode(content, ErrorCorrectionLevel.M).matrix
        val n = m.width
        IntArray(n * n + 1) { i ->
            if (i == 0) n else m.get((i - 1) % n, (i - 1) / n).toInt()
        }
    }.getOrElse { IntArray(0) }

    @Synchronized
    override fun feed(dropletText: String): DecodeProgress = decoder.feed(dropletText)

    @Synchronized
    override fun takeDecoded(): ByteArray = decoder.take()

    @Synchronized
    override fun resetDecoder() = decoder.reset()

    override fun simulate(data: ByteArray, blockSize: Int, dropRate: Float): DropReport {
        val error = validate(data, blockSize)
        if (error.isNotEmpty()) return DropReport(ok = false, error = error)
        val start = System.nanoTime()
        val enc = DemoEncoder(data, blockSize, "51AB")
        val dec = DemoDecoder()
        val rnd = Random.Default
        val rate = dropRate.coerceIn(0f, 0.7f)
        var sent = 0
        var dropped = 0
        var done = false
        val limit = enc.blockCount * 30 + 200
        while (!done && sent < limit) {
            val droplet = enc.droplet(sent++)
            if (rnd.nextFloat() < rate) dropped++ else done = dec.feed(droplet).complete
        }
        val received = sent - dropped
        return DropReport(
            ok = done,
            blockCount = enc.blockCount,
            sentDroplets = sent,
            droppedDroplets = dropped,
            receivedDroplets = received,
            overheadPct = (received - enc.blockCount) * 100.0 / enc.blockCount,
            crcMatched = done && dec.take().contentEquals(data),
            elapsedMs = (System.nanoTime() - start) / 1e6,
            error = if (done) "" else "超过帧数上限仍未解出",
        )
    }
}
