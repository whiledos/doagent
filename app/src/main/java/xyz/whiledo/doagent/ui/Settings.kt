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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tune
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.whiledo.dodesign.components.DoBadge
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoCard
import xyz.whiledo.dodesign.components.DoChip
import xyz.whiledo.dodesign.components.DoDialog
import xyz.whiledo.dodesign.components.DoIcon
import xyz.whiledo.dodesign.components.DoIconButton
import xyz.whiledo.dodesign.components.DoInfoBar
import xyz.whiledo.dodesign.components.DoInfoKind
import xyz.whiledo.dodesign.components.DoListItem
import xyz.whiledo.dodesign.components.DoProgress
import xyz.whiledo.dodesign.components.DoSectionHeader
import xyz.whiledo.dodesign.components.DoSegmented
import xyz.whiledo.dodesign.components.DoSwitchRow
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTextField
import xyz.whiledo.dodesign.components.DoTone
import xyz.whiledo.dodesign.components.DoTopBar
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.BuildConfig
import xyz.whiledo.doagent.agents.AgentState
import xyz.whiledo.doagent.agents.AgentStatus
import xyz.whiledo.doagent.agents.Registry
import xyz.whiledo.doagent.core.Local
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.data.AgentConfig
import xyz.whiledo.doagent.data.DEFAULT_SHELL_PREFIX
import xyz.whiledo.doagent.data.Store
import xyz.whiledo.doagent.update.Phase
import xyz.whiledo.doagent.update.Updater

private enum class SPage { Main, Connection, Agents, Projects, Appearance, Updates, Advanced, About, Mcp, Skills, AgentsMd }

@Composable
fun SettingsScreen() {
    var page by remember { mutableStateOf(SPage.Main) }
    BackHandler(enabled = page != SPage.Main) { page = SPage.Main }
    when (page) {
        SPage.Main -> SettingsMain { page = it }
        SPage.Mcp -> McpScreen { page = SPage.Main }
        SPage.Skills -> SkillsScreen { page = SPage.Main }
        SPage.AgentsMd -> AgentsMdScreen { page = SPage.Main }
        else -> Sub(page) { page = SPage.Main }
    }
}

@Composable
private fun SettingsMain(go: (SPage) -> Unit) {
    val c = DoTheme.colors
    val s by Store.settings.collectAsState()
    Column(Modifier.fillMaxSize().background(c.background)) {
        DoTopBar("Settings", subtitle = "DoAgent ${BuildConfig.VERSION_NAME}")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            DoSectionHeader("Workspace")
            Row(s.connection) { go(SPage.Connection) }
            DoListItem("Agents", subtitle = "${Registry.all(s).size} connected, add more", icon = Icons.Outlined.AutoAwesome, onClick = { go(SPage.Agents) }, trailing = { Chev() })
            DoListItem("Projects", subtitle = "${s.workspaces.size} folders", icon = Icons.Outlined.Folder, onClick = { go(SPage.Projects) }, trailing = { Chev() })
            DoSectionHeader("Extend your agents")
            DoListItem("MCP servers", subtitle = "Tools and data sources", icon = Icons.Outlined.Hub, onClick = { go(SPage.Mcp) }, trailing = { Chev() })
            DoListItem("Skills", subtitle = "Reusable instructions", icon = Icons.Outlined.School, onClick = { go(SPage.Skills) }, trailing = { Chev() })
            DoListItem("AGENTS.md", subtitle = "Project and global rules", icon = Icons.Outlined.Description, onClick = { go(SPage.AgentsMd) }, trailing = { Chev() })
            DoSectionHeader("App")
            DoListItem("Appearance", subtitle = when (s.theme) { "light" -> "Light"; "system" -> "Follow system"; else -> "Dark" }, icon = Icons.Outlined.Palette, onClick = { go(SPage.Appearance) }, trailing = { Chev() })
            DoListItem("Updates", subtitle = if (s.autoUpdate) "Checks on launch" else "Manual", icon = Icons.Outlined.SystemUpdate, onClick = { go(SPage.Updates) }, trailing = { Chev() })
            DoListItem("Advanced", subtitle = "Shell setup, host keys", icon = Icons.Outlined.Tune, onClick = { go(SPage.Advanced) }, trailing = { Chev() })
            DoListItem("About", icon = Icons.Outlined.Info, onClick = { go(SPage.About) }, trailing = { Chev() })
        }
    }
}

