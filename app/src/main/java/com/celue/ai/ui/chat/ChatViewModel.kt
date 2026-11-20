package com.celue.ai.ui.chat

import com.celue.ai.i18n.Lang
import com.celue.ai.i18n.Msg
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.celue.ai.App
import com.celue.ai.ai.ChatEngine
import com.celue.ai.ai.RunConfig
import com.celue.ai.ai.TurnAssembler
import com.celue.ai.ai.TurnStatus
import com.celue.ai.ai.UiNotice
import com.celue.ai.ai.UiTurn
import com.celue.ai.ai.NoticeKind
import com.celue.ai.data.SessionEntity
import com.celue.ai.data.ThinkingLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChatViewModel : ViewModel() {
    private val c = App.c

    val prefs = c.settings.chat
    val vendors = c.settings.vendors
    val sessions = c.db.sessions().observeAll()

    /** 0 = 还没落库的新会话。 */
    var sessionId by mutableLongStateOf(0L)
        private set
    var title by mutableStateOf(Msg.t(Lang.ui(), "ui.new_session"))
        private set
    val turns = mutableStateListOf<UiTurn>()
    var streaming by mutableStateOf(false)
        private set
    var draft by mutableStateOf("")
    var showModelSheet by mutableStateOf(false)
    /** 每次切换会话 +1，界面据此重置滚动等。 */
    var epoch by mutableLongStateOf(0L)
        private set

    private var job: Job? = null
    private var loadJob: Job? = null
    private var lastTurnId = 0L

    private fun nextTurnId(): Long {
        val id = maxOf(System.currentTimeMillis(), lastTurnId + 1)
        lastTurnId = id
        return id
    }

    init {
        loadJob = viewModelScope.launch {
            val last = c.settings.lastSessionId
            val s = if (last > 0) c.db.sessions().get(last) else null
            if (s != null) load(s)
        }
    }

    private suspend fun load(s: SessionEntity) {
        val msgs = withContext(Dispatchers.IO) { c.db.messages().forSession(s.id) }
        val assembled = withContext(Dispatchers.Default) { TurnAssembler.assemble(msgs, c.tools) }
        turns.clear()
        turns.addAll(assembled)
        lastTurnId = maxOf(lastTurnId, assembled.maxOfOrNull { it.id } ?: 0L)
        sessionId = s.id
        title = s.title
        epoch++
        c.settings.lastSessionId = s.id
    }

    fun openSession(id: Long) {
        if (id == sessionId) return
        stop()
        loadJob?.cancel()
        loadJob = viewModelScope.launch { c.db.sessions().get(id)?.let { load(it) } }
    }

    fun newSession() {
        stop()
        loadJob?.cancel()
        turns.clear()
        sessionId = 0
        title = Msg.t(Lang.ui(), "ui.new_session")
        draft = ""
        epoch++
        c.settings.lastSessionId = 0
    }

    fun renameSession(id: Long, name: String) = viewModelScope.launch {
        c.db.sessions().rename(id, name)
        if (id == sessionId) title = name
    }

    fun deleteSession(id: Long) = viewModelScope.launch {
        if (id == sessionId) newSession()
        c.db.toolOutputs().deleteForSession(id)
        c.db.messages().deleteForSession(id)
        c.db.sessions().delete(id)
    }

    fun selectModel(vendorId: String, model: String) = c.settings.setModel(vendorId, model)
    fun selectLevel(level: ThinkingLevel) = c.settings.setLevel(level)

    /** 当前配置能不能发：厂商要有 Key。返回缺什么。 */
    fun missingKey(): String? {
        val p = prefs.value
        return if (c.settings.apiKey(p.vendorId).isNullOrBlank()) p.vendorId else null
    }

    private fun runConfig(): RunConfig? {
        val p = prefs.value
        val key = c.settings.apiKey(p.vendorId) ?: return null
        return RunConfig(c.settings.vendor(p.vendorId), key, p.model, p.level, c.settings.fallback.value)
    }

    fun send(text: String = draft) {
        val content = text.trim().take(ChatEngine.MAX_USER_TEXT_LEN)
        if (content.isEmpty() || streaming) return
        val cfg = runConfig()
        draft = ""
        val turn = UiTurn(nextTurnId(), content, System.currentTimeMillis())
        turn.model = prefs.value.model
        turns += turn
        if (cfg == null) {
            turn.blocks += UiNotice("${turn.id}-nokey", Msg.t(Lang.ui(), "ui.no_key", c.settings.vendor(prefs.value.vendorId).name), NoticeKind.ERROR)
            turn.status = TurnStatus.ERROR
            return
        }
        launchTurn(turn, content, cfg)
    }

    /** 在已有历史上重试最后一个回合（出错后）。 */
    fun retry(turn: UiTurn) {
        if (streaming) return
        val cfg = runConfig() ?: return
        val idx = turns.indexOf(turn)
        if (idx < 0) return
        // 重试：保留原回合，新开一个续接回合（历史只追加）
        val again = UiTurn(nextTurnId(), "", System.currentTimeMillis())
        again.model = cfg.model
        turns += again
        launchTurn(again, null, cfg)
    }

    private fun launchTurn(turn: UiTurn, userText: String?, cfg: RunConfig) {
        streaming = true
        turn.status = TurnStatus.STREAMING
        job = viewModelScope.launch {
            try {
                val sid = ensureSession(userText ?: Msg.t(Lang.ui(), "ui.continue"))
                c.engine.runTurn(sid, turn, userText, cfg)
            } finally {
                streaming = false
            }
        }
    }

    private suspend fun ensureSession(firstText: String): Long {
        if (sessionId > 0) return sessionId
        val now = System.currentTimeMillis()
        val t = firstText.lineSequence().first().take(20).ifBlank { Msg.t(Lang.ui(), "ui.new_session") }
        val id = withContext(Dispatchers.IO) { c.db.sessions().insert(SessionEntity(title = t, createdAt = now, updatedAt = now)) }
        sessionId = id
        title = t
        c.settings.lastSessionId = id
        return id
    }

    fun stop() {
        if (!streaming) return
        c.engine.stop()
        job?.cancel()
    }

    override fun onCleared() {
        stop()
    }
}
