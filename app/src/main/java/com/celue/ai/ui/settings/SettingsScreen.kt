package com.celue.ai.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.celue.ai.App
import com.celue.ai.BuildConfig
import com.celue.ai.R
import com.celue.ai.lottery.Lottery
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.GoldSegmented
import com.celue.ai.ui.kit.GoldSwitch
import com.celue.ai.ui.kit.LineIcon
import com.celue.ai.ui.kit.PageTopBar
import com.celue.ai.ui.kit.RowDivider
import com.celue.ai.ui.kit.RowGroup
import com.celue.ai.ui.kit.TopIcon
import com.celue.ai.ui.kit.lotteryLabel
import com.celue.ai.ui.theme.tk
import kotlinx.coroutines.launch

/** 设置一行（样稿 .srow）：左标题（可带小字），右边值或控件。 */
@Composable
private fun SettingRow(title: String, color: Color = tk.text, desc: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    val t = tk
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = TextStyle(fontSize = 16.sp, color = color))
            if (desc != null) Text(desc, Modifier.padding(top = 2.dp), style = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp, color = t.faint))
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

@Composable
private fun ValueText(text: String) = Text(text, style = TextStyle(fontSize = 15.sp, color = tk.dim))

/** 设置（样稿 20）。 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onLogs: () -> Unit = {}) {
    val t = tk
    val c = App.c
    val scope = rememberCoroutineScope()
    val fallback by c.settings.fallback.collectAsState()
    val autoReview by c.settings.autoReview.collectAsState()
    val lottery by c.settings.defaultLottery.collectAsState()
    val theme by c.settings.theme.collectAsState()
    var confirm by remember { mutableStateOf<Pair<String, suspend () -> Unit>?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    val cleared = stringResource(R.string.cleared)

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PageTopBar(stringResource(R.string.settings_title), left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            RowGroup {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.appearance), style = TextStyle(fontSize = 16.sp, color = t.text))
                    Spacer(Modifier.height(12.dp))
                    val modes = listOf("system", "light", "dark")
                    GoldSegmented(
                        listOf(stringResource(R.string.theme_system), stringResource(R.string.theme_light), stringResource(R.string.theme_dark)),
                        modes.indexOf(theme).coerceAtLeast(0), { c.settings.setTheme(modes[it]) }, Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            RowGroup {
                SettingRow(stringResource(R.string.default_lottery), onClick = { picking = true }) {
                    Box {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ValueText(lotteryLabel(lottery.code))
                            LineIcon(LineIcons.chevronRight, t.faint, 16.dp)
                        }
                        DropdownMenu(picking, { picking = false }, containerColor = t.pop) {
                            Lottery.entries.forEach { l ->
                                DropdownMenuItem(
                                    text = { Text(lotteryLabel(l.code), color = if (l == lottery) t.gold else t.text) },
                                    onClick = { c.settings.setDefaultLottery(l); picking = false },
                                )
                            }
                        }
                    }
                }
                RowDivider()
                SettingRow(stringResource(R.string.fallback_title), desc = stringResource(R.string.fallback_desc)) {
                    GoldSwitch(fallback) { c.settings.setFallback(it) }
                }
                RowDivider()
                SettingRow(stringResource(R.string.auto_review_title), desc = stringResource(R.string.auto_review_desc)) {
                    GoldSwitch(autoReview) { c.settings.setAutoReview(it) }
                }
            }
            Spacer(Modifier.height(14.dp))
            RowGroup {
                val clearSessions = stringResource(R.string.clear_sessions)
                val clearPredictions = stringResource(R.string.clear_predictions)
                val clearUsage = stringResource(R.string.clear_usage)
                SettingRow(clearSessions, color = t.live, onClick = {
                    confirm = clearSessions to suspend {
                        c.db.toolOutputs().deleteAll()
                        c.db.messages().deleteAll()
                        c.db.sessions().deleteAll()
                        c.settings.lastSessionId = 0
                    }
                })
                RowDivider()
                SettingRow(clearPredictions, color = t.live, onClick = {
                    confirm = clearPredictions to suspend {
                        c.db.reviews().deleteAll()
                        c.predictionStore.deleteAll()
                        for (lottery in Lottery.entries) {
                            c.workflowStore.recompute(lottery.code)
                        }
                    }
                })
                RowDivider()
                SettingRow(clearUsage, color = t.live, onClick = { confirm = clearUsage to suspend { c.db.usage().deleteAll() } })
            }
            Spacer(Modifier.height(14.dp))
            RowGroup {
                SettingRow(stringResource(R.string.logs_title), desc = stringResource(R.string.logs_entry_desc), onClick = onLogs) {
                    LineIcon(LineIcons.chevronRight, t.faint, 16.dp)
                }
            }
            Spacer(Modifier.height(14.dp))
            RowGroup {
                SettingRow(stringResource(R.string.app_version)) { ValueText(BuildConfig.VERSION_NAME) }
                RowDivider()
                SettingRow(stringResource(R.string.draw_data)) { ValueText("macaumarksix.com") }
            }
            toast?.let { Text(it, Modifier.padding(top = 12.dp, start = 4.dp), style = TextStyle(fontSize = 14.sp, color = t.dim)) }
        }
    }
    confirm?.let { (title, action) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = t.pop,
            title = { Text(stringResource(R.string.clear_confirm, title), color = t.text) },
            text = { Text(stringResource(R.string.clear_body), color = t.dim) },
            confirmButton = {
                TextButton({
                    confirm = null
                    scope.launch { action(); toast = cleared }
                }) { Text(stringResource(R.string.clear_action), color = t.live, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton({ confirm = null }) { Text(stringResource(R.string.action_cancel), color = t.dim) } },
        )
    }
}
