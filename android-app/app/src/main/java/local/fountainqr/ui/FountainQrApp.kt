package local.fountainqr.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import local.fountainqr.MainViewModel
import local.fountainqr.R

private enum class Tab(val label: String, @DrawableRes val icon: Int) {
    TX("气隙发射", R.drawable.ic_tx),
    RX("相机接收", R.drawable.ic_rx),
    LAB("丢帧实验室", R.drawable.ic_lab),
}

@Composable
fun FountainQrApp(viewModel: MainViewModel) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        topBar = { TopBar(viewModel.isNative) },
        bottomBar = {
            NavigationBar(containerColor = Panel) {
                Tab.entries.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selected == index,
                        onClick = { selected = index },
                        icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        val modifier = Modifier.padding(padding).consumeWindowInsets(padding).imePadding()
        when (Tab.entries[selected]) {
            Tab.TX -> TxScreen(viewModel, modifier)
            Tab.RX -> RxScreen(viewModel, modifier)
            Tab.LAB -> LabScreen(viewModel, modifier)
        }
    }
}

@Composable
private fun TopBar(isNative: Boolean) {
    Column(
        Modifier.fillMaxWidth().background(DeepSpace).statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "FOUNTAIN QR",
                color = LaserCyan,
                fontSize = 22.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
            )
            val color = if (isNative) DropGreen else LossAmber
            Text(
                if (isNative) "Native LT-QR" else "Demo Mode",
                color = color,
                fontSize = 12.sp,
                modifier = Modifier.border(1.dp, color, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
        Mono("LT-Code · Air-Gap", TextDim, 11)
    }
}
