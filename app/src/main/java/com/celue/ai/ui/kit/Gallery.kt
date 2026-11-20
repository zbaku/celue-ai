package com.celue.ai.ui.kit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.theme.tk
import kotlinx.coroutines.delay

/** 组件预览页（只给 debug 包的测试入口用，--es open gallery），用来和样稿逐个对照。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryScreen() {
    val t = tk
    var seg by remember { mutableIntStateOf(1) }
    var left by remember { mutableLongStateOf(2 * 3600 + 15 * 60 + 9) }
    LaunchedEffect(Unit) { while (true) { delay(1000); left-- } }
    AppBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("组件", style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = t.text))
            GlassCard {
                Text("号码球", style = TextStyle(fontSize = 13.sp, color = t.dim))
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ball(2, Wave.RED); Ball(3, Wave.BLUE); Ball(11, Wave.GREEN); Ball(48, Wave.BLUE, special = true)
                    Ball(19, Wave.RED, dim = true); BallPlaceholder()
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Ball(7, Wave.RED, size = 30.dp); Ball(30, Wave.RED, size = 30.dp, special = true); Ball(44, Wave.GREEN, size = 24.dp) }
            }
            GlassCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pill("待开奖", t.gold); Pill("中", t.live, filled = true); Pill("未中", t.faint) }
                Spacer(Modifier.height(12.dp))
                GoldSegmented(listOf("中等", "高", "超高", "最高"), seg, { seg = it })
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("下一期", style = TextStyle(fontSize = 13.sp, color = t.dim)); Spacer(Modifier.padding(6.dp)); FlipCountdown(left)
                }
                Spacer(Modifier.height(8.dp))
                FlipCountdown(42, soon = true)
            }
            GoldButton("用这个策略预测下一期", {})
            SecondaryButton("复制预测单", LineIcons.copy, {})
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipX("红波", {}); ChipX("非0头", {}); ChipAdd("添加条件", {})
            }
            GlassCard {
                val icons: List<ImageVector> = listOf(
                    LineIcons.menu, LineIcons.squarePen, LineIcons.balls, LineIcons.calculator, LineIcons.flaskConical, LineIcons.target,
                    LineIcons.notebookPen, LineIcons.history, LineIcons.scrollText, LineIcons.copy, LineIcons.check, LineIcons.sparkles,
                    LineIcons.chevronDown, LineIcons.chevronRight, LineIcons.chevronLeft, LineIcons.arrowUp, LineIcons.settings, LineIcons.cloud,
                    LineIcons.trophy, LineIcons.bookOpen, LineIcons.plugZap, LineIcons.keyRound, LineIcons.trash2, LineIcons.refreshCw,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    icons.forEach { LineIcon(it, t.text, 22.dp) }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}
