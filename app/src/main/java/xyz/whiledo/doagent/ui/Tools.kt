package xyz.whiledo.doagent.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import xyz.whiledo.dodesign.components.DoIcon
import xyz.whiledo.dodesign.components.DoSpinner
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.doClickable
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.agents.arr
import xyz.whiledo.doagent.agents.b
import xyz.whiledo.doagent.agents.obj
import xyz.whiledo.doagent.agents.parser
import xyz.whiledo.doagent.agents.s
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.data.ChatMessage
import xyz.whiledo.doagent.data.ToolCall

data class DL(val kind: Char, val text: String)

object DiffUtil {
    /** Line diff (LCS) with a safe fallback for very large inputs. */
    fun diff(old: String, new: String): List<DL> {
        val a = if (old.isEmpty()) emptyList() else old.split("\n")
        val b = if (new.isEmpty()) emptyList() else new.split("\n")
        if (a.size > 400 || b.size > 400) return a.map { DL('-', it) } + b.map { DL('+', it) }
        val n = a.size; val m = b.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        val out = ArrayList<DL>(); var i = 0; var j = 0
        while (i < n && j < m) {
            if (a[i] == b[j]) { out += DL(' ', a[i]); i++; j++ }
            else if (dp[i + 1][j] >= dp[i][j + 1]) { out += DL('-', a[i]); i++ }
            else { out += DL('+', b[j]); j++ }
        }
        while (i < n) { out += DL('-', a[i]); i++ }
        while (j < m) { out += DL('+', b[j]); j++ }
        return out
    }

    /** Keeps changed lines plus two lines of context, with a gap marker between hunks. */
    fun trim(lines: List<DL>, context: Int = 2): List<DL> {
        if (lines.none { it.kind != ' ' }) return lines.take(6)
        val keep = BooleanArray(lines.size)
        lines.forEachIndexed { i, l -> if (l.kind != ' ') for (k in maxOf(0, i - context)..minOf(lines.lastIndex, i + context)) keep[k] = true }
        val out = ArrayList<DL>(); var gap = false
        lines.forEachIndexed { i, l -> if (keep[i]) { if (gap && out.isNotEmpty()) out += DL('.', "…"); gap = false; out += l } else gap = true }
        return out
    }
}

data class ToolInfo(
    val title: String,
    val detail: String?,
    val icon: ImageVector,
    val diff: List<DL>? = null,
    val added: Int = 0,
    val removed: Int = 0,
    val files: List<String> = emptyList(),
    val path: String? = null,
)

private fun parseInput(t: ToolCall): JsonObject? = runCatching { parser.parseToJsonElement(t.input).jsonObject }.getOrNull()

private fun short(p: String?): String? = p?.let { if (it.length > 46) "…" + it.takeLast(45) else it }

private fun countLines(s: String) = if (s.isBlank()) 0 else s.trimEnd('\n').count { it == '\n' } + 1

