package xyz.whiledo.doagent.chat

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.whiledo.doagent.agents.AgentEvent
import xyz.whiledo.doagent.agents.LimitItem
import xyz.whiledo.doagent.agents.Limits
import xyz.whiledo.doagent.agents.Models
import xyz.whiledo.doagent.agents.Registry
import xyz.whiledo.doagent.agents.RunRequest
import xyz.whiledo.doagent.agents.adapterFor
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.data.Attachment
import xyz.whiledo.doagent.data.ChatMessage
import xyz.whiledo.doagent.data.Conversation
import xyz.whiledo.doagent.data.Denial
import xyz.whiledo.doagent.data.Store
import xyz.whiledo.doagent.data.ToolCall
import java.util.UUID

data class ChatState(val conv: Conversation, val running: Boolean = false)

/** A file picked on the phone that will be uploaded together with a request. */
data class OutgoingFile(val uri: android.net.Uri, val name: String, val mime: String, val size: Long)

object Chat {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var ctx: Context
    private val _state = MutableStateFlow(ChatState(fresh()))
    val state: StateFlow<ChatState> = _state
    private var job: Job? = null
    private var openText: String? = null
    private val allowed = linkedSetOf<String>()
    private val rawTail = ArrayDeque<String>()
    private val denials = ArrayList<Denial>()
    private var failed = false

    private fun id() = UUID.randomUUID().toString().take(12)

    private fun fresh(): Conversation {
        val s = Store.settings.value
        return Conversation(id = id(), workspaceId = s.workspaceId, agentId = s.agentId, modelId = s.modelId, mode = s.mode)
    }

    fun init(context: Context) {
        ctx = context.applicationContext
        val last = Store.settings.value.lastConversationId
        val c = last?.let { Store.loadConversation(it) }
        _state.value = ChatState(c ?: fresh())
    }

    fun newConversation() {
        if (_state.value.running) return
        allowed.clear()
        _state.value = ChatState(fresh())
    }

    fun open(convId: String) {
        if (_state.value.running) return
        Store.loadConversation(convId)?.let {
            allowed.clear()
            _state.value = ChatState(it)
            Store.update { s -> s.copy(lastConversationId = it.id, agentId = it.agentId, modelId = it.modelId) }
        }
    }

    fun delete(convId: String) {
        Store.deleteConversation(convId)
        if (_state.value.conv.id == convId) newConversation()
    }

    fun setModel(agentId: String, modelId: String) {
        Store.update { it.copy(agentId = agentId, modelId = modelId) }
        _state.update { st ->
            val sameAgent = st.conv.agentId == agentId
            st.copy(conv = st.conv.copy(agentId = agentId, modelId = modelId, sessionId = if (sameAgent) st.conv.sessionId else null,
                ctxUsed = if (sameAgent) st.conv.ctxUsed else 0, ctxWindow = Models.contextFor(agentId, modelId)))
        }
    }

    fun setMode(mode: String) {
        Store.update { it.copy(mode = mode) }
        _state.update { it.copy(conv = it.conv.copy(mode = mode)) }
    }

    fun setWorkspace(wsId: String) {
        Store.update { it.copy(workspaceId = wsId) }
        _state.update { it.copy(conv = it.conv.copy(workspaceId = wsId, sessionId = null)) }
    }

    private fun add(m: ChatMessage) = _state.update { it.copy(conv = it.conv.copy(messages = it.conv.messages + m, updated = System.currentTimeMillis())) }

    private fun editMessages(f: (List<ChatMessage>) -> List<ChatMessage>) =
        _state.update { it.copy(conv = it.conv.copy(messages = f(it.conv.messages))) }

    fun send(prompt: String, hidden: Boolean = false, files: List<OutgoingFile> = emptyList()) {
        val text = prompt.trim().ifEmpty { if (files.isEmpty()) "" else "Please look at the attached file" + (if (files.size > 1) "s." else ".") }
        if (text.isEmpty() || _state.value.running) return
        val userMsgId = id()
        val s = Store.settings.value
        val conv = _state.value.conv
        val cfg = Registry.find(conv.agentId, s)
        if (cfg == null) { add(ChatMessage(id(), "error", "Agent not found.")); return }
        val ws = s.workspaces.firstOrNull { it.id == (conv.workspaceId ?: s.workspaceId) }
        if (!hidden) {
            add(ChatMessage(userMsgId, "user", text, attachments = files.map { Attachment(it.name, "", it.mime, it.size) }))
            if (conv.messages.isEmpty()) _state.update { it.copy(conv = it.conv.copy(title = text.lineSequence().first().take(48))) }
        }
        _state.update { it.copy(running = true, conv = it.conv.copy(ctxWindow = if (it.conv.ctxWindow == 0L) Models.contextFor(conv.agentId, conv.modelId) else it.conv.ctxWindow)) }
        openText = null; failed = false; rawTail.clear(); denials.clear()
        RunService.start(ctx)
        val allowNow = allowed.toList()
        job = scope.launch {
            try {
                var agentPrompt = text
                if (files.isNotEmpty()) {
                    // upload next to the project so the agent can open the files with its normal tools
                    val dir = (ws?.path ?: "~").trimEnd('/') + "/.doagent/uploads"
                    val saved = ArrayList<Attachment>()
                    for (f in files) {
                        val unique = xyz.whiledo.doagent.ui.uniqueName(dir, f.name)
                        val p = "$dir/$unique"
                        ctx.contentResolver.openInputStream(f.uri)?.use { Remote.upload(p, it) } ?: throw xyz.whiledo.doagent.core.RemoteException("Can't read ${f.name}")
                        saved += Attachment(unique, p, f.mime, f.size)
                    }
                    editMessages { l -> l.map { if (it.id == userMsgId) it.copy(attachments = saved) else it } }
                    agentPrompt = text + "\n\nAttached files (uploaded into the project, open them with your file tools):\n" +
                        saved.joinToString("\n") { "- .doagent/uploads/${it.name} (${it.mime.ifBlank { "file" }}, ${it.size / 1024} KB)" }
                }
                val c = _state.value.conv
                val req = RunRequest(agentPrompt, ws?.path ?: "~", c.modelId, c.sessionId, c.mode, allowNow)
                val adapter = adapterFor(cfg)
                val code = Remote.stream(
                    adapter.command(cfg, req),
                    onOut = { line -> adapter.parse(line).forEach(::apply) },
                    onErr = { line -> if (line.isNotBlank()) { rawTail.addLast(line); if (rawTail.size > 12) rawTail.removeFirst() } },
                )
                if (code != 0 && !failed) {
                    val tail = rawTail.joinToString("\n").ifBlank { "Exit code $code" }
                    add(ChatMessage(id(), "error", tail))
                }
            } catch (e: CancellationException) {
                add(ChatMessage(id(), "info", "Stopped."))
            } catch (e: Exception) {
                add(ChatMessage(id(), "error", e.message ?: e.toString()))
            } finally {
                finish()
            }
        }
    }

