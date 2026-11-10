package xyz.whiledo.doagent.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.whiledo.dodesign.components.DoBadge
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoChip
import xyz.whiledo.dodesign.components.DoDivider
import xyz.whiledo.dodesign.components.DoIcon
import xyz.whiledo.dodesign.components.DoIconButton
import xyz.whiledo.dodesign.components.DoInfoBar
import xyz.whiledo.dodesign.components.DoInfoKind
import xyz.whiledo.dodesign.components.DoListItem
import xyz.whiledo.dodesign.components.DoMeterBar
import xyz.whiledo.dodesign.components.DoRing
import xyz.whiledo.dodesign.components.DoSheet
import xyz.whiledo.dodesign.components.DoSpinner
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTextField
import xyz.whiledo.dodesign.components.DoTone
import xyz.whiledo.dodesign.components.doClickable
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.agents.AgentState
import xyz.whiledo.doagent.agents.AgentStatus
import xyz.whiledo.doagent.agents.LimitItem
import xyz.whiledo.doagent.agents.ModelOption
import xyz.whiledo.doagent.agents.Models
import xyz.whiledo.doagent.agents.Registry
import xyz.whiledo.doagent.chat.Chat
import xyz.whiledo.doagent.chat.LimitsRepo
import xyz.whiledo.doagent.data.ChatMessage
import xyz.whiledo.doagent.data.Store
import xyz.whiledo.doagent.data.ToolCall
import xyz.whiledo.doagent.data.Workspace

private val modes = listOf(
    Triple("plan", "Plan", "Read only. The agent can look but not change anything."),
    Triple("ask", "Ask first", "Edits are blocked until you approve them."),
    Triple("auto", "Auto", "File edits are allowed, other risky steps still ask."),
    Triple("full", "Full access", "No guard rails. Use only on throwaway machines."),
)