fun describe(t: ToolCall): ToolInfo {
    val o = parseInput(t)
    fun s(vararg k: String) = k.firstNotNullOfOrNull { o?.s(it) }
    val path = s("file_path", "filePath", "path")
    return when (t.name.lowercase()) {
        "edit" -> {
            val changes = o?.get("changes").arr()
            if (changes != null) {
                val files = changes.mapNotNull { it.obj()?.s("path") }
                ToolInfo("Edited ${files.size} file" + if (files.size == 1) "" else "s", files.firstOrNull()?.let { short(it) }, Icons.Outlined.Edit, files = files)
            } else {
                val d = DiffUtil.diff(s("old_string", "oldString").orEmpty(), s("new_string", "newString").orEmpty())
                ToolInfo("Edited", short(path), Icons.Outlined.Edit, DiffUtil.trim(d), d.count { it.kind == '+' }, d.count { it.kind == '-' }, path = path)
            }
        }
        "multiedit" -> {
            val all = ArrayList<DL>()
            o?.get("edits").arr()?.forEach { e ->
                val eo = e.obj() ?: return@forEach
                if (all.isNotEmpty()) all += DL('.', "…")
                all += DiffUtil.trim(DiffUtil.diff(eo.s("old_string") ?: eo.s("oldString").orEmpty(), eo.s("new_string") ?: eo.s("newString").orEmpty()))
            }
            ToolInfo("Edited", short(path), Icons.Outlined.Edit, all, all.count { it.kind == '+' }, all.count { it.kind == '-' }, path = path)
        }
        "write" -> {
            val content = s("content").orEmpty()
            val lines = content.split("\n").dropLastWhile { it.isEmpty() }
            ToolInfo("Wrote", short(path), Icons.Outlined.NoteAdd, lines.take(40).map { DL('+', it) } + if (lines.size > 40) listOf(DL('.', "… ${lines.size - 40} more lines")) else emptyList(), lines.size, 0, path = path)
        }
        "read" -> ToolInfo("Read", short(path), Icons.Outlined.Description, path = path)
        "bash", "shell", "command" -> ToolInfo("Ran", s("command", "cmd") ?: t.summary, Icons.Outlined.Terminal)
        "glob", "grep" -> ToolInfo("Searched", s("pattern", "query") ?: t.summary, Icons.Outlined.Search)
        "webfetch" -> ToolInfo("Fetched", short(s("url")), Icons.Outlined.Language)
        "websearch" -> ToolInfo("Searched the web", s("query"), Icons.Outlined.Language)
        "task" -> ToolInfo("Subagent", s("description") ?: t.summary, Icons.Outlined.Build)
        else -> ToolInfo(t.name, t.summary.lineSequence().firstOrNull(), Icons.Outlined.Build)
    }
}

data class FileChange(val path: String, val added: Int, val removed: Int)

/** Files edited since the last user message, with line counts (like the summary Claude Code prints). */
fun changesSince(messages: List<ChatMessage>): List<FileChange> {
    val start = messages.indexOfLast { it.role == "user" }.coerceAtLeast(0)
    val map = LinkedHashMap<String, IntArray>()
    messages.drop(start).forEach { m ->
        val t = m.tool ?: return@forEach
        if (t.status == "error") return@forEach
        val n = t.name.lowercase()
        if (n != "edit" && n != "multiedit" && n != "write") return@forEach
        val i = describe(t)
        if (i.files.isNotEmpty()) i.files.forEach { map.getOrPut(it) { IntArray(2) } }
        else i.path?.let { p -> map.getOrPut(p) { IntArray(2) }.also { it[0] += i.added; it[1] += i.removed } }
    }
    return map.map { (p, v) -> FileChange(p, v[0], v[1]) }
}

@Composable
private fun DiffView(lines: List<DL>) {
    val c = DoTheme.colors
    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).background(c.layer1)) {
        lines.take(160).forEach { l ->
            val bg = when (l.kind) { '+' -> c.successSubtle; '-' -> c.dangerSubtle; else -> Color.Transparent }
            val fg = when (l.kind) { '+' -> c.success; '-' -> c.danger; '.' -> c.textTertiary; else -> c.textSecondary }
            Row(Modifier.background(bg).padding(horizontal = 8.dp)) {
                DoText(if (l.kind == '.') " " else l.kind.toString(), style = DoTheme.type.monoSmall, color = fg, modifier = Modifier.padding(end = 8.dp))
                DoText(l.text.ifEmpty { " " }, style = DoTheme.type.monoSmall, color = if (l.kind == ' ' || l.kind == '.') c.textSecondary else c.text, softWrap = false)
            }
        }
        if (lines.size > 160) DoText("… ${lines.size - 160} more lines", style = DoTheme.type.caption, color = c.textTertiary, modifier = Modifier.padding(8.dp))
    }
}

@Composable
private fun StatusIcon(status: String) {
    val c = DoTheme.colors
    when (status) {
        "running" -> DoSpinner(size = 16.dp)
        "error" -> DoIcon(Icons.Outlined.Close, tint = c.danger, size = 16.dp)
        else -> DoIcon(Icons.Outlined.Check, tint = c.success, size = 16.dp)
    }
}

private fun resolve(path: String, workdir: String) =
    if (path.startsWith("/") || path.startsWith("~")) path else workdir.trimEnd('/') + "/" + path

@Composable
private fun ImageThumb(path: String, onOpen: (String) -> Unit) {
    val bmp by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) { runCatching { decode(Remote.readBytes(path, 12_000_000), 900) }.getOrNull() }
    }
    val b = bmp
    if (b != null) Image(
        b.asImageBitmap(), null,
        Modifier.fillMaxWidth().height(190.dp).background(Color.Black).doClickable(pressScale = 1f) { onOpen(path) },
        contentScale = ContentScale.Fit,
    )
}

