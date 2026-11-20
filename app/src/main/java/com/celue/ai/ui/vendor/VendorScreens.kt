package com.celue.ai.ui.vendor

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anthropic.models.messages.MessageCreateParams
import com.celue.ai.App
import com.celue.ai.BuildConfig
import com.celue.ai.DebugHooks
import com.celue.ai.R
import com.celue.ai.ai.ChatEngine
import com.celue.ai.ai.ConnResult
import com.celue.ai.ai.OpenAiHttpException
import com.celue.ai.ai.OpenAiWire
import com.celue.ai.ai.modelsUnsupported
import com.celue.ai.ai.testConnection
import com.celue.ai.data.AuthStyle
import com.celue.ai.data.Balance
import com.celue.ai.data.BalanceCache
import com.celue.ai.data.Protocol
import com.celue.ai.data.ThinkingStyle
import com.celue.ai.data.VendorConfig
import com.celue.ai.data.VendorOverride
import com.celue.ai.data.VendorUsage
import com.celue.ai.data.balanceUrl
import com.celue.ai.data.isValidBaseUrl
import com.celue.ai.ui.chat.fmtTokens
import com.celue.ai.ui.icons.LineIcons
import com.celue.ai.ui.kit.ChipAdd
import com.celue.ai.ui.kit.ChipX
import com.celue.ai.ui.kit.FieldLabel
import com.celue.ai.ui.kit.GoldButton
import com.celue.ai.ui.kit.GoldSegmented
import com.celue.ai.ui.kit.InputBox
import com.celue.ai.ui.kit.LineIcon
import com.celue.ai.ui.kit.PageTopBar
import com.celue.ai.ui.kit.SecondaryButton
import com.celue.ai.ui.kit.TopIcon
import com.celue.ai.ui.kit.TopTextButton
import com.celue.ai.ui.theme.NumberFont
import com.celue.ai.ui.theme.tk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private val OK_GREEN = Color(0xFF3DD68C)

private fun logoRes(id: String): Int? = when (id) {
    "anthropic" -> R.drawable.logo_anthropic
    "deepseek" -> R.drawable.logo_deepseek
    "kimi" -> R.drawable.logo_kimi
    "zhipu" -> R.drawable.logo_zhipu
    "minimax" -> R.drawable.logo_minimax
    "bailian" -> R.drawable.logo_bailian
    "volc" -> R.drawable.logo_volc
    "mimo" -> R.drawable.logo_mimo
    "openrouter" -> R.drawable.logo_openrouter
    "openai" -> R.drawable.logo_openai
    "gemini" -> R.drawable.logo_gemini
    "grok" -> R.drawable.logo_grok
    else -> null
}

/** 厂商 Logo 方块（样稿 .tile）：白底圆角，真实 Logo；自定义用服务器图标。 */
@Composable
fun LogoTile(id: String, size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(Color.White)
            .border(1.dp, Color(0x14101C3C), RoundedCornerShape(size * 0.3f)),
        contentAlignment = Alignment.Center,
    ) {
        val res = logoRes(id)
        if (res != null) Image(painterResource(res), null, Modifier.size(size * 0.6f))
        else LineIcon(LineIcons.server, Color(0xFF191919), size * 0.6f)
    }
}

/** 厂商的界面名：带中文的几家按系统语言换成资源里的名字，其余用品牌名。 */
@Composable
fun vendorName(v: VendorConfig): String = when (v.id) {
    "custom" -> stringResource(R.string.vendor_custom)
    "openai-compat" -> stringResource(R.string.vendor_openai_compat)
    "kimi" -> stringResource(R.string.vendor_name_kimi)
    "zhipu" -> stringResource(R.string.vendor_name_zhipu)
    "bailian" -> stringResource(R.string.vendor_name_bailian)
    "volc" -> stringResource(R.string.vendor_name_volc)
    "mimo" -> stringResource(R.string.vendor_name_mimo)
    else -> v.name
}

private fun host(url: String) = url.removePrefix("https://").removePrefix("http://").trimEnd('/')

// ───────── 厂商列表（2026-11-13 用户定的卡片式） ─────────

