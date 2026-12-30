package local.fountainqr.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import local.fountainqr.Decoded
import local.fountainqr.MainViewModel
import local.fountainqr.camera.CameraScanner
import local.fountainqr.util.Format
import kotlin.math.ceil

private const val PREVIEW_CHARS = 4000

@Composable
fun RxScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var scanning by rememberSaveable { mutableStateOf(false) }
    var cameraMessage by remember { mutableStateOf("") }
    var pasted by rememberSaveable { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scanning = granted
        cameraMessage = if (granted) "" else "未授予相机权限。可在系统设置中开启，或用下方粘贴液滴。"
    }

    fun hasCamera() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    val rx = viewModel.rx
    ScreenColumn(modifier) {
        val shape = RoundedCornerShape(14.dp)
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).background(Color.Black)
                .border(2.dp, if (scanning) LaserCyan else PanelEdge, shape),
            contentAlignment = Alignment.Center,
        ) {
            // 权限可能在后台被撤销，组合相机前再核对一次。
            if (scanning && hasCamera()) {
                KeepScreenOn()
                CameraScanner(
                    onDecoded = viewModel::onDroplets,
                    onError = { cameraMessage = it },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Mono("取景框待机 · 点击下方按钮开启", TextDim)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                cameraMessage = ""
                when {
                    scanning -> scanning = false
                    hasCamera() -> scanning = true
                    else -> permission.launch(Manifest.permission.CAMERA)
                }
            }) { Text(if (scanning) "停止扫码" else "开启相机扫码") }
            OutlinedButton(onClick = viewModel::resetReceiver) { Text("重置接收") }
        }
        if (cameraMessage.isNotEmpty()) Mono(cameraMessage, LossAmber)

        PanelCard("分块拼图") {
            val progress = rx.progress
            if (progress == null) {
                Mono("等待第一滴液滴…", TextDim)
            } else {
                Mono(
                    "已解 ${progress.solvedCount} / ${progress.blockCount} · 收到液滴 ${rx.uniqueDroplets}" +
                        " · SID ${progress.sessionId}",
                    if (progress.complete) DropGreen else TextMain,
                    13,
                )
                BlockMatrix(progress.blockCount, progress.solvedBlocks)
            }
            if (rx.message.isNotEmpty()) Mono(rx.message, LossAmber)
        }

        rx.decoded?.let { DecodedCard(viewModel, it) }

        PanelCard("手动粘贴液滴") {
            OutlinedTextField(
                value = pasted,
                onValueChange = { pasted = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("每行一条 FQ1:… 液滴") },
                minLines = 2,
                maxLines = 5,
            )
            Button(
                onClick = {
                    viewModel.onDroplets(pasted)
                    pasted = ""
                },
                enabled = pasted.isNotBlank(),
            ) { Text("喂入解码器") }
        }
    }
}

/** BT 式分块矩阵：单个 Canvas 绘制，K 上千时也不产生大量组件。 */
@Composable
private fun BlockMatrix(count: Int, solved: Set<Int>) {
    if (count <= 0) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            count <= 64 -> 8
            count <= 256 -> 16
            count <= 1024 -> 32
            else -> 48
        }
        val cell = maxWidth / columns
        val rows = ceil(count / columns.toFloat()).toInt()
        Canvas(Modifier.fillMaxWidth().height(cell * rows)) {
            val side = size.width / columns
            val gap = side * 0.12f
            for (i in 0 until count) {
                drawRoundRect(
                    color = if (i in solved) LaserCyan else PanelEdge,
                    topLeft = Offset((i % columns) * side + gap / 2, (i / columns) * side + gap / 2),
                    size = Size(side - gap, side - gap),
                    cornerRadius = CornerRadius(gap),
                )
            }
        }
    }
}

@Composable
private fun DecodedCard(viewModel: MainViewModel, decoded: Decoded) {
    val context = LocalContext.current
    val saver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) viewModel.saveDecoded(uri) { ok -> toast(context, if (ok) "已保存" else "保存失败") }
    }
    val text = decoded.text
    PanelCard("✔ 完整还原 · CRC-32 通过", DropGreen) {
        Mono(Format.bytes(decoded.bytes.size) + if (text == null) " · 二进制文件" else " · UTF-8 文本", TextDim)
        if (text != null) {
            SelectionContainer {
                Mono(text.take(PREVIEW_CHARS), DropGreen, 13)
            }
            if (text.length > PREVIEW_CHARS) Mono("（仅预览前 $PREVIEW_CHARS 字符，复制/保存为完整内容）", TextDim)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (text != null) Button(onClick = { copyText(context, text) }) { Text("复制") }
            OutlinedButton(onClick = {
                saver.launch("fountainqr_${decoded.sessionId}." + if (text == null) "bin" else "txt")
            }) { Text("保存到文件") }
        }
    }
}