@Composable
fun ToolMessage(t: ToolCall, msgId: String, latestPlanId: String?, workdir: String, onOpenFile: (String) -> Unit) {
    when (t.name.lowercase()) {
        "todowrite" -> PlanCard(t, collapsed = msgId != latestPlanId)
        "exitplanmode" -> PlanTextCard(t)
        else -> GenericTool(t, workdir, onOpenFile)
    }
}

@Composable
private fun GenericTool(t: ToolCall, workdir: String, onOpenFile: (String) -> Unit) {
    val c = DoTheme.colors
    val info = remember(t.input, t.name, t.summary) { describe(t) }
    val isImage = t.name.equals("read", true) && info.path != null && kindOf(info.path) == FileKind.Image
    val hasDiff = !info.diff.isNullOrEmpty()
    var open by remember(t.id) { mutableStateOf(hasDiff && (info.diff?.size ?: 0) <= 40) }
    val readLines = if (t.name.equals("read", true) && t.status == "ok" && t.output.isNotBlank() && !isImage) countLines(t.output) else 0
    val matches = if ((t.name.equals("grep", true) || t.name.equals("glob", true)) && t.status == "ok" && t.output.isNotBlank()) countLines(t.output) else 0
    Column(Modifier.fillMaxWidth().clip(DoTheme.shapes.medium).background(c.layer2).border(1.dp, c.stroke, DoTheme.shapes.medium)) {
        Row(
            Modifier.fillMaxWidth().doClickable(pressScale = 1f) { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusIcon(t.status)
            DoIcon(info.icon, tint = c.textSecondary, size = 16.dp)
            Column(Modifier.weight(1f)) {
                DoText(info.title, style = DoTheme.type.bodyStrong)
                info.detail?.let { DoText(it.lineSequence().first(), style = DoTheme.type.monoSmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (info.added > 0) DoText("+${info.added}", style = DoTheme.type.monoSmall, color = c.success)
            if (info.removed > 0) DoText("−${info.removed}", style = DoTheme.type.monoSmall, color = c.danger)
            if (readLines > 0) DoText("$readLines lines", style = DoTheme.type.caption, color = c.textTertiary)
            if (matches > 0) DoText("$matches results", style = DoTheme.type.caption, color = c.textTertiary)
            DoIcon(Icons.Outlined.ExpandMore, tint = c.textTertiary, size = 16.dp)
        }
        if (isImage && t.status != "error") ImageThumb(resolve(info.path!!, workdir), onOpenFile)
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth()) {
                if (hasDiff) DiffView(info.diff!!)
                else if (info.files.isNotEmpty()) Column(Modifier.fillMaxWidth().background(c.layer1).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    info.files.forEach { f -> DoText(f, style = DoTheme.type.monoSmall, modifier = Modifier.doClickable(pressScale = 1f) { onOpenFile(resolve(f, workdir)) }) }
                }
                else Column(Modifier.fillMaxWidth().background(c.layer1).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val cmd = info.detail
                    if (t.name.lowercase() in setOf("bash", "shell", "command") && cmd != null) DoText("$ $cmd", style = DoTheme.type.monoSmall, color = c.accent)
                    if (t.output.isNotBlank() && !isImage) DoText(t.output.take(4000), style = DoTheme.type.monoSmall, color = if (t.status == "error") c.danger else c.text)
                    else if (t.output.isBlank() && t.status != "running" && !isImage) DoText("No output", style = DoTheme.type.footnote, color = c.textTertiary)
                }
            }
        }
    }
}

private data class Todo(val text: String, val active: String?, val state: String)

private fun parseTodos(t: ToolCall): List<Todo> {
    val o = parseInput(t) ?: return emptyList()
    return o["todos"].arr()?.mapNotNull { e ->
        val to = e.obj() ?: return@mapNotNull null
        val text = to.s("content") ?: to.s("text") ?: return@mapNotNull null
        val state = to.s("status") ?: if (to.b("completed") == true) "completed" else "pending"
        Todo(text, to.s("activeForm"), state)
    }.orEmpty()
}

@Composable
private fun PlanCard(t: ToolCall, collapsed: Boolean) {
    val c = DoTheme.colors
    val todos = remember(t.input) { parseTodos(t) }
    val done = todos.count { it.state == "completed" }
    if (collapsed) {
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DoIcon(Icons.Outlined.Checklist, tint = c.textTertiary, size = 14.dp)
            DoText("Plan updated, $done of ${todos.size} done", style = DoTheme.type.caption, color = c.textTertiary)
        }
        return
    }
    Column(Modifier.fillMaxWidth().clip(DoTheme.shapes.medium).background(c.layer2).border(1.dp, c.stroke, DoTheme.shapes.medium).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DoIcon(Icons.Outlined.Checklist, tint = c.accent, size = 18.dp)
            DoText("Plan", style = DoTheme.type.bodyStrong, modifier = Modifier.weight(1f))
            DoText("$done / ${todos.size}", style = DoTheme.type.footnote, color = c.textSecondary)
        }
        xyz.whiledo.dodesign.components.DoProgress(if (todos.isEmpty()) 0f else done.toFloat() / todos.size)
        todos.forEach { td ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 2.dp).size(16.dp), contentAlignment = Alignment.Center) {
                    when (td.state) {
                        "completed" -> DoIcon(Icons.Outlined.Check, tint = c.success, size = 16.dp)
                        "in_progress" -> DoSpinner(size = 14.dp)
                        else -> Box(Modifier.size(12.dp).border(1.5.dp, c.strokeStrong, DoTheme.shapes.small))
                    }
                }
                DoText(
                    if (td.state == "in_progress") (td.active ?: td.text) else td.text,
                    style = if (td.state == "in_progress") DoTheme.type.bodyStrong else DoTheme.type.body,
                    color = if (td.state == "completed") c.textTertiary else c.text,
                    modifier = Modifier.weight(1f),
                )
                if (td.state == "completed") Unit
            }
        }
    }
}