@Composable
fun ChatScreen() {
    val c = DoTheme.colors
    val st by Chat.state.collectAsState()
    val settings by Store.settings.collectAsState()
    val limits by LimitsRepo.data.collectAsState()
    val scope = rememberCoroutineScope()
    val conv = st.conv
    val agent = Registry.find(conv.agentId, settings) ?: Registry.builtin.first()
    val ws = settings.workspaces.firstOrNull { it.id == (conv.workspaceId ?: settings.workspaceId) }
    var input by remember { mutableStateOf("") }
    val pending by PendingFiles.files.collectAsState()
    val pickFiles = rememberPicker { PendingFiles.files.value = PendingFiles.files.value + it }
    var viewing by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var folderPicker by remember { mutableStateOf(false) }
    val modelName = remember(conv.modelId, conv.agentId, settings.modelCache) {
        if (conv.modelId.isBlank()) "Default" else Models.pretty(conv.modelId)
    }
    val modeLabel = modes.firstOrNull { it.first == conv.mode }?.second ?: "Ask first"
    val agentLimits = limits[conv.agentId].orEmpty()
    val lastPlanId = conv.messages.lastOrNull { it.tool?.name?.equals("todowrite", true) == true }?.id
    val workdirPath = ws?.path ?: "~"

    LaunchedEffect(conv.agentId) { LimitsRepo.refresh(conv.agentId) }

    if (viewing != null) { FileViewer(viewing!!, { viewing = null }); return }

    val listState = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    val atBottom = !listState.canScrollForward
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }.collect { (scrolling, can) -> if (scrolling) follow = !can }
    }
    val last = conv.messages.lastOrNull()
    val changesNow = if (st.running) emptyList() else changesSince(conv.messages)
    LaunchedEffect(conv.messages.size, last?.text?.length, last?.tool?.output?.length, st.running, changesNow.size) {
        if (follow && conv.messages.isNotEmpty()) listState.scrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
    }
    val copy = rememberCopy()

    Column(Modifier.fillMaxSize().background(c.background)) {
        // ---- header: avatar, name, status ----
        Column(Modifier.fillMaxWidth().background(c.background).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AgentAvatar(agent.name, 40.dp, running = st.running, dot = true)
                Column(Modifier.weight(1f).clip(DoTheme.shapes.small).doClickable(pressScale = 0.99f) { sheet = "model" }) {
                    DoText(agent.name, style = DoTheme.type.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    DoText(if (st.running) "working…" else "$modelName · $modeLabel", style = DoTheme.type.footnote, color = if (st.running) c.accent else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DoIconButton(Icons.Outlined.History, { sheet = "history" })
                DoIconButton(Icons.Outlined.NoteAdd, { Chat.newConversation() }, enabled = !st.running)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                DoChip(ws?.name ?: "Choose a folder", { sheet = "workspace" }, icon = Icons.Outlined.Folder, trailing = Icons.Outlined.ExpandMore)
                DoChip(modelName, { sheet = "model" }, icon = Icons.Outlined.AutoAwesome, trailing = Icons.Outlined.ExpandMore)
                DoChip(modeLabel, { sheet = "mode" }, icon = Icons.Outlined.Shield, trailing = Icons.Outlined.ExpandMore)
                val window = if (conv.ctxWindow > 0) conv.ctxWindow else Models.contextFor(conv.agentId, conv.modelId)
                val frac = if (window > 0) (conv.ctxUsed.toFloat() / window).coerceIn(0f, 1f) else 0f
                Row(
                    Modifier.height(30.dp).clip(DoTheme.shapes.pill).border(1.dp, c.stroke, DoTheme.shapes.pill).doClickable(pressScale = 0.98f) { sheet = "limits" }.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DoRing(frac, size = 14.dp, strokeWidth = 2.dp, color = if (frac > 0.85f) c.danger else if (frac > 0.65f) c.warning else c.accent)
                    DoText("${fmtTokens(conv.ctxUsed)}/${fmtTokens(window)}", style = DoTheme.type.footnote)
                    agentLimits.forEach { l ->
                        DoText("${l.label} ${l.usedPercent.toInt()}%", style = DoTheme.type.footnote, color = if (l.usedPercent >= 90) c.danger else if (l.usedPercent >= 70) c.warning else c.textSecondary)
                    }
                }
            }
            DoDivider()
        }

        // ---- messages ----
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (conv.messages.isEmpty()) EmptyChat(agent.name) { input = it }
            else LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(conv.messages, key = { _, m -> m.id }) { i, m ->
                    MessageView(m, conv.messages.getOrNull(i - 1), conv.messages.getOrNull(i + 1), agent.name, lastPlanId, workdirPath, copy) { viewing = it }
                }
                if (changesNow.isNotEmpty()) item("changes") { Box(Modifier.padding(start = 42.dp, top = 8.dp)) { ChangesSummary(changesNow, workdirPath) { viewing = it } } }
                if (st.running && last?.role != "assistant") item("typing") {
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AgentAvatar(agent.name, 32.dp)
                        TypingBubble()
                    }
                }
            }
            if (!atBottom && conv.messages.isNotEmpty()) Box(
                Modifier.align(Alignment.BottomEnd).padding(14.dp).size(40.dp).clip(DoTheme.shapes.pill).background(c.layer3).border(1.dp, c.strokeStrong, DoTheme.shapes.pill)
                    .doClickable(pressScale = 0.94f) { follow = true; scope.launch { listState.scrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) } },
                contentAlignment = Alignment.Center,
            ) { DoIcon(Icons.Outlined.KeyboardArrowDown, tint = c.text) }
        }

        // ---- composer: attach, pill field, round send ----
        Column(Modifier.fillMaxWidth().background(c.background)) {
            DoDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                if (pending.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pending.forEachIndexed { i, f -> PendingChip(f) { PendingFiles.files.value = PendingFiles.files.value.filterIndexed { j, _ -> j != i } } }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(44.dp).clip(DoTheme.shapes.pill).background(c.layer2).border(1.dp, c.stroke, DoTheme.shapes.pill).doClickable(enabled = ws != null && !st.running, pressScale = 0.94f) { pickFiles() }, contentAlignment = Alignment.Center) {
                        DoIcon(Icons.Outlined.AttachFile, tint = c.textSecondary)
                    }
                    DoTextField(
                        input, { input = it }, Modifier.weight(1f),
                        placeholder = if (ws == null) "Pick a folder first" else "Message ${agent.name}",
                        singleLine = false, minLines = 1, maxLines = 6,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
                    )
                    if (st.running) Box(Modifier.size(44.dp).clip(DoTheme.shapes.pill).background(c.layer4).border(1.dp, c.strokeStrong, DoTheme.shapes.pill).doClickable(pressScale = 0.94f) { Chat.stop() }, contentAlignment = Alignment.Center) {
                        DoIcon(Icons.Outlined.Stop, tint = c.text)
                    }
                    else DoIconButton(Icons.Outlined.ArrowUpward, { val t = input; val fs = pending; input = ""; PendingFiles.files.value = emptyList(); follow = true; Chat.send(t, files = fs) }, filled = true, size = 44.dp, round = true, enabled = (input.isNotBlank() || pending.isNotEmpty()) && ws != null)
                }
            }
        }
    }
    when (sheet) {
        "model" -> ModelPicker(onDismiss = { sheet = null })
        "mode" -> DoSheet({ sheet = null }, title = "How much freedom?") {
            modes.forEach { (id, label, desc) ->
                DoListItem(label, subtitle = desc, selected = conv.mode == id, onClick = { Chat.setMode(id); sheet = null })
            }
        }
        "limits" -> LimitsSheet(onDismiss = { sheet = null })
        "history" -> HistorySheet(onDismiss = { sheet = null })
        "workspace" -> DoSheet({ sheet = null }, title = "Project folder") {
            settings.workspaces.forEach { w ->
                DoListItem(w.name, subtitle = w.path, icon = Icons.Outlined.Folder, selected = w.id == ws?.id, onClick = { Chat.setWorkspace(w.id); sheet = null })
            }
            DoButton("Add folder", { folderPicker = true; sheet = null }, Modifier.fillMaxWidth(), icon = Icons.Outlined.Folder)
        }
    }
    if (folderPicker) FolderPicker(onDismiss = { folderPicker = false }) { path ->
        val w = Workspace("ws" + System.currentTimeMillis(), path.trimEnd('/').substringAfterLast('/').ifBlank { "Home" }, path)
        Store.update { it.copy(workspaces = it.workspaces + w, workspaceId = w.id) }
        Chat.setWorkspace(w.id)
        folderPicker = false
    }
}