@Composable
fun VendorListScreen(onBack: () -> Unit, onEdit: (String) -> Unit) {
    val t = tk
    val c = App.c
    val vendors by c.settings.vendors.collectAsState()
    val chat by c.settings.chat.collectAsState()
    val today = remember { LocalDate.now().toString() }
    val totals by c.db.usage().observeByVendor().collectAsState(initial = emptyList())
    val day by c.db.usage().observeDayByVendor(today).collectAsState(initial = emptyList())
    val balances = remember { mutableStateMapOf<String, Balance?>() }
    val needBalance = remember(vendors) { vendors.filter { it.hasKey && balanceUrl(it.id, it.baseUrl) != null }.map { it.id } }
    LaunchedEffect(needBalance) {
        needBalance.forEach { id ->
            if (id !in balances) balances[id] = BalanceCache.get(c.http, c.settings.vendor(id), c.settings.apiKey(id))
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PageTopBar(stringResource(R.string.vendors_title), left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            Text(stringResource(R.string.vendors_hint), Modifier.padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 14.dp), style = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, color = t.dim))
            // 「自定义」不再出现在列表里；预设保留，已有自定义配置仍能继续用
            vendors.filter { it.id != "custom" }.forEach { v ->
                val active = v.id == chat.vendorId && v.hasKey
                VendorCard(
                    v = v,
                    active = active,
                    total = totals.firstOrNull { it.vendorId == v.id },
                    today = day.firstOrNull { it.vendorId == v.id },
                    balance = balances[v.id],
                    onClick = { onEdit(v.id) },
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

/** 每家厂商一张卡：余额、累计 Token、当天输入/输出；点卡片进设置。 */
@Composable
private fun VendorCard(
    v: VendorConfig,
    active: Boolean,
    total: VendorUsage?,
    today: VendorUsage?,
    balance: Balance?,
    onClick: () -> Unit,
) {
    val t = tk
    val hasBalanceApi = balanceUrl(v.id, v.baseUrl) != null
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(t.raise)
            .border(1.dp, if (active) t.gold.copy(alpha = 0.45f) else t.line, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoTile(v.id, 42.dp)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(vendorName(v), style = TextStyle(fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = t.text), maxLines = 1)
                Text(
                    when {
                        !v.hasKey && v.id == "custom" -> stringResource(R.string.vendor_custom_hint)
                        !v.hasKey && v.id == "openai-compat" -> stringResource(R.string.vendor_openai_compat_hint)
                        else -> host(v.baseUrl)
                    },
                    Modifier.padding(top = 1.dp), style = TextStyle(fontSize = 12.5.sp, color = t.faint), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                active -> Text(stringResource(R.string.vendor_in_use), style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = t.gold))
                v.hasKey -> Text(stringResource(R.string.vendor_configured), style = TextStyle(fontSize = 13.5.sp, color = t.dim))
            }
        }
        Box(Modifier.padding(vertical = 11.dp).fillMaxWidth().height(1.dp).background(t.line))
        Row(verticalAlignment = Alignment.Bottom) {
            // 没有余额接口的厂商不显示余额，累计 Token 占满这一行
            if (hasBalanceApi) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.vendor_balance_label), style = TextStyle(fontSize = 11.5.sp, color = t.faint), maxLines = 1)
                    Text(
                        balance?.text ?: "—", Modifier.padding(top = 1.dp),
                        style = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 24.sp, color = t.text), maxLines = 1,
                    )
                }
            }
            Column(Modifier.weight(if (hasBalanceApi) 1.15f else 1f)) {
                Text(stringResource(R.string.vendor_total_token), style = TextStyle(fontSize = 11.5.sp, color = t.faint), maxLines = 1)
                Text(
                    fmtTokens((total?.input ?: 0L) + (total?.output ?: 0L)), Modifier.padding(top = 1.dp),
                    style = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 24.sp, color = t.text), maxLines = 1,
                )
            }
        }
        Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.vendor_today), style = TextStyle(fontSize = 11.5.sp, color = t.faint))
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.drawer_in) + " " + fmtTokens(today?.input ?: 0L),
                style = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = t.text),
            )
            Spacer(Modifier.width(14.dp))
            Text(
                stringResource(R.string.drawer_out) + " " + fmtTokens(today?.output ?: 0L),
                style = TextStyle(fontFamily = NumberFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = t.text),
            )
        }
    }
}

