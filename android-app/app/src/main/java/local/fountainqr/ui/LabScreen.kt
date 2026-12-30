package local.fountainqr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import local.fountainqr.MainViewModel
import local.fountainqr.engine.DropReport
import kotlin.math.roundToInt

@Composable
fun LabScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    ScreenColumn(modifier) {
        PanelCard("丢帧压力仿真", LossAmber) {
            Mono("模拟摄像头漏扫：随机丢弃液滴，看需要多少帧才能无损还原。", TextDim)
            Mono("丢帧率 ${(viewModel.dropRate * 100).roundToInt()}%", LossAmber, 18)
            Slider(
                value = viewModel.dropRate,
                onValueChange = { viewModel.dropRate = it },
                valueRange = 0f..0.6f,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !viewModel.labUseRandom,
                    onClick = { viewModel.labUseRandom = false },
                    label = { Text("当前发射内容") },
                )
                FilterChip(
                    selected = viewModel.labUseRandom,
                    onClick = { viewModel.labUseRandom = true },
                    label = { Text("4KB 随机数据") },
                )
            }
            Button(
                onClick = viewModel::runDropTest,
                enabled = !viewModel.labRunning,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (viewModel.labRunning) "仿真中…" else "一键运行丢帧测试") }
        }
        viewModel.report?.let { ReportCard(it) }
    }
}

@Composable
private fun ReportCard(report: DropReport) {
    val good = report.ok && report.crcMatched
    val accent = if (good) DropGreen else LossAmber
    PanelCard(if (good) "✔ CRC-32 校验通过" else "✘ 未通过", accent) {
        if (report.error.isNotEmpty()) Mono(report.error, LossAmber)
        if (report.sentDroplets <= 0) return@PanelCard
        Mono("源块数 K        ${report.blockCount}")
        Mono("发射总帧        ${report.sentDroplets}")
        Mono("模拟丢弃帧      ${report.droppedDroplets}", LossAmber)
        Mono("实收帧          ${report.receivedDroplets}", DropGreen)
        Mono("冗余开销        ${"%.1f".format(report.overheadPct)} %")
        Mono("耗时            ${"%.2f".format(report.elapsedMs)} ms", LaserCyan)
        LossBar(report.receivedDroplets, report.droppedDroplets)
    }
}

/** 实收（绿）/ 丢弃（琥珀）比例条。 */
@Composable
private fun LossBar(received: Int, dropped: Int) {
    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50))) {
        Segment(received, DropGreen)
        Segment(dropped, LossAmber)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Segment(weight: Int, color: Color) {
    if (weight > 0) Box(Modifier.weight(weight.toFloat()).fillMaxHeight().background(color))
}
