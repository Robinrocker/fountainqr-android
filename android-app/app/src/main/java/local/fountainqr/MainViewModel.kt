package local.fountainqr

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.fountainqr.engine.DecodeProgress
import local.fountainqr.engine.DropReport
import local.fountainqr.engine.SessionInfo
import local.fountainqr.engine.createBackend
import local.fountainqr.util.Format
import kotlin.random.Random

const val MAX_SEND_BYTES = 128 * 1024
private const val MAX_COPY_BLOCKS = 200

private val SAMPLE_TEXT = """
    ◢ FOUNTAIN QR · 气隙传输终端 ◣
    你正在看到的不是一张二维码，而是一股喷泉。
    没有网络，没有蓝牙，没有数据线——只有光。
    原文被切成若干源块，每一帧是其中几块的 XOR 液滴。
    漏扫、乱序、手抖、遮挡都没关系：
    只要接住足够多的任意液滴，信念传播就会像解谜一样
    一块接一块地把原文剥出来，最后用 CRC-32 盖章验收。
    ——————————————
    TRANSMISSION 001 // THE AIR GAP IS NOT A WALL.
    It is a window. Point a camera at it and drink from the fountain.
    ✦ 丢掉一半帧，照样一字不差 ✦
    现在就切到「丢帧实验室」，亲手掐掉几帧试试。
""".trimIndent()

data class TxFrame(val seq: Int, val droplet: String, val matrix: IntArray)

data class Decoded(val sessionId: String, val bytes: ByteArray, val text: String?)