@Composable
private fun EmptyChat(agentName: String, onPick: (String) -> Unit) {
    val c = DoTheme.colors
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        AgentAvatar(agentName, 64.dp, dot = true)
        DoText("What should we build?", style = DoTheme.type.title, modifier = Modifier.padding(top = 16.dp))
        DoText("$agentName is ready in your project folder.", color = c.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            listOf("Explain this project", "Find and fix bugs", "Write tests for the main module", "Update the README").forEach { s ->
                DoChip(s, { onPick(s) })
            }
        }
    }
}

private fun toolIcon(name: String): ImageVector = when (name.lowercase()) {
    "bash", "shell", "command" -> Icons.Outlined.Terminal
    "read" -> Icons.Outlined.Description
    "edit", "write", "multiedit", "notebookedit" -> Icons.Outlined.Edit
    "glob", "grep" -> Icons.Outlined.Search
    "webfetch", "websearch" -> Icons.Outlined.Language
    else -> Icons.Outlined.Build
}

private fun dayLabel(ts: Long): String {
    val now = java.util.Calendar.getInstance()
    val c = java.util.Calendar.getInstance().apply { timeInMillis = ts }
    fun same(a: java.util.Calendar, b: java.util.Calendar) = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
    if (same(now, c)) return "Today"
    now.add(java.util.Calendar.DAY_OF_YEAR, -1)
    if (same(now, c)) return "Yesterday"
    return java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(ts))
}

private fun sameDay(a: Long, b: Long): Boolean {
    val x = java.util.Calendar.getInstance().apply { timeInMillis = a }
    val y = java.util.Calendar.getInstance().apply { timeInMillis = b }
    return x.get(java.util.Calendar.YEAR) == y.get(java.util.Calendar.YEAR) && x.get(java.util.Calendar.DAY_OF_YEAR) == y.get(java.util.Calendar.DAY_OF_YEAR)
}

private fun clock(ts: Long): String = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ts))