@Composable
private fun PlanTextCard(t: ToolCall) {
    val c = DoTheme.colors
    val plan = remember(t.input) { parseInput(t)?.s("plan").orEmpty() }
    Column(Modifier.fillMaxWidth().clip(DoTheme.shapes.medium).background(c.layer2).border(1.dp, c.accent.copy(alpha = 0.5f), DoTheme.shapes.medium).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DoIcon(Icons.Outlined.Checklist, tint = c.accent, size = 18.dp)
            DoText("Proposed plan", style = DoTheme.type.bodyStrong)
        }
        if (plan.isNotBlank()) Markdown(plan) else DoText("The agent didn't include plan text.", color = c.textSecondary)
    }
}

/** "3 files changed +42 −7", tap a file to open it. */
@Composable
fun ChangesSummary(changes: List<FileChange>, workdir: String, onOpenFile: (String) -> Unit) {
    val c = DoTheme.colors
    val add = changes.sumOf { it.added }; val rem = changes.sumOf { it.removed }
    Column(Modifier.fillMaxWidth().clip(DoTheme.shapes.medium).background(c.layer2).border(1.dp, c.stroke, DoTheme.shapes.medium)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DoIcon(Icons.Outlined.Edit, tint = c.accent, size = 18.dp)
            DoText("${changes.size} file" + (if (changes.size == 1) "" else "s") + " changed", style = DoTheme.type.bodyStrong, modifier = Modifier.weight(1f))
            if (add > 0) DoText("+$add", style = DoTheme.type.monoSmall, color = c.success)
            if (rem > 0) DoText("−$rem", style = DoTheme.type.monoSmall, color = c.danger)
        }
        changes.forEach { ch ->
            Row(
                Modifier.fillMaxWidth().background(c.layer1).doClickable(pressScale = 1f) { onOpenFile(resolve(ch.path, workdir)) }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DoText(ch.path.substringAfterLast('/'), style = DoTheme.type.monoSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                if (ch.added > 0) DoText("+${ch.added}", style = DoTheme.type.monoSmall, color = c.success)
                if (ch.removed > 0) DoText("−${ch.removed}", style = DoTheme.type.monoSmall, color = c.danger)
            }
        }
    }
    @Suppress("UNUSED_EXPRESSION") TextDecoration.None
}