// ───────── 厂商设置（样稿 19） ─────────

private sealed interface TestState {
    data object Running : TestState
    data class Done(val r: ConnResult) : TestState
}

/** 切协议时自动换 URL：/anthropic ↔ /v1；规则不匹配的地址保持不动（返回原串）。 */
internal fun swapProtocolUrl(baseUrl: String, next: Protocol): String {
    val u = baseUrl.trim()
    return when {
        next == Protocol.OPENAI && u.endsWith("/anthropic") -> u.removeSuffix("/anthropic") + "/v1"
        next == Protocol.ANTHROPIC && u.endsWith("/v1") -> u.removeSuffix("/v1") + "/anthropic"
        else -> baseUrl
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VendorEditScreen(id: String, onBack: () -> Unit) {
    val t = tk
    val c = App.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg = remember(id) { c.settings.vendor(id) }
    var baseUrl by remember { mutableStateOf(cfg.baseUrl) }
    var key by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var auth by remember { mutableStateOf(cfg.auth) }
    var authBefore by remember { mutableStateOf(cfg.auth) }
    var thinking by remember { mutableStateOf(cfg.thinking) }
    var protocol by remember { mutableStateOf(cfg.protocol) }
    var maxOut by remember { mutableStateOf(cfg.maxOutput.toString()) }
    val models = remember { mutableStateListOf<String>().apply { addAll(cfg.models) } }
    var adding by remember { mutableStateOf(false) }
    var newModel by remember { mutableStateOf("") }
    var test by remember { mutableStateOf<TestState?>(null) }
    var note by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var fetching by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var modelsOpen by remember { mutableStateOf(false) }
    var resetConfirm by remember { mutableStateOf(false) }

    fun currentKey() = key.trim().ifBlank { c.settings.apiKey(id).orEmpty() }
    fun currentCfg() = cfg.copy(baseUrl = baseUrl.trim(), auth = auth, protocol = protocol, models = models.toList())
    val needKey = stringResource(R.string.need_key)
    val fetchedFmt = stringResource(R.string.fetched)
    val fetchedNone = stringResource(R.string.fetched_none)
    val fetchedPreset = stringResource(R.string.fetched_preset)
    val resetDone = stringResource(R.string.reset_done)
    val savedNeedKey = stringResource(R.string.saved_need_key)
    val needBaseUrl = stringResource(R.string.need_base_url)

    fun runTest() {
        if (test == TestState.Running) return
        if (!isValidBaseUrl(baseUrl)) { note = needBaseUrl to false; return }
        val k = currentKey()
        if (k.isBlank()) { note = needKey to false; return }
        test = TestState.Running
        scope.launch {
            val now = currentCfg()
            val r = withContext(Dispatchers.IO) {
                if (now.protocol == Protocol.OPENAI) {
                    testConnection(
                        listModels = { OpenAiWire.fetchModels(c.http, now, k).size },
                        ping = { OpenAiWire.ping(c.http, now, k) },
                        unsupported = { it is OpenAiHttpException && it.status in setOf(404, 405, 501) },
                    )
                } else {
                    val cl = c.engine.client(now, k)
                    val model = models.firstOrNull() ?: cfg.models.first()
                    testConnection(
                        listModels = { cl.models().list().data().size },
                        ping = { cl.messages().create(MessageCreateParams.builder().model(model).maxTokens(1L).addUserMessage("hi").build()) },
                        unsupported = ::modelsUnsupported,
                    )
                }
            }
            test = TestState.Done(r)
        }
    }
    LaunchedEffect(Unit) {
        if (BuildConfig.TEST_HOOKS && DebugHooks.autoTestConnection.value) { DebugHooks.autoTestConnection.value = false; runTest() }
    }

    /** 切协议：连带换 URL（/anthropic ↔ /v1）和默认鉴权/思考方式；规则不匹配的地址保持不动。 */
    fun switchProtocol(next: Protocol) {
        if (next == protocol) return
        if (next == Protocol.OPENAI) {
            authBefore = auth
            if (thinking != ThinkingStyle.EFFORT && thinking != ThinkingStyle.NONE) thinking = ThinkingStyle.EFFORT
            auth = AuthStyle.BEARER
        } else {
            if (thinking == ThinkingStyle.EFFORT) thinking = if (cfg.official) ThinkingStyle.ADAPTIVE else ThinkingStyle.BUDGET
            auth = authBefore
        }
        baseUrl = swapProtocolUrl(baseUrl, next)
        protocol = next
    }

    fun fetchModels() {
        if (fetching) return
        if (!isValidBaseUrl(baseUrl)) { note = needBaseUrl to false; return }
        val k = currentKey()
        if (k.isBlank()) { note = needKey to false; return }
        fetching = true
        scope.launch {
            val now = currentCfg()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (now.protocol == Protocol.OPENAI) OpenAiWire.fetchModels(c.http, now, k)
                    else c.engine.client(now, k).models().list().data().map { it.id() }
                }
            }
            fetching = false
            result.onSuccess { ids ->
                val added = ids.filter { it !in models }
                models.addAll(added)
                modelsOpen = true
                note = (if (ids.isEmpty()) fetchedNone else String.format(fetchedFmt, ids.size, added.size)) to ids.isNotEmpty()
            }.onFailure { e ->
                // Anthropic 兼容端点不一定有 /v1/models（DeepSeek 就没有）：404/405/501 时回退到预设模型
                if (now.protocol == Protocol.ANTHROPIC && modelsUnsupported(e) && cfg.preset.models.isNotEmpty()) {
                    models.clear()
                    models.addAll(cfg.preset.models)
                    modelsOpen = true
                    note = fetchedPreset to true
                } else {
                    note = ChatEngine.describeError(e) to false
                }
            }
        }
    }

    fun resetToPreset() {
        c.settings.resetVendor(id)
        val fresh = c.settings.vendor(id)
        baseUrl = fresh.baseUrl; auth = fresh.auth; authBefore = fresh.auth; thinking = fresh.thinking; protocol = fresh.protocol; maxOut = fresh.maxOutput.toString()
        models.clear(); models.addAll(fresh.models)
        note = resetDone to true
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        PageTopBar(stringResource(R.string.vendor_settings_title), left = { TopIcon(LineIcons.chevronLeft, stringResource(R.string.cd_back), onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                LogoTile(cfg.id, 54.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(vendorName(cfg), style = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Bold, color = t.text))
                    Text(
                        stringResource(if (protocol == Protocol.OPENAI) R.string.vendor_protocol_openai else R.string.vendor_protocol_anthropic),
                        Modifier.padding(top = 2.dp), style = TextStyle(fontSize = 13.sp, color = t.dim),
                    )
                }
                if (cfg.preset.keyUrl.isNotEmpty()) {
                    Row(
                        Modifier.clip(RoundedCornerShape(10.dp)).clickable {
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cfg.preset.keyUrl))) }
                        }.padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(LineIcons.link, t.gold, 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.get_key), style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = t.gold))
                    }
                }
            }
            // 连接卡
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.vendor_cap_connect), style = TextStyle(fontSize = 12.sp, color = t.faint))
                    Spacer(Modifier.weight(1f))
                    if (cfg.hasKey || key.isNotBlank()) {
                        Text(
                            stringResource(R.string.vendor_configured),
                            Modifier.clip(RoundedCornerShape(6.dp)).background(t.gold.copy(alpha = 0.13f)).padding(horizontal = 7.dp, vertical = 2.dp),
                            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = t.gold),
                        )
                    }
                }
                FieldLabel("API Key")
                InputBox(
                    key, { key = it },
                    placeholder = stringResource(if (cfg.hasKey) R.string.key_saved_hint else R.string.key_paste_hint),
                    leading = LineIcons.keyRound, password = !showKey,
                    trailing = {
                        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = stringResource(R.string.cd_show_key)) { showKey = !showKey }, contentAlignment = Alignment.Center) {
                            LineIcon(if (showKey) LineIcons.eyeOff else LineIcons.eye, t.dim, 20.dp)
                        }
                    },
                )
                FieldLabel("Base URL")
                InputBox(
                    baseUrl, { baseUrl = it },
                    placeholder = cfg.preset.baseUrl.ifBlank { stringResource(R.string.openai_base_hint) },
                    keyboardType = KeyboardType.Uri,
                )
            }
            // 模型卡（默认收起）
            SectionCard {
                val modelsTurn by animateFloatAsState(if (modelsOpen) 180f else 0f, label = "models")
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { modelsOpen = !modelsOpen }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.field_models), style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = t.text))
                    Spacer(Modifier.weight(1f))
                    if (protocol == Protocol.OPENAI) {
                        Row(
                            Modifier.clip(RoundedCornerShape(10.dp)).clickable { fetchModels() }.padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(LineIcons.download, t.gold, 15.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(stringResource(if (fetching) R.string.fetching else R.string.fetch_models_short), style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = t.gold))
                        }
                    } else {
                        // Anthropic 兼容端点大多没有 /v1/models（DeepSeek 就没有），直接不提供入口
                        Text(stringResource(R.string.fetch_unsupported_short), style = TextStyle(fontSize = 11.5.sp, color = t.faint))
                    }
                    Spacer(Modifier.width(6.dp))
                    LineIcon(LineIcons.chevronDown, t.faint, 16.dp, Modifier.rotate(modelsTurn))
                }
                if (!modelsOpen) {
                    Text(
                        stringResource(R.string.vendor_models_summary, models.firstOrNull().orEmpty(), models.size),
                        Modifier.padding(bottom = 2.dp),
                        style = TextStyle(fontSize = 12.sp, color = t.faint), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        models.forEach { m -> ChipX(m, if (models.size > 1) ({ models.remove(m); Unit }) else null) }
                        ChipAdd(stringResource(R.string.action_add), onClick = { adding = !adding })
                    }
                    AnimatedVisibility(adding) {
                        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            InputBox(newModel, { newModel = it }, Modifier.weight(1f), placeholder = stringResource(R.string.model_id_hint))
                            TopTextButton(stringResource(R.string.action_add), enabled = newModel.isNotBlank(), onClick = {
                                val m = newModel.trim()
                                if (m !in models) models += m
                                newModel = ""; adding = false
                            })
                        }
                    }
                }
            }
            // 高级设置卡
            SectionCard {
                val turn by animateFloatAsState(if (advanced) 180f else 0f, label = "adv")
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { advanced = !advanced }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.advanced), style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = t.text))
                    Spacer(Modifier.weight(1f))
                    LineIcon(LineIcons.chevronDown, t.faint, 16.dp, Modifier.rotate(turn))
                }
                AnimatedVisibility(advanced) {
                    Column {
                        FieldLabel(stringResource(R.string.field_protocol))
                        GoldSegmented(
                            listOf("Anthropic", "OpenAI"), protocol.ordinal,
                            { i -> switchProtocol(Protocol.entries[i]) },
                            Modifier.fillMaxWidth(),
                        )
                        if (protocol == Protocol.ANTHROPIC) {
                            FieldLabel(stringResource(R.string.field_auth))
                            GoldSegmented(listOf("x-api-key", "Bearer"), auth.ordinal, { auth = AuthStyle.entries[it] }, Modifier.fillMaxWidth())
                        }
                        FieldLabel(stringResource(R.string.field_thinking))
                        val thinkingOptions = if (protocol == Protocol.OPENAI) listOf(ThinkingStyle.EFFORT, ThinkingStyle.NONE)
                        else listOf(ThinkingStyle.ADAPTIVE, ThinkingStyle.BUDGET, ThinkingStyle.NONE)
                        val thinkingLabels = thinkingOptions.map {
                            stringResource(
                                when (it) {
                                    ThinkingStyle.ADAPTIVE -> R.string.thinking_adaptive
                                    ThinkingStyle.BUDGET -> R.string.thinking_budget
                                    ThinkingStyle.EFFORT -> R.string.thinking_effort
                                    ThinkingStyle.NONE -> R.string.thinking_none
                                },
                            )
                        }
                        GoldSegmented(thinkingLabels, thinkingOptions.indexOf(thinking).coerceAtLeast(0), { thinking = thinkingOptions[it] }, Modifier.fillMaxWidth())
                        Text(
                            stringResource(
                                when (thinking) {
                                    ThinkingStyle.ADAPTIVE -> R.string.thinking_hint_adaptive
                                    ThinkingStyle.BUDGET -> R.string.thinking_hint_budget
                                    ThinkingStyle.EFFORT -> R.string.thinking_hint_effort
                                    ThinkingStyle.NONE -> R.string.thinking_hint_none
                                },
                            ),
                            Modifier.padding(top = 6.dp, start = 2.dp), style = TextStyle(fontSize = 13.sp, color = t.faint),
                        )
                        FieldLabel(stringResource(R.string.field_max_output))
                        InputBox(maxOut, { maxOut = it.filter(Char::isDigit) }, keyboardType = KeyboardType.Number)
                        // 恢复预设是危险操作：收进高级设置，点了还要确认
                        Text(
                            stringResource(R.string.reset_preset),
                            Modifier.fillMaxWidth().padding(top = 18.dp).clip(RoundedCornerShape(10.dp)).clickable { resetConfirm = true }.padding(vertical = 10.dp),
                            style = TextStyle(fontSize = 13.5.sp, color = t.live), textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            // 测试连接放在页面最下面（保存按钮上方）
            SecondaryButton(stringResource(if (test == TestState.Running) R.string.testing else R.string.test_connection), LineIcons.plugZap, onClick = { runTest() })
            TestLine(test)
            note?.let { (msg, ok) -> Text(msg, Modifier.padding(top = 6.dp, start = 2.dp), style = TextStyle(fontSize = 13.5.sp, lineHeight = 20.sp, color = if (ok) t.dim else t.live)) }
            Spacer(Modifier.height(20.dp))
        }
        Column(Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            GoldButton(stringResource(R.string.save_and_use), onClick = {
                if (!isValidBaseUrl(baseUrl)) { note = needBaseUrl to false; return@GoldButton }
                val ov = VendorOverride(
                    baseUrl = baseUrl.trim(), auth = (if (protocol == Protocol.OPENAI) AuthStyle.BEARER else auth).name,
                    thinking = thinking.name, models = models.toList(), maxOutput = maxOut.toIntOrNull()?.coerceIn(1024, 128000),
                    protocol = protocol.name,
                )
                c.settings.saveVendor(id, ov, key.trim().ifBlank { null })
                val v = c.settings.vendor(id)
                if (v.hasKey) { c.settings.setModel(id, v.models.first()); onBack() } else note = savedNeedKey to false
            })
        }
    }
    if (resetConfirm) {
        AlertDialog(
            onDismissRequest = { resetConfirm = false },
            confirmButton = {
                TextButton(onClick = { resetConfirm = false; resetToPreset() }) {
                    Text(stringResource(R.string.reset_confirm_action), style = TextStyle(color = t.live))
                }
            },
            dismissButton = {
                TextButton(onClick = { resetConfirm = false }) { Text(stringResource(R.string.action_cancel)) }
            },
            title = { Text(stringResource(R.string.reset_confirm_title)) },
            text = { Text(stringResource(R.string.reset_confirm_body)) },
        )
    }
}

/** 设置页的分组卡：浅色白底细边 / 深色卡片色，圆角 18，内边距 14×12。 */
@Composable
private fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    val t = tk
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(18.dp))
            .background(t.card).border(1.dp, t.line, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        content = content,
    )
}

/** 测试连接的结果行（样稿 .testres）。 */
@Composable
private fun TestLine(state: TestState?) {
    val t = tk
    val s = state ?: return
    Row(Modifier.padding(top = 12.dp, start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        when (s) {
            TestState.Running -> Unit
            is TestState.Done -> when (val r = s.r) {
                is ConnResult.Ok -> {
                    LineIcon(LineIcons.circleCheck, OK_GREEN, 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (r.models != null) stringResource(R.string.test_ok, r.latencyMs.toInt(), r.models) else stringResource(R.string.test_ok_ping, r.latencyMs.toInt()),
                        style = TextStyle(fontSize = 14.5.sp, lineHeight = 21.sp, color = t.text),
                    )
                }
                is ConnResult.Fail -> {
                    LineIcon(LineIcons.circleX, t.live, 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(ChatEngine.describeError(r.error), style = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, color = t.live))
                }
            }
        }
    }
}
