package local.fountainqr.engine

import local.fountainqr.nativebridge.FountainQrNative

/** 全部方法为同步调用，必须在后台线程执行。 */
interface FountainBackend {
    val isNative: Boolean

    /** 本引擎液滴前缀。 */
    val dropletPrefix: String

    fun startEncode(data: ByteArray, blockSize: Int): SessionInfo
    fun nextDroplet(seqIndex: Int): String

    /** 格式见 CONTRACT.md：[0]=边长 N，其后 N*N 个 0/1；失败返回空数组。 */
    fun renderQr(content: String): IntArray
    fun feed(dropletText: String): DecodeProgress
    fun takeDecoded(): ByteArray
    fun resetDecoder()
    fun simulate(data: ByteArray, blockSize: Int, dropRate: Float): DropReport
}

private class NativeBackend : FountainBackend {
    override val isNative = true
    override val dropletPrefix = "FQ1"

    // runCatching 同时兜住 .so 符号缺失（UnsatisfiedLinkError）。
    override fun startEncode(data: ByteArray, blockSize: Int) = runCatching {
        EngineJson.session(FountainQrNative.startEncodeSession(data, blockSize))
    }.getOrElse { SessionInfo(ok = false, error = it.javaClass.simpleName) }

    override fun nextDroplet(seqIndex: Int) =
        runCatching { FountainQrNative.nextDroplet(seqIndex) }.getOrDefault("")

    override fun renderQr(content: String) =
        runCatching { FountainQrNative.renderQrMatrix(content) }.getOrElse { IntArray(0) }

    override fun feed(dropletText: String) = runCatching {
        EngineJson.progress(FountainQrNative.feedDroplet(dropletText))
    }.getOrElse { DecodeProgress(ok = false, error = it.javaClass.simpleName) }

    override fun takeDecoded() =
        runCatching { FountainQrNative.takeDecodedBytes() }.getOrElse { ByteArray(0) }

    override fun resetDecoder() {
        runCatching { FountainQrNative.resetDecoder() }
    }

    override fun simulate(data: ByteArray, blockSize: Int, dropRate: Float) = runCatching {
        EngineJson.drop(FountainQrNative.simulateDropTest(data, blockSize, dropRate))
    }.getOrElse { DropReport(ok = false, error = it.javaClass.simpleName) }
}

fun createBackend(): FountainBackend =
    if (FountainQrNative.isLoaded) NativeBackend() else DemoBackend()