@Composable
fun AgentAvatar(name: String, size: androidx.compose.ui.unit.Dp, running: Boolean = false, dot: Boolean = false) {
    val c = DoTheme.colors
    Box(Modifier.size(size)) {
        Box(Modifier.fillMaxSize().clip(DoTheme.shapes.pill).background(c.layer3).border(1.dp, c.strokeStrong, DoTheme.shapes.pill), contentAlignment = Alignment.Center) {
            DoText(name.take(1).uppercase(), style = if (size >= 36.dp) DoTheme.type.subtitle else DoTheme.type.bodyStrong)
        }
        if (dot) Box(Modifier.align(Alignment.BottomEnd).size(12.dp).clip(DoTheme.shapes.pill).background(if (running) c.accent else c.success).border(2.dp, c.background, DoTheme.shapes.pill))
    }
}

@Composable
private fun TypingBubble() {
    val c = DoTheme.colors
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "typing")
    Row(Modifier.clip(DoTheme.shapes.bubbleAgent).background(c.bubbleAgent).border(1.dp, c.stroke, DoTheme.shapes.bubbleAgent).padding(horizontal = 14.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { i ->
            val a by t.animateFloat(0.25f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(600, delayMillis = i * 160), androidx.compose.animation.core.RepeatMode.Reverse), label = "d$i")
            Box(Modifier.size(7.dp).clip(DoTheme.shapes.pill).background(c.textSecondary.copy(alpha = a)))
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MessageView(
    m: ChatMessage, prev: ChatMessage?, next: ChatMessage?, agentName: String, latestPlanId: String?, workdir: String,
    copy: (String) -> Unit, onOpenFile: (String) -> Unit,
) {
    val c = DoTheme.colors
    val indent = 42.dp
    Column(Modifier.fillMaxWidth()) {
        if (prev == null || !sameDay(prev.ts, m.ts)) Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
            DoText(dayLabel(m.ts), style = DoTheme.type.caption, color = c.textTertiary)
        }
        val startsGroup = prev == null || prev.role != m.role || !sameDay(prev.ts, m.ts)
        val endsGroup = next == null || next.role != m.role
        when (m.role) {
            "user" -> Column(Modifier.fillMaxWidth().padding(top = if (startsGroup) 8.dp else 0.dp), horizontalAlignment = Alignment.End) {
                Column(
                    Modifier.widthIn(max = 310.dp).clip(DoTheme.shapes.bubbleUser).background(c.bubbleUser)
                        .combinedClickable(onClick = {}, onLongClick = { copy(m.text) }).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DoText(m.text, color = c.onBubbleUser)
                    if (m.attachments.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        m.attachments.forEach { a ->
                            DoChip(a.name, { if (a.path.isNotBlank()) onOpenFile(a.path) }, icon = when (kindOf(a.name)) { FileKind.Image -> Icons.Outlined.Image; FileKind.Archive -> Icons.Outlined.FolderZip; else -> Icons.Outlined.AttachFile })
                        }
                    }
                }
                if (endsGroup) DoText(clock(m.ts), style = DoTheme.type.caption, color = c.textTertiary, modifier = Modifier.padding(top = 3.dp, end = 4.dp))
            }
            "assistant" -> Row(Modifier.fillMaxWidth().padding(top = if (startsGroup) 8.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                if (startsGroup) AgentAvatar(agentName, 32.dp) else Box(Modifier.size(32.dp))
                Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.Start) {
                    Box(
                        Modifier.clip(DoTheme.shapes.bubbleAgent).background(c.bubbleAgent).border(1.dp, c.stroke, DoTheme.shapes.bubbleAgent)
                            .combinedClickable(onClick = {}, onLongClick = { copy(m.text) }).padding(horizontal = 14.dp, vertical = 10.dp),
                    ) { Markdown(m.text) }
                    if (endsGroup) DoText(agentName + "  ·  " + clock(m.ts), style = DoTheme.type.caption, color = c.textTertiary, modifier = Modifier.padding(top = 3.dp, start = 4.dp))
                }
            }
            "tool" -> m.tool?.let { Box(Modifier.padding(start = indent, top = 2.dp)) { ToolMessage(it, m.id, latestPlanId, workdir, onOpenFile) } }
            "approval" -> Column(Modifier.padding(start = indent, top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                m.denials.forEachIndexed { i, d ->
                    if (!d.handled) DoInfoBar(
                        "Agent wants to use ${d.toolName}", kind = DoInfoKind.Warning,
                        body = { DoText(d.summary, style = DoTheme.type.monoSmall, maxLines = 6, overflow = TextOverflow.Ellipsis) },
                        actions = {
                            DoButton("Allow once", { Chat.approve(m.id, i, false) }, kind = DoButtonKind.Primary, compact = true)
                            DoButton("Always", { Chat.approve(m.id, i, true) }, compact = true)
                            DoButton("Deny", { Chat.deny(m.id, i) }, kind = DoButtonKind.Subtle, compact = true)
                        },
                    )
                }
            }
            "error" -> Box(Modifier.padding(start = indent, top = 4.dp)) { DoInfoBar("Something went wrong", message = m.text.take(900), kind = DoInfoKind.Error) }
            else -> Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) { DoText(m.text, style = DoTheme.type.footnote, color = c.textTertiary) }
        }
    }
}
@Composable
private fun ToolCard(t: ToolCall) {
    val c = DoTheme.colors
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(DoTheme.shapes.medium).background(c.layer2).border(1.dp, c.stroke, DoTheme.shapes.medium)) {
        Row(
            Modifier.fillMaxWidth().doClickable(pressScale = 1f) { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (t.status) {
                "running" -> DoSpinner(size = 16.dp)
                "error" -> DoIcon(Icons.Outlined.Close, tint = c.danger, size = 16.dp)
                else -> DoIcon(Icons.Outlined.Check, tint = c.success, size = 16.dp)
            }
            DoIcon(toolIcon(t.name), tint = c.textSecondary, size = 16.dp)
            DoText(t.summary.ifBlank { t.name }.lineSequence().first(), style = DoTheme.type.monoSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            DoText(t.name, style = DoTheme.type.caption, color = c.textTertiary)
        }
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().background(c.layer1).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (t.input.isNotBlank()) DoText(t.input.take(1500), style = DoTheme.type.monoSmall, color = c.textSecondary)
                if (t.output.isNotBlank()) DoText(t.output.take(4000), style = DoTheme.type.monoSmall, color = if (t.status == "error") c.danger else c.text)
                if (t.input.isBlank() && t.output.isBlank()) DoText("No output", style = DoTheme.type.footnote, color = c.textTertiary)
            }
        }
    }
}