data class RxState(
    val progress: DecodeProgress? = null,
    val uniqueDroplets: Int = 0,
    val decoded: Decoded? = null,
    val message: String = "",
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val backend = createBackend()
    val isNative = backend.isNative

    // 编码器、解码器各用一条串行队列，保证会话状态按调用顺序演进。
    private val txDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val rxDispatcher = Dispatchers.Default.limitedParallelism(1)

    // ---- 发射 ----
    var draft by mutableStateOf(SAMPLE_TEXT)
    var sourceLabel by mutableStateOf("示范文本")
        private set
    var session by mutableStateOf<SessionInfo?>(null)
        private set
    var frame by mutableStateOf<TxFrame?>(null)
        private set
    var txError by mutableStateOf("")
        private set
    var playing by mutableStateOf(true)
    var fps by mutableIntStateOf(6)
    var blockSize by mutableIntStateOf(96)
    private var payload = SAMPLE_TEXT.toByteArray()
    private var nextSeq = 0
    private var generation = 0

    init {
        restartSession()
    }

    fun sendDraft() = send(draft.toByteArray(), "编辑文本")

    private fun send(data: ByteArray, label: String) {
        if (data.isEmpty()) {
            txError = "内容为空，无法发射"
            return
        }
        if (data.size > MAX_SEND_BYTES) {
            txError = "超过 128KB 上限，无法发射"
            return
        }
        payload = data
        sourceLabel = label
        playing = true
        restartSession()
    }

    /** 块大小或数据变化后重开会话。 */
    fun restartSession() {
        val gen = ++generation
        val data = payload
        val size = blockSize
        session = null
        frame = null
        txError = ""
        viewModelScope.launch {
            val info = withContext(txDispatcher) { backend.startEncode(data, size) }
            if (gen != generation) return@launch
            if (info.ok) {
                nextSeq = 0
                session = info
                emitNextFrame()
            } else {
                txError = info.error.ifEmpty { "编码会话启动失败" }
            }
        }
    }

    suspend fun emitNextFrame() {
        if (session == null) return
        val gen = generation
        val seq = nextSeq
        val next = withContext(txDispatcher) {
            val droplet = backend.nextDroplet(seq)
            val matrix = if (droplet.isEmpty()) IntArray(0) else backend.renderQr(droplet)
            TxFrame(seq, droplet, matrix)
        }
        if (gen != generation) return
        val n = next.matrix.firstOrNull() ?: 0
        if (n <= 0 || next.matrix.size != n * n + 1) {
            txError = "二维码生成失败（帧 ${Format.frame(seq)}）"
            return
        }
        frame = next
        nextSeq = seq + 1
    }

    fun importFile(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "文件"
                    val data = resolver.openInputStream(uri)!!.use { input ->
                        // 最多读到上限 + 1 字节，超限即可判定，避免读入大文件。
                        val buffer = ByteArray(MAX_SEND_BYTES + 1)
                        var total = 0
                        while (total < buffer.size) {
                            val read = input.read(buffer, total, buffer.size - total)
                            if (read < 0) break
                            total += read
                        }
                        buffer.copyOf(total)
                    }
                    name to data
                }
            }
            result.fold(
                onSuccess = { (name, data) -> send(data, name) },
                onFailure = { txError = "读取文件失败" },
            )
        }
    }

    /** 前 K+4 帧液滴文本（换行分隔），用于单机在接收页粘贴自测；块数过多返回 null。 */
    suspend fun sampleDroplets(): String? {
        val info = session ?: return null
        if (info.blockCount > MAX_COPY_BLOCKS) return null
        return withContext(txDispatcher) {
            (0 until info.blockCount + 4).joinToString("\n") { backend.nextDroplet(it) }
        }
    }

    // ---- 接收 ----
    var rx by mutableStateOf(RxState())
        private set
    private var rxGeneration = 0

    // 以下两项只在 rxDispatcher 上访问。
    private var rxKey = ""
    private val seen = HashSet<String>()
    private var rxWorking = RxState()

    /** 可从任意线程调用（相机分析线程直接回调）。 */
    fun onDroplets(text: String) {
        viewModelScope.launch {
            val gen = rxGeneration
            val next = withContext(rxDispatcher) {
                text.split(Regex("\\s+")).filter { it.isNotEmpty() }.forEach(::feedOne)
                rxWorking
            }
            if (gen == rxGeneration) rx = next
        }
    }

    private fun feedOne(droplet: String) {
        val key = Format.sessionKey(droplet, backend.dropletPrefix)
        if (key == null) {
            val other = if (backend.isNative) "FQD1:" else "FQ1:"
            rxWorking = rxWorking.copy(
                message = if (droplet.startsWith(other)) "对端引擎不同（Native / Demo），无法互通" else "忽略了非液滴内容",
            )
            return
        }
        if (key != rxKey) {
            clearDecoder()
            rxKey = key
        }
        if (droplet in seen) return
        val progress = backend.feed(droplet)
        if (!progress.ok || !progress.accepted) {
            rxWorking = rxWorking.copy(message = progress.error.ifEmpty { "液滴被解码器拒绝" })
            return
        }
        seen.add(droplet)
        var decoded = rxWorking.decoded
        if (progress.complete && decoded == null) {
            val bytes = backend.takeDecoded()
            if (bytes.isNotEmpty()) decoded = Decoded(progress.sessionId, bytes, Format.utf8OrNull(bytes))
        }
        rxWorking = RxState(progress, seen.size, decoded, progress.error)
    }

    private fun clearDecoder() {
        backend.resetDecoder()
        seen.clear()
        rxKey = ""
        rxWorking = RxState()
    }

    fun resetReceiver() {
        rxGeneration++
        rx = RxState()
        viewModelScope.launch(rxDispatcher) { clearDecoder() }
    }

    fun saveDecoded(uri: Uri, onDone: (Boolean) -> Unit) {
        val data = rx.decoded?.bytes ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(data) }
                }.isSuccess
            }
            onDone(ok)
        }
    }

    // ---- 丢帧实验室 ----
    var dropRate by mutableFloatStateOf(0.4f)
    var labUseRandom by mutableStateOf(false)
    var labRunning by mutableStateOf(false)
        private set
    var report by mutableStateOf<DropReport?>(null)
        private set

    fun runDropTest() {
        if (labRunning) return
        labRunning = true
        val data = if (labUseRandom) Random.nextBytes(4096) else payload
        val size = blockSize
        val rate = dropRate
        viewModelScope.launch {
            report = withContext(Dispatchers.Default) { backend.simulate(data, size, rate) }
            labRunning = false
        }
    }
}
