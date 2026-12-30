package local.fountainqr.nativebridge

/**
 * Rust 引擎 libfountainqr_core.so 的 JNI 桥接，签名与 CONTRACT.md 逐字对齐。
 * 缺库时 [isLoaded] 为 false，调用方必须改用 Demo 实现，不得调用 external 方法。
 */
object FountainQrNative {
    val isLoaded: Boolean = try {
        System.loadLibrary("fountainqr_core")
        true
    } catch (_: Throwable) {
        false
    }

    external fun startEncodeSession(data: ByteArray, blockSize: Int): String

    external fun nextDroplet(seqIndex: Int): String

    external fun renderQrMatrix(content: String): IntArray

    external fun feedDroplet(dropletText: String): String

    external fun takeDecodedBytes(): ByteArray

    external fun resetDecoder()

    external fun simulateDropTest(data: ByteArray, blockSize: Int, dropRate: Float): String
}