@Composable
fun ModelPicker(onDismiss: () -> Unit) {
    val c = DoTheme.colors
    val conv = Chat.state.collectAsState().value.conv
    val settings by Store.settings.collectAsState()
    val states by AgentStatus.states.collectAsState()
    var agentId by remember { mutableStateOf(conv.agentId) }
    var models by remember { mutableStateOf<List<ModelOption>?>(null) }
    var query by remember { mutableStateOf("") }
    var custom by remember { mutableStateOf("") }
    val agents = Registry.all(settings)

    LaunchedEffect(agentId) {
        models = null
        Registry.find(agentId, settings)?.let { models = Models.load(it) }
    }
    DoSheet(onDismiss, title = "Choose a model", fullHeight = true) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            agents.forEach { a -> DoChip(a.name, { agentId = a.id }, selected = a.id == agentId) }
        }
        val st = states[agentId]
        if (st == AgentState.SignedOut) DoInfoBar("${Registry.find(agentId, settings)?.name} isn't signed in", message = "Sign in from Settings > Agents first.", kind = DoInfoKind.Warning)
        if (st == AgentState.Missing) DoInfoBar("Not installed on this machine", message = "Install it from Settings > Agents.", kind = DoInfoKind.Warning)
        val list = models
        if (list == null) Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) { DoSpinner() }
        else {
            if (list.size > 12) DoTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = "Search models", leading = Icons.Outlined.Search)
            val shown = list.filter { query.isBlank() || it.name.contains(query, true) || it.id.contains(query, true) }
            shown.groupBy { it.group }.forEach { (group, items) ->
                DoText(group, style = DoTheme.type.footnote, color = c.textSecondary, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
                items.forEach { mo ->
                    DoListItem(mo.name, subtitle = listOf(mo.hint, mo.id.takeIf { it.isNotBlank() && it != mo.name }).filterNotNull().filter { it.isNotBlank() }.joinToString("  ·  ").ifBlank { null },
                        selected = conv.agentId == mo.agentId && conv.modelId == mo.id,
                        onClick = { Chat.setModel(mo.agentId, mo.id); onDismiss() },
                        trailing = { if (mo.context > 0) DoBadge(fmtTokens(mo.context), tone = DoTone.Neutral) })
                }
            }
            DoText("Custom model id", style = DoTheme.type.footnote, color = c.textSecondary, modifier = Modifier.padding(start = 4.dp, top = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DoTextField(custom, { custom = it.trim() }, Modifier.weight(1f), placeholder = "e.g. provider/model-name", mono = true)
                DoButton("Use", { Chat.setModel(agentId, custom); onDismiss() }, kind = DoButtonKind.Primary, enabled = custom.isNotBlank())
            }
        }
    }
}

