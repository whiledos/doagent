package xyz.whiledo.doagent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoNavBar
import xyz.whiledo.dodesign.components.DoNavItem
import xyz.whiledo.dodesign.components.DoSheet
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTopBar
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.agents.AgentStatus
import xyz.whiledo.doagent.core.PtySession
import xyz.whiledo.doagent.data.Store
import xyz.whiledo.doagent.data.Workspace
import xyz.whiledo.doagent.update.Updater

@Composable
fun DoAgentRoot() {
    val settings by Store.settings.collectAsState()
    val dark = when (settings.theme) { "light" -> false; "system" -> isSystemInDarkTheme(); else -> true }
    DoTheme(dark = dark) {
        Box(Modifier.fillMaxSize().background(DoTheme.colors.background)) {
            when {
                !settings.onboardingDone -> Tutorial { Store.update { it.copy(onboardingDone = true) } }
                !settings.gateDone -> Gate { }
                else -> MainShell()
            }
        }
    }
}

private object ShellHolder {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    var session by mutableStateOf<PtySession?>(null)
    fun start() {
        session?.close()
        val s = PtySession(null)
        session = s
        scope.launch { s.run() }
    }
}

@Composable
private fun MainShell() {
    val c = DoTheme.colors
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val settings by Store.settings.collectAsState()
    val offer by Updater.offer.collectAsState()
    var showOffer by remember { mutableStateOf(true) }
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(Unit) {
        if (Store.settings.value.workspaces.isEmpty()) {
            val w = Workspace("home", "Home", "~")
            Store.update { it.copy(workspaces = listOf(w), workspaceId = w.id) }
        }
        AgentStatus.refreshAll()
        val known = AgentStatus.states.value
        if (known.isNotEmpty() && known.values.none { it == xyz.whiledo.doagent.agents.AgentState.Unknown } && !AgentStatus.anySignedIn() && Store.settings.value.connection.configured) {
            // every agent signed out: go back to the mandatory sign-in step
            Store.update { it.copy(gateDone = false) }
            return@LaunchedEffect
        }
        if (Store.settings.value.autoUpdate) Updater.check()
    }

    Column(Modifier.fillMaxSize().background(c.background).imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> ChatScreen()
                1 -> FilesScreen()
                2 -> TerminalScreen()
                else -> SettingsScreen()
            }
        }
        if (!imeOpen) DoNavBar(
            listOf(DoNavItem("Agent", Icons.Outlined.Chat), DoNavItem("Files", Icons.Outlined.Folder), DoNavItem("Terminal", Icons.Outlined.Terminal), DoNavItem("Settings", Icons.Outlined.Settings)),
            tab, { tab = it },
        )
    }

    val shared by SharedInbox.files.collectAsState()
    if (shared.isNotEmpty()) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val scope = rememberCoroutineScope()
        val ws = settings.workspaces.firstOrNull { it.id == settings.workspaceId }
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf<String?>(null) }
        DoSheet(onDismiss = { SharedInbox.files.value = emptyList() }, title = if (shared.size == 1) "1 file received" else "${shared.size} files received") {
            shared.forEach { f -> DoText(f.name + if (f.size > 0) "  ·  " + fmtSize(f.size) else "", style = DoTheme.type.footnote, color = c.textSecondary, maxLines = 1) }
            err?.let { DoText(it, color = c.danger, style = DoTheme.type.footnote) }
            DoButton("Attach to my next message", {
                PendingFiles.files.value = PendingFiles.files.value + shared
                SharedInbox.files.value = emptyList(); tab = 0
            }, Modifier.fillMaxWidth(), kind = DoButtonKind.Primary)
            DoButton("Import into ${ws?.name ?: "home"}/imports", {
                scope.launch {
                    busy = true; err = null
                    runCatching { importFiles(ctx, shared, (ws?.path ?: "~").trimEnd('/') + "/imports") }
                        .onSuccess { SharedInbox.files.value = emptyList(); tab = 1 }.onFailure { err = it.message }
                    busy = false
                }
            }, Modifier.fillMaxWidth(), loading = busy)
            DoButton("Dismiss", { SharedInbox.files.value = emptyList() }, Modifier.fillMaxWidth(), kind = DoButtonKind.Subtle)
        }
    }

    val o = offer
    if (o != null && showOffer && settings.autoUpdate && !Updater.dismissedThisSession) {
        DoSheet(onDismiss = { showOffer = false; Updater.dismissedThisSession = true }, title = "Update available") {
            UpdateCard(o)
            DoButton("Later", { showOffer = false; Updater.dismissedThisSession = true }, Modifier.fillMaxWidth(), kind = DoButtonKind.Subtle)
        }
    }
}

@Composable
private fun TerminalScreen() {
    val c = DoTheme.colors
    val session = ShellHolder.session
    val alive = session?.alive?.collectAsState()?.value ?: false
    LaunchedEffect(Unit) { if (ShellHolder.session == null) ShellHolder.start() }
    Column(Modifier.fillMaxSize().background(c.background)) {
        DoTopBar("Terminal", subtitle = "Shell on your machine", actions = {
            if (!alive) DoButton("Start", { ShellHolder.start() }, kind = DoButtonKind.Primary, compact = true, modifier = Modifier.padding(end = 8.dp))
            else DoButton("Restart", { ShellHolder.start() }, compact = true, modifier = Modifier.padding(end = 8.dp))
        })
        if (session != null) TerminalPane(session, Modifier.fillMaxSize().padding(10.dp))
    }
}

