package xyz.whiledo.doagent.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.School
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import xyz.whiledo.dodesign.components.DoBadge
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoCard
import xyz.whiledo.dodesign.components.DoChip
import xyz.whiledo.dodesign.components.DoDialog
import xyz.whiledo.dodesign.components.DoIconButton
import xyz.whiledo.dodesign.components.DoInfoBar
import xyz.whiledo.dodesign.components.DoInfoKind
import xyz.whiledo.dodesign.components.DoListItem
import xyz.whiledo.dodesign.components.DoMenu
import xyz.whiledo.dodesign.components.DoMenuItem
import xyz.whiledo.dodesign.components.DoSegmented
import xyz.whiledo.dodesign.components.DoSpinner
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTextField
import xyz.whiledo.dodesign.components.DoTone
import xyz.whiledo.dodesign.components.DoTopBar
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.agents.Registry
import xyz.whiledo.doagent.agents.parser
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.core.shQuote
import xyz.whiledo.doagent.data.AgentConfig
import xyz.whiledo.doagent.data.Store

/** The three agents that understand MCP, Skills and AGENTS.md natively. */
private val kinds get() = Registry.builtin

@Composable
private fun AgentPicker(selected: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        kinds.forEach { a -> DoChip(a.name, { onSelect(a.id) }, selected = a.id == selected) }
    }
}