@Composable
private fun Row(conn: xyz.whiledo.doagent.data.Connection, onClick: () -> Unit) {
    val st by Remote.state.collectAsState()
    DoListItem(
        "Terminal", subtitle = if (conn.preset == "local") (if (Local.installed) "Built-in terminal" else "Built-in terminal, not set up") else if (conn.configured) "${conn.user}@${conn.host}:${conn.port}" else "Not connected",
        icon = Icons.Outlined.Dns, onClick = onClick,
        trailing = {
            val local = conn.preset == "local"
            DoBadge(if (local) (if (Local.installed) "Ready" else "Set up") else when (st) { "connected" -> "Online"; "connecting" -> "Connecting"; "error" -> "Error"; else -> "Idle" },
                tone = if (local) (if (Local.installed) DoTone.Success else DoTone.Warning) else when (st) { "connected" -> DoTone.Success; "error" -> DoTone.Danger; else -> DoTone.Neutral })
            Chev()
        },
    )
}

@Composable
private fun Chev() = DoIcon(Icons.Outlined.ChevronRight, tint = DoTheme.colors.textTertiary)

@Composable
private fun Sub(page: SPage, onBack: () -> Unit) {
    val title = when (page) {
        SPage.Connection -> "Terminal"; SPage.Agents -> "Agents"; SPage.Projects -> "Projects"; SPage.Appearance -> "Appearance"
        SPage.Updates -> "Updates"; SPage.Advanced -> "Advanced"; else -> "About"
    }
    Column(Modifier.fillMaxSize().background(DoTheme.colors.background)) {
        DoTopBar(title, onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (page) {
                SPage.Connection -> RuntimeSetup(onConnected = { })
                SPage.Agents -> AgentsPage()
                SPage.Projects -> ProjectsPage()
                SPage.Appearance -> AppearancePage()
                SPage.Updates -> UpdatesPage()
                SPage.Advanced -> AdvancedPage()
                else -> AboutPage()
            }
        }
    }
}

// --------------------------------------------------------------------- agents
@Composable
private fun AgentsPage() {
    val c = DoTheme.colors
    val s by Store.settings.collectAsState()
    val states by AgentStatus.states.collectAsState()
    val scope = rememberCoroutineScope()
    var terminal by remember { mutableStateOf<Pair<String, String>?>(null) }
    var adding by remember { mutableStateOf(false) }
    var keyDialog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { AgentStatus.refreshAll() }

    DoText("Agents are CLIs on your machine. Add any other CLI agent below, built-in ones can be hidden.", style = DoTheme.type.footnote, color = c.textSecondary)
    (Registry.builtin + s.customAgents).forEach { a ->
        val st = states[a.id] ?: AgentState.Unknown
        val hidden = a.id in s.hiddenAgents
        DoCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    DoText(a.name, style = DoTheme.type.bodyStrong)
                    DoText(if (a.builtin) "Built in" else "Custom · ${a.bin}", style = DoTheme.type.footnote, color = c.textSecondary)
                }
                DoBadge(when (st) { AgentState.SignedIn -> "Signed in"; AgentState.SignedOut -> "Signed out"; AgentState.Missing -> "Not installed"; else -> "Unknown" },
                    tone = when (st) { AgentState.SignedIn -> DoTone.Success; AgentState.SignedOut -> DoTone.Warning; else -> DoTone.Neutral })
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (st == AgentState.Missing && Registry.installFor(a).isNotBlank()) DoButton("Install", { terminal = "Install ${a.name}" to Registry.installFor(a) }, compact = true)
                if (st != AgentState.Missing && a.loginCmd.isNotBlank()) DoButton("Sign in", { terminal = "Sign in to ${a.name}" to a.loginCmd }, compact = true)
                if (a.kind == "opencode") DoButton("API key", { keyDialog = true }, compact = true)
                DoButton(if (hidden) "Show" else "Hide", { Store.update { it.copy(hiddenAgents = if (hidden) it.hiddenAgents - a.id else it.hiddenAgents + a.id) } }, kind = DoButtonKind.Subtle, compact = true)
                if (!a.builtin) DoIconButton(Icons.Outlined.Delete, { Store.update { it.copy(customAgents = it.customAgents.filter { x -> x.id != a.id }) } }, size = 30.dp)
            }
        }
    }
    DoButton("Add agent", { adding = true }, Modifier.fillMaxWidth(), icon = Icons.Outlined.Add)
    terminal?.let { (t, cmd) -> TerminalSheet(t, cmd) { terminal = null; scope.launch { AgentStatus.refreshAll() } } }
    if (keyDialog) OpenCodeKeyDialog { keyDialog = false; scope.launch { AgentStatus.refresh("opencode") } }
    if (adding) AddAgentDialog { adding = false }
}

