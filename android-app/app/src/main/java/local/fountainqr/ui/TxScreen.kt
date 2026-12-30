package local.fountainqr.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import local.fountainqr.MainViewModel
import local.fountainqr.util.Format
import kotlin.math.roundToInt

private const val QUIET_ZONE = 4

@Composable
fun TxScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.importFile(uri)
    }
    KeepScreenOn()

    // 仅在本页可见且应用处于前台时轮播。
    LaunchedEffect(lifecycleOwner, viewModel.playing, viewModel.fps) {
        if (!viewModel.playing) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val period = 1000L / viewModel.fps
            var wait = period
            while (true) {
                delay(wait)
                val start = SystemClock.elapsedRealtime()
                viewModel.emitNextFrame()
                // 扣掉生成耗时，使实际帧率贴近设定值。
                wait = (period - (SystemClock.elapsedRealtime() - start)).coerceAtLeast(0L)
            }
        }
    }

    ScreenColumn(modifier) {
        QrView(viewModel.frame?.matrix)

        val session = viewModel.session
        val frame = viewModel.frame
        if (session != null && frame != null) {
            Mono(Format.frameLine(frame.seq, viewModel.fps, session.blockCount, session.crc32Hex), DropGreen, 13)
            Mono(
                "SID ${session.sessionId} · ${viewModel.sourceLabel} · ${Format.bytes(session.totalBytes)}",
                TextDim,
            )
        }
        if (viewModel.txError.isNotEmpty()) Mono(viewModel.txError, LossAmber)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.playing = !viewModel.playing }) {
                Text(if (viewModel.playing) "暂停" else "播放")
            }
            OutlinedButton(onClick = { picker.launch("*/*") }) { Text("导入文件") }
            OutlinedButton(onClick = {
                scope.launch {
                    val text = viewModel.sampleDroplets()
                    if (text == null) toast(context, "块数过多，请直接用相机扫描") else copyText(context, text)
                }
            }) { Text("复制液滴") }
        }

        PanelCard("发射参数") {
            Mono("帧率 ${viewModel.fps} FPS")
            Slider(
                value = viewModel.fps.toFloat(),
                onValueChange = { viewModel.fps = it.roundToInt() },
                valueRange = 2f..12f,
                steps = 9,
            )
            // 拖动中只预览数值，松手后才重开会话。
            var size by remember { mutableFloatStateOf(viewModel.blockSize.toFloat()) }
            Mono("块大小 ${size.roundToInt()} 字节（越小越好扫，帧数越多）")
            Slider(
                value = size,
                onValueChange = { size = it },
                onValueChangeFinished = {
                    val next = size.roundToInt()
                    if (next != viewModel.blockSize) {
                        viewModel.blockSize = next
                        viewModel.restartSession()
                    }
                },
                valueRange = 64f..180f,
            )
        }

        PanelCard("编辑文本") {
            OutlinedTextField(
                value = viewModel.draft,
                onValueChange = { viewModel.draft = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 4,
                maxLines = 10,
            )
            Button(onClick = viewModel::sendDraft, modifier = Modifier.fillMaxWidth()) { Text("发射这段文本") }
        }
    }
}

/** 纯白底 + 纯黑模块 + 4 模块静音区；按整数像素放大，避免模块边缘发虚。 */
@Composable
private fun QrView(matrix: IntArray?) {
    val image = remember(matrix) {
        matrix?.let { m ->
            val n = m[0]
            val total = n + QUIET_ZONE * 2
            val pixels = IntArray(total * total) { android.graphics.Color.WHITE }
            for (y in 0 until n) for (x in 0 until n) {
                if (m[1 + y * n + x] == 1) {
                    pixels[(y + QUIET_ZONE) * total + x + QUIET_ZONE] = android.graphics.Color.BLACK
                }
            }
            Bitmap.createBitmap(pixels, total, total, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(6.dp)).background(Color.White)
            .semantics { contentDescription = "动态二维码" },
        contentAlignment = Alignment.Center,
    ) {
        if (image == null) {
            CircularProgressIndicator(color = Color.Black)
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val cell = (size.minDimension / image.width).toInt().coerceAtLeast(1)
                val side = cell * image.width
                drawImage(
                    image = image,
                    dstOffset = IntOffset((size.width.toInt() - side) / 2, (size.height.toInt() - side) / 2),
                    dstSize = IntSize(side, side),
                    filterQuality = FilterQuality.None,
                )
            }
        }
    }
}

@Composable
fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