@Composable
private fun SubScreen(title: String, onBack: () -> Unit, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}, content: @Composable () -> Unit) {
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().background(DoTheme.colors.background)) {
        DoTopBar(title, onBack = onBack, actions = actions)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

// ------------------------------------------------------------------------ MCP
private data class McpServer(val name: String, val detail: String, val status: String?)

private val mcpPresets = listOf(
    Triple("filesystem", "npx -y @modelcontextprotocol/server-filesystem ~/", false),
    Triple("fetch", "uvx mcp-server-fetch", false),
    Triple("context7", "npx -y @upstash/context7-mcp", false),
    Triple("playwright", "npx -y @playwright/mcp@latest", false),
    Triple("sequential-thinking", "npx -y @modelcontextprotocol/server-sequential-thinking", false),
)

private suspend fun listMcp(a: AgentConfig): List<McpServer> = when (a.kind) {
    "claude" -> {
        val r = Remote.exec("claude mcp list 2>&1", 60000)
        Regex("^(\\S+?):\\s+(.*?)\\s+-\\s+(.*)$").let { re ->
            r.out.lines().mapNotNull { re.find(it.trim())?.let { m -> McpServer(m.groupValues[1], m.groupValues[2], m.groupValues[3]) } }
        }
    }
    "codex" -> {
        val txt = Remote.readText("~/.codex/config.toml").orEmpty()
        val out = ArrayList<McpServer>()
        var name: String? = null
        val body = StringBuilder()
        fun flush() { name?.let { out += McpServer(it, body.toString().trim().ifBlank { "configured" }, null) }; body.setLength(0) }
        txt.lines().forEach { l ->
            val h = Regex("^\\[mcp_servers\\.\"?([^\\].\"]+)\"?\\]\\s*$").find(l.trim())
            if (h != null) { flush(); name = h.groupValues[1] }
            else if (l.trim().startsWith("[")) { flush(); name = null }
            else if (name != null && Regex("^(command|args|url)\\s*=").containsMatchIn(l.trim())) body.append(l.trim().substringAfter('=').trim().trim('"')).append(' ')
        }
        flush(); out
    }
    else -> {
        val txt = Remote.readText("~/.config/opencode/opencode.json").orEmpty().ifBlank { "{}" }
        val mcp = (runCatching { parser.parseToJsonElement(txt).jsonObject }.getOrNull()?.get("mcp") as? JsonObject).orEmpty()
        mcp.map { (k, v) ->
            val o = v as? JsonObject
            val cmd = (o?.get("command") as? JsonArray)?.joinToString(" ") { (it as? JsonPrimitive)?.content ?: "" }
            McpServer(k, cmd ?: (o?.get("url") as? JsonPrimitive)?.content ?: "configured", if ((o?.get("enabled") as? JsonPrimitive)?.content == "false") "disabled" else null)
        }
    }
}

private suspend fun addMcp(a: AgentConfig, name: String, remote: Boolean, target: String) {
    when (a.kind) {
        "claude" -> {
            val cmd = if (remote) "claude mcp add --scope user --transport http ${shQuote(name)} ${shQuote(target)}" else "claude mcp add --scope user ${shQuote(name)} -- $target"
            val r = Remote.exec(cmd, 60000); if (!r.ok) error(r.err.ifBlank { r.out })
        }
        "codex" -> {
            val cmd = if (remote) "codex mcp add ${shQuote(name)} --url ${shQuote(target)}" else "codex mcp add ${shQuote(name)} -- $target"
            val r = Remote.exec(cmd, 60000); if (!r.ok) error(r.err.ifBlank { r.out })
        }
        else -> {
            val path = "~/.config/opencode/opencode.json"
            val cur = runCatching { parser.parseToJsonElement(Remote.readText(path).orEmpty().ifBlank { "{}" }).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
            val mcp = (cur["mcp"] as? JsonObject) ?: JsonObject(emptyMap())
            val entry = if (remote) JsonObject(mapOf("type" to JsonPrimitive("remote"), "url" to JsonPrimitive(target), "enabled" to JsonPrimitive(true)))
            else JsonObject(mapOf("type" to JsonPrimitive("local"), "command" to JsonArray(target.trim().split(Regex("\\s+")).map { JsonPrimitive(it) }), "enabled" to JsonPrimitive(true)))
            val schema = if (cur.containsKey("\$schema")) emptyMap() else mapOf("\$schema" to JsonPrimitive("https://opencode.ai/config.json"))
            Remote.writeText(path, JsonObject(schema + cur + ("mcp" to JsonObject(mcp + (name to entry)))).toString())
        }
    }
}

private suspend fun removeMcp(a: AgentConfig, name: String) {
    when (a.kind) {
        "claude" -> Remote.exec("claude mcp remove ${shQuote(name)}", 60000)
        "codex" -> Remote.exec("codex mcp remove ${shQuote(name)}", 60000)
        else -> {
            val path = "~/.config/opencode/opencode.json"
            val cur = runCatching { parser.parseToJsonElement(Remote.readText(path).orEmpty().ifBlank { "{}" }).jsonObject }.getOrNull() ?: return
            val mcp = (cur["mcp"] as? JsonObject) ?: return
            Remote.writeText(path, JsonObject(cur + ("mcp" to JsonObject(mcp - name))).toString())
        }
    }
}

@Composable
fun McpScreen(onBack: () -> Unit) {
    val c = DoTheme.colors
    val scope = rememberCoroutineScope()
    var agentId by remember { mutableStateOf("claude") }
    val agent = kinds.first { it.id == agentId }
    var servers by remember { mutableStateOf<List<McpServer>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(agentId, reload) {
        servers = null; error = null
        runCatching { listMcp(agent) }.onSuccess { servers = it }.onFailure { error = it.message; servers = emptyList() }
    }
    SubScreen("MCP servers", onBack, actions = {
        DoIconButton(Icons.Outlined.Refresh, { reload++ })
        DoIconButton(Icons.Outlined.Add, { adding = true }, tint = c.accent)
    }) {
        AgentPicker(agentId) { agentId = it }
        DoText("Model Context Protocol servers give ${agent.name} extra tools. Changes apply to the next run.", style = DoTheme.type.footnote, color = c.textSecondary)
        error?.let { DoInfoBar("Couldn't list servers", message = it, kind = DoInfoKind.Error) }
        val list = servers
        if (list == null) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { DoSpinner() }
        else if (list.isEmpty() && error == null) DoText("No MCP servers yet. Tap + to add one.", color = c.textSecondary)
        list?.forEach { s ->
            Box {
                DoListItem(s.name, subtitle = s.detail, icon = Icons.Outlined.Hub,
                    trailing = {
                        s.status?.let { DoBadge(it.take(14), tone = if ("✓" in it || "onnected" in it) DoTone.Success else DoTone.Neutral) }
                        DoIconButton(Icons.Outlined.MoreVert, { menuFor = s.name }, size = 32.dp)
                    })
                DoMenu(menuFor == s.name, { menuFor = null }) {
                    DoMenuItem("Remove", { menuFor = null; scope.launch { runCatching { removeMcp(agent, s.name) }; reload++ } }, Icons.Outlined.Delete, danger = true)
                }
            }
        }
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var remote by remember { mutableIntStateOf(0) }
        var target by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }
        DoDialog({ adding = false }, "Add MCP server to ${agent.name}", actions = {
            DoButton("Cancel", { adding = false }, kind = DoButtonKind.Subtle, compact = true)
            DoButton("Add", {
                scope.launch {
                    busy = true; err = null
                    runCatching { addMcp(agent, name.trim(), remote == 1, target.trim()) }.onSuccess { adding = false; reload++ }.onFailure { err = it.message }
                    busy = false
                }
            }, kind = DoButtonKind.Primary, compact = true, loading = busy, enabled = name.isNotBlank() && target.isNotBlank())
        }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                mcpPresets.take(3).forEach { (n, cmd, _) -> DoChip(n, { name = n; target = cmd; remote = 0 }) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                mcpPresets.drop(3).forEach { (n, cmd, _) -> DoChip(n, { name = n; target = cmd; remote = 0 }) }
            }
            DoTextField(name, { name = it.filter { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' } }, Modifier.fillMaxWidth(), label = "Name")
            DoSegmented(listOf("Local command", "Remote URL"), remote, { remote = it })
            DoTextField(target, { target = it }, Modifier.fillMaxWidth(), label = if (remote == 0) "Command" else "URL", mono = true,
                placeholder = if (remote == 0) "npx -y some-mcp-server" else "https://example.com/mcp", singleLine = false, maxLines = 4)
            err?.let { DoText(it, color = c.danger, style = DoTheme.type.footnote) }
        }
    }
}

// --------------------------------------------------------------------- Skills
private data class SkillInfo(val dir: String, val name: String, val description: String)

private fun skillRoots(kind: String, project: String?): List<Pair<String, String>> = when (kind) {
    "claude" -> listOf("User" to "~/.claude/skills") + listOfNotNull(project?.let { "Project" to "${it.trimEnd('/')}/.claude/skills" })
    "codex" -> listOf("User" to "~/.codex/skills")
    else -> listOf("User" to "~/.config/opencode/skill") + listOfNotNull(project?.let { "Project" to "${it.trimEnd('/')}/.opencode/skill" })
}

private suspend fun listSkills(root: String): List<SkillInfo> {
    val dir = Remote.pathArg(root)
    val r = Remote.exec("for f in $dir/*/SKILL.md; do [ -f \"\$f\" ] || continue; printf '%s\\t%s\\n' \"\$f\" \"\$(grep -m1 '^description:' \"\$f\" | cut -c14-)\"; done", 30000)
    return r.out.lines().filter { it.contains('\t') }.map {
        val (f, d) = it.split('\t', limit = 2)
        SkillInfo(f.substringBeforeLast('/'), f.substringBeforeLast('/').substringAfterLast('/'), d.trim())
    }
}

@Composable
fun SkillsScreen(onBack: () -> Unit) {
    val c = DoTheme.colors
    val scope = rememberCoroutineScope()
    val settings by Store.settings.collectAsState()
    val ws = settings.workspaces.firstOrNull { it.id == settings.workspaceId }
    var agentId by remember { mutableStateOf("claude") }
    var scopeIdx by remember { mutableIntStateOf(0) }
    val roots = skillRoots(agentId, ws?.path)
    val root = roots.getOrNull(scopeIdx)?.second ?: roots.first().second
    var skills by remember { mutableStateOf<List<SkillInfo>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    if (editing != null) { FileEditor(editing!!, { editing = null; reload++ }); return }
    LaunchedEffect(agentId, scopeIdx, reload, ws?.id) { skills = null; skills = runCatching { listSkills(root) }.getOrDefault(emptyList()) }

    SubScreen("Skills", onBack, actions = { DoIconButton(Icons.Outlined.Add, { adding = true }, tint = c.accent) }) {
        AgentPicker(agentId) { agentId = it; scopeIdx = 0 }
        if (roots.size > 1) DoSegmented(roots.map { it.first }, scopeIdx, { scopeIdx = it })
        DoText(root, style = DoTheme.type.monoSmall, color = c.textSecondary)
        note?.let { DoInfoBar(it, kind = DoInfoKind.Success, onClose = { note = null }) }
        val list = skills
        if (list == null) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { DoSpinner() }
        else if (list.isEmpty()) DoText("No skills here yet. Tap + to create one.", color = c.textSecondary)
        list?.forEach { s ->
            Box {
                DoListItem(s.name, subtitle = s.description.ifBlank { null }, icon = Icons.Outlined.School, onClick = { editing = s.dir + "/SKILL.md" },
                    trailing = { DoIconButton(Icons.Outlined.MoreVert, { menuFor = s.dir }, size = 32.dp) })
                DoMenu(menuFor == s.dir, { menuFor = null }) {
                    kinds.filter { it.id != agentId }.forEach { other ->
                        val dest = skillRoots(other.id, null).first().second
                        DoMenuItem("Copy to ${other.name}", {
                            menuFor = null
                            scope.launch {
                                Remote.exec("mkdir -p ${Remote.pathArg(dest)} && cp -r ${Remote.pathArg(s.dir)} ${Remote.pathArg(dest)}/")
                                note = "Copied ${s.name} to ${other.name}"
                            }
                        }, Icons.Outlined.ContentCopy)
                    }
                    DoMenuItem("Delete", { menuFor = null; scope.launch { Remote.remove(s.dir); reload++ } }, Icons.Outlined.Delete, danger = true)
                }
            }
        }
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        DoDialog({ adding = false }, "New skill", actions = {
            DoButton("Cancel", { adding = false }, kind = DoButtonKind.Subtle, compact = true)
            DoButton("Create", {
                val n = name.trim()
                val path = "${root.trimEnd('/')}/$n/SKILL.md"
                scope.launch {
                    Remote.writeText(path, "---\nname: $n\ndescription: ${desc.trim()}\n---\n\n# $n\n\nDescribe when to use this skill and the steps to follow.\n")
                    adding = false; editing = path
                }
            }, kind = DoButtonKind.Primary, compact = true, enabled = name.isNotBlank() && desc.isNotBlank())
        }) {
            DoTextField(name, { name = it.lowercase().filter { ch -> ch.isLetterOrDigit() || ch == '-' } }, Modifier.fillMaxWidth(), label = "Name", placeholder = "release-notes")
            DoTextField(desc, { desc = it.replace("\n", " ") }, Modifier.fillMaxWidth(), label = "When should the agent use it?", placeholder = "Use when writing release notes", singleLine = false, maxLines = 3)
        }
    }
}

// ------------------------------------------------------------------ AGENTS.md
private val agentsTemplate = """# AGENTS.md

## Project overview
What this project does, in two or three sentences.

## Commands
- Install: `...`
- Run: `...`
- Test: `...`

## Code style
- Follow the existing patterns in the codebase.
- Keep changes small and focused.

## Boundaries
- Never commit secrets.
- Ask before deleting files or changing the build setup.
"""

@Composable
fun AgentsMdScreen(onBack: () -> Unit) {
    val c = DoTheme.colors
    val scope = rememberCoroutineScope()
    val settings by Store.settings.collectAsState()
    val ws = settings.workspaces.firstOrNull { it.id == settings.workspaceId }
    val base = ws?.path?.trimEnd('/') ?: "~"
    val files = listOf(
        Triple("$base/AGENTS.md", "Project AGENTS.md", "Read by Codex, OpenCode and most other agents"),
        Triple("$base/CLAUDE.md", "Project CLAUDE.md", "Read by Claude Code"),
        Triple("~/.claude/CLAUDE.md", "Claude Code, global", "Applies to every project"),
        Triple("~/.codex/AGENTS.md", "Codex, global", "Applies to every project"),
        Triple("~/.config/opencode/AGENTS.md", "OpenCode, global", "Applies to every project"),
    )
    var exists by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var editing by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    if (editing != null) {
        FileEditor(editing!!, { editing = null; reload++ }, template = if (editing!!.endsWith("/AGENTS.md") && editing == files[0].first) agentsTemplate else null)
        return
    }
    LaunchedEffect(reload, ws?.id) { exists = files.associate { it.first to runCatching { Remote.exists(it.first) }.getOrDefault(false) } }
    SubScreen("AGENTS.md", onBack) {
        DoText("Instruction files agents read at the start of every run. Project: ${ws?.name ?: "no folder"}.", style = DoTheme.type.footnote, color = c.textSecondary)
        files.forEach { (path, title, sub) ->
            DoListItem(title, subtitle = "$sub\n$path", icon = Icons.Outlined.Description, onClick = { editing = path },
                trailing = { DoBadge(if (exists[path] == true) "Exists" else "New", tone = if (exists[path] == true) DoTone.Success else DoTone.Neutral) })
        }
        if (exists[files[0].first] == true && exists[files[1].first] == false) {
            DoInfoBar("Share AGENTS.md with Claude Code", message = "Claude Code reads CLAUDE.md. Create one that simply imports AGENTS.md so every agent follows the same rules.",
                actions = { DoButton("Create CLAUDE.md", { scope.launch { Remote.writeText(files[1].first, "@AGENTS.md\n"); reload++ } }, kind = DoButtonKind.Primary, compact = true) })
        }
    }
}

@Suppress("unused")
private val keep = Icons.Outlined.Extension