@Composable
private fun AddAgentDialog(onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var bin by remember { mutableStateOf("") }
    var run by remember { mutableStateOf("") }
    var login by remember { mutableStateOf("") }
    var install by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    DoDialog(onDismiss, "Add an agent", actions = {
        DoButton("Cancel", onDismiss, kind = DoButtonKind.Subtle, compact = true)
        DoButton("Add", {
            val id = name.trim().lowercase().filter { it.isLetterOrDigit() }.ifBlank { "agent" + System.currentTimeMillis() }
            val cfg = AgentConfig(id, name.trim(), "generic", bin.trim().ifBlank { id }, runTemplate = run.trim(), loginCmd = login.trim(), installCmd = install.trim(), statusCmd = status.trim())
            Store.update { it.copy(customAgents = it.customAgents.filter { a -> a.id != id } + cfg) }
            onDismiss()
        }, kind = DoButtonKind.Primary, compact = true, enabled = name.isNotBlank() && run.contains("{prompt}"))
    }) {
        DoText("Start from a preset or fill it in by hand.", style = DoTheme.type.footnote, color = DoTheme.colors.textSecondary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Registry.presets.take(2).forEach { p -> DoChip(p.name, { name = p.name; bin = p.bin; run = p.runTemplate; login = p.loginCmd; install = p.installCmd; status = p.statusCmd }) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Registry.presets.drop(2).forEach { p -> DoChip(p.name, { name = p.name; bin = p.bin; run = p.runTemplate; login = p.loginCmd; install = p.installCmd; status = p.statusCmd }) }
        }
        DoTextField(name, { name = it }, Modifier.fillMaxWidth(), label = "Name")
        DoTextField(bin, { bin = it.trim() }, Modifier.fillMaxWidth(), label = "Command", placeholder = "gemini", mono = true)
        DoTextField(run, { run = it }, Modifier.fillMaxWidth(), label = "Run template (must contain {prompt})", placeholder = "gemini -p {prompt}", mono = true)
        DoTextField(login, { login = it }, Modifier.fillMaxWidth(), label = "Sign-in command (optional)", mono = true)
        DoTextField(install, { install = it }, Modifier.fillMaxWidth(), label = "Install command (optional)", mono = true)
        DoTextField(status, { status = it }, Modifier.fillMaxWidth(), label = "Signed-in check, exits 0 when signed in (optional)", mono = true)
    }
}

// ------------------------------------------------------------------- projects
@Composable
private fun ProjectsPage() {
    val s by Store.settings.collectAsState()
    var picking by remember { mutableStateOf(false) }
    s.workspaces.forEach { w ->
        DoListItem(w.name, subtitle = w.path, icon = Icons.Outlined.Folder, selected = w.id == s.workspaceId,
            onClick = { Store.update { it.copy(workspaceId = w.id) } },
            trailing = { DoIconButton(Icons.Outlined.Delete, { Store.update { st -> st.copy(workspaces = st.workspaces.filter { it.id != w.id }, workspaceId = if (st.workspaceId == w.id) st.workspaces.firstOrNull { it.id != w.id }?.id else st.workspaceId) } }, size = 32.dp) })
    }
    DoButton("Add folder", { picking = true }, Modifier.fillMaxWidth(), icon = Icons.Outlined.Add)
    if (picking) FolderPicker({ picking = false }) { p ->
        val w = xyz.whiledo.doagent.data.Workspace("ws" + System.currentTimeMillis(), p.trimEnd('/').substringAfterLast('/').ifBlank { "Home" }, p)
        Store.update { it.copy(workspaces = it.workspaces + w, workspaceId = w.id) }
        picking = false
    }
}

@Composable
private fun AppearancePage() {
    val s by Store.settings.collectAsState()
    DoText("Theme", style = DoTheme.type.bodyStrong)
    DoSegmented(listOf("Dark", "Light", "System"), when (s.theme) { "light" -> 1; "system" -> 2; else -> 0 }, { Store.update { st -> st.copy(theme = listOf("dark", "light", "system")[it]) } })
    DoText("Flat Fluent layers with the #7F9DB9 accent, from the do-design library.", style = DoTheme.type.footnote, color = DoTheme.colors.textSecondary)
}

// -------------------------------------------------------------------- updates
@Composable
fun UpdatesPage() {
    val c = DoTheme.colors
    val ctx = LocalContext.current
    val s by Store.settings.collectAsState()
    val ui by Updater.ui.collectAsState()
    val offer by Updater.offer.collectAsState()
    val scope = rememberCoroutineScope()
    DoCard {
        DoText("DoAgent ${BuildConfig.VERSION_NAME}", style = DoTheme.type.subtitle)
        DoText("Build ${BuildConfig.VERSION_CODE}", style = DoTheme.type.footnote, color = c.textSecondary)
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DoButton("Check now", { scope.launch { Updater.check(manual = true) } }, loading = ui.phase == Phase.Checking, compact = true)
        }
    }
    DoSwitchRow("Check on launch", s.autoUpdate, { v -> Store.update { it.copy(autoUpdate = v) } }, subtitle = "Asks ${s.updateBase.removePrefix("https://")} for a new version")
    when (ui.phase) {
        Phase.UpToDate -> DoInfoBar(ui.message, kind = DoInfoKind.Success)
        Phase.Error -> DoInfoBar("Update problem", message = ui.message, kind = DoInfoKind.Error)
        else -> {}
    }
    offer?.let { o -> UpdateCard(o) }
    DoText("Updates download only the changed bytes (a binary patch against the APK you have installed) and verify a SHA-256 checksum before installing. If a patch can't be used, the full APK is downloaded instead.", style = DoTheme.type.footnote, color = c.textSecondary)
    @Suppress("UNUSED_EXPRESSION") ctx
}

@Composable
fun UpdateCard(o: xyz.whiledo.doagent.update.UpdateOffer) {
    val c = DoTheme.colors
    val ctx = LocalContext.current
    val ui by Updater.ui.collectAsState()
    val scope = rememberCoroutineScope()
    val busy = ui.phase == Phase.Downloading || ui.phase == Phase.Applying || ui.phase == Phase.Installing
    DoCard(color = c.layer3) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            DoText("Version ${o.manifest.versionName}", style = DoTheme.type.subtitle)
            DoBadge(if (o.patch != null) "Patch ${fmtSize(o.patch.size)}" else "Full ${fmtSize(o.manifest.apk.size)}", tone = DoTone.Accent)
        }
        if (o.manifest.notes.isNotBlank()) DoText(o.manifest.notes.take(600), style = DoTheme.type.footnote, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
        if (o.patch != null) DoText("Saves ${fmtSize((o.manifest.apk.size - o.patch.size).coerceAtLeast(0))} compared with the full APK.", style = DoTheme.type.footnote, color = c.success, modifier = Modifier.padding(top = 6.dp))
        if (busy) {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DoProgress(if (ui.phase == Phase.Downloading) ui.fraction else null)
                DoText(ui.message, style = DoTheme.type.footnote, color = c.textSecondary)
            }
        }
        DoButton(if (busy) "Working" else "Update now", {
            scope.launch {
                if (!Updater.canInstall(ctx)) { Updater.openInstallPermission(ctx); return@launch }
                val f = Updater.prepare(ctx, o) ?: return@launch
                Updater.install(ctx, f)
            }
        }, Modifier.padding(top = 12.dp).fillMaxWidth(), kind = DoButtonKind.Primary, loading = busy, enabled = !busy)
    }
}