    fun stop() { job?.cancel() }

    private fun finish() {
        openText = null
        if (denials.isNotEmpty()) {
            val list = denials.toList()
            add(ChatMessage(id(), "approval", "", denials = list))
        }
        _state.update { it.copy(running = false) }
        RunService.stop(ctx)
        val c = _state.value.conv
        Store.saveConversation(c)
        Store.update { it.copy(lastConversationId = c.id) }
        scope.launch { LimitsRepo.refresh(c.agentId, force = true) }
    }

    fun approve(msgId: String, index: Int, always: Boolean) {
        var rule: String? = null
        editMessages { list ->
            list.map { m ->
                if (m.id != msgId) m else m.copy(denials = m.denials.mapIndexed { i, d -> if (i == index) { rule = d.rule; d.copy(handled = true) } else d })
            }
        }
        val r = rule ?: return
        allowed += r
        if (!always) scope.launch { /* allowed for this run only */ }
        send("Permission granted for: $r. Please continue.", hidden = true)
        if (!always) allowed -= r
    }

    fun deny(msgId: String, index: Int) {
        editMessages { list -> list.map { m -> if (m.id != msgId) m else m.copy(denials = m.denials.mapIndexed { i, d -> if (i == index) d.copy(handled = true) else d }) } }
    }

    private fun apply(e: AgentEvent) {
        when (e) {
            is AgentEvent.Session -> _state.update { it.copy(conv = it.conv.copy(sessionId = e.id)) }
            is AgentEvent.TextDelta -> {
                val oid = openText
                if (oid == null) {
                    val m = ChatMessage(id(), "assistant", e.text); openText = m.id; add(m)
                } else editMessages { l -> l.map { if (it.id == oid) it.copy(text = it.text + e.text) else it } }
            }
            is AgentEvent.Text -> {
                val oid = openText
                if (oid == null) add(ChatMessage(id(), "assistant", e.text))
                else editMessages { l -> l.map { if (it.id == oid) it.copy(text = e.text) else it } }
                openText = null
            }
            is AgentEvent.ToolStart -> {
                openText = null
                val exists = _state.value.conv.messages.any { it.tool?.id == e.id }
                if (!exists) add(ChatMessage(id(), "tool", tool = ToolCall(e.id, e.name, e.summary, e.input)))
                else editMessages { l -> l.map { if (it.tool?.id == e.id) it.copy(tool = it.tool.copy(summary = e.summary, input = e.input)) else it } }
            }
            is AgentEvent.ToolEnd -> {
                val found = _state.value.conv.messages.any { it.tool?.id == e.id }
                val status = if (e.isError) "error" else "ok"
                if (found) editMessages { l -> l.map { if (it.tool?.id == e.id) it.copy(tool = it.tool.copy(output = e.output.take(6000), status = status)) else it } }
                else add(ChatMessage(id(), "tool", tool = ToolCall(e.id, "Tool", "", "", e.output.take(6000), status)))
            }
            is AgentEvent.Usage -> _state.update { st ->
                val c = st.conv
                st.copy(conv = c.copy(
                    ctxUsed = if (e.contextUsed > 0) e.contextUsed else c.ctxUsed,
                    ctxWindow = e.window ?: c.ctxWindow,
                    costUsd = c.costUsd + (e.costUsd ?: 0.0),
                ))
            }
            is AgentEvent.Denied -> denials += Denial(e.toolName, e.summary, e.rule)
            is AgentEvent.Failure -> { failed = true; add(ChatMessage(id(), "error", e.message)) }
            is AgentEvent.Raw -> { rawTail.addLast(e.line); if (rawTail.size > 12) rawTail.removeFirst() }
        }
    }
}

object LimitsRepo {
    private val _data = MutableStateFlow<Map<String, List<LimitItem>>>(emptyMap())
    val data: StateFlow<Map<String, List<LimitItem>>> = _data
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading
    private val stamp = HashMap<String, Long>()

    suspend fun refresh(agentId: String, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - (stamp[agentId] ?: 0) < 60_000) return
        stamp[agentId] = now
        val cfg = Registry.find(agentId) ?: return
        _loading.value = true
        val r = Limits.load(cfg)
        _data.update { it + (agentId to r) }
        _loading.value = false
    }
}