@Composable
fun LimitsSheet(onDismiss: () -> Unit) {
    val c = DoTheme.colors
    val conv = Chat.state.collectAsState().value.conv
    val limits by LimitsRepo.data.collectAsState()
    val loading by LimitsRepo.loading.collectAsState()
    val scope = rememberCoroutineScope()
    val items: List<LimitItem> = limits[conv.agentId].orEmpty()
    val window = if (conv.ctxWindow > 0) conv.ctxWindow else Models.contextFor(conv.agentId, conv.modelId)
    DoSheet(onDismiss, title = "Limits and context") {
        DoMeterBar("Context", (conv.ctxUsed.toFloat() / window * 100f).coerceIn(0f, 100f), value = "${fmtTokens(conv.ctxUsed)} of ${fmtTokens(window)}", note = "Tokens in this conversation. Start a new chat when it fills up.")
        DoDivider()
        if (items.isEmpty()) {
            DoText(if (loading) "Checking limits" else "This agent doesn't expose usage limits.", color = c.textSecondary)
        } else items.forEach { l ->
            DoMeterBar(l.label, l.usedPercent, note = l.resetsAt?.let { "Resets ${relTime(it)}" })
        }
        DoButton("Refresh", { scope.launch { LimitsRepo.refresh(conv.agentId, force = true) } }, loading = loading, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun HistorySheet(onDismiss: () -> Unit) {
    var list by remember { mutableStateOf(Store.listConversations()) }
    DoSheet(onDismiss, title = "Chats") {
        if (list.isEmpty()) DoText("No saved chats yet.", color = DoTheme.colors.textSecondary)
        list.forEach { m ->
            DoListItem(m.title, subtitle = "${Registry.find(m.agentId)?.name ?: m.agentId} · ${relTime(m.updated)}",
                onClick = { Chat.open(m.id); onDismiss() },
                trailing = { DoIconButton(Icons.Outlined.Delete, { Chat.delete(m.id); list = Store.listConversations() }, size = 32.dp) })
        }
    }
}


@Composable
private fun PendingChip(f: xyz.whiledo.doagent.chat.OutgoingFile, onRemove: () -> Unit) {
    val c = DoTheme.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val thumb by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, f.uri) {
        value = if (f.mime.startsWith("image/")) withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { ctx.contentResolver.loadThumbnail(f.uri, android.util.Size(96, 96), null) }.getOrNull()
        } else null
    }
    Row(
        Modifier.clip(DoTheme.shapes.small).background(c.layer2).border(1.dp, c.stroke, DoTheme.shapes.small).padding(start = 6.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val b = thumb
        if (b != null) androidx.compose.foundation.Image(b.asImageBitmap(), null, Modifier.size(28.dp).clip(DoTheme.shapes.small), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else DoIcon(Icons.Outlined.AttachFile, tint = c.textSecondary, size = 18.dp)
        Column(Modifier.widthIn(max = 150.dp)) {
            DoText(f.name, style = DoTheme.type.footnote, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (f.size > 0) DoText(fmtSize(f.size), style = DoTheme.type.caption, color = c.textTertiary)
        }
        DoIconButton(Icons.Outlined.Close, onRemove, size = 30.dp)
    }
}
