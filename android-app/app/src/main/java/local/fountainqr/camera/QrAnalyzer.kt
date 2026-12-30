package local.fountainqr.camera

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** 在分析线程上用 ZXing 解 Y 平面（灰度）；QR 自带定位图形，无需按传感器方向旋转。 */
class QrAnalyzer(private val onDecoded: (String) -> Unit) : ImageAnalysis.Analyzer {
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true)
    private var buffer = ByteArray(0)

    override fun analyze(image: ImageProxy) {
        try {
            val plane = image.planes[0]
            val stride = plane.rowStride
            val size = stride * image.height
            if (buffer.size != size) buffer = ByteArray(size)
            val source = plane.buffer
            source.rewind()
            // 最后一行可能不含行尾填充。
            source.get(buffer, 0, minOf(source.remaining(), size))
            val luminance = PlanarYUVLuminanceSource(
                buffer, stride, image.height, 0, 0, image.width, image.height, false,
            )
            onDecoded(reader.decode(BinaryBitmap(HybridBinarizer(luminance)), hints).text)
        } catch (_: Exception) {
            // 本帧没有可读二维码。
        } finally {
            reader.reset()
            image.close()
        }
    }
}