// ------------------------------------------------------------ advanced / about
@Composable
private fun AdvancedPage() {
    val c = DoTheme.colors
    val s by Store.settings.collectAsState()
    var prefix by remember { mutableStateOf(s.shellPrefix) }
    DoText("Shell setup", style = DoTheme.type.bodyStrong)
    DoText("Runs before every command so agents installed with npm, nvm or ~/.local/bin are found.", style = DoTheme.type.footnote, color = c.textSecondary)
    DoTextField(prefix, { prefix = it }, Modifier.fillMaxWidth(), singleLine = false, minLines = 3, maxLines = 8, mono = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DoButton("Save", { Store.update { it.copy(shellPrefix = prefix) } }, kind = DoButtonKind.Primary, compact = true)
        DoButton("Reset", { prefix = DEFAULT_SHELL_PREFIX; Store.update { it.copy(shellPrefix = DEFAULT_SHELL_PREFIX) } }, compact = true)
    }
    DoText("Saved host keys", style = DoTheme.type.bodyStrong, modifier = Modifier.padding(top = 12.dp))
    DoText("The first key a host shows is remembered and later changes are refused.", style = DoTheme.type.footnote, color = c.textSecondary)
    if (s.hostKeys.isEmpty()) DoText("None yet.", color = c.textSecondary)
    s.hostKeys.forEach { (k, v) ->
        DoListItem(k, subtitle = v.take(32), trailing = { DoIconButton(Icons.Outlined.Delete, { Store.update { st -> st.copy(hostKeys = st.hostKeys - k) }; Remote.reset() }, size = 32.dp) })
    }
    DoText("Reset", style = DoTheme.type.bodyStrong, modifier = Modifier.padding(top = 12.dp))
    DoButton("Run tutorial again", { Store.update { it.copy(onboardingDone = false) } }, Modifier.fillMaxWidth())
    DoButton("Sign-in screen", { Store.update { it.copy(gateDone = false) } }, Modifier.fillMaxWidth())
}

@Composable
private fun AboutPage() {
    val c = DoTheme.colors
    val open = rememberOpenUrl()
    DoText("DoAgent", style = DoTheme.type.title)
    DoText("A flat Fluent shell over Claude Code, Codex, OpenCode and other CLI agents. It runs the real CLIs on a machine you control over SSH.", color = c.textSecondary)
    DoText("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = DoTheme.type.footnote, color = c.textTertiary)
    DoButton("Source on my Git", { open("https://git.whiledo.xyz/whileAI/DoAgent") }, Modifier.fillMaxWidth())
    Box(Modifier.padding(top = 4.dp))
}
