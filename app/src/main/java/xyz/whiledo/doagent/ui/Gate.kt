package xyz.whiledo.doagent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.whiledo.dodesign.components.DoBadge
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoCard
import xyz.whiledo.dodesign.components.DoDialog
import xyz.whiledo.dodesign.components.DoChip
import xyz.whiledo.dodesign.components.DoInfoBar
import xyz.whiledo.dodesign.components.DoInfoKind
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTextField
import xyz.whiledo.dodesign.components.DoTone
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.agents.AgentState
import xyz.whiledo.doagent.agents.AgentStatus
import xyz.whiledo.doagent.agents.Registry
import xyz.whiledo.doagent.core.Local
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.data.AgentConfig
import xyz.whiledo.doagent.data.Store

/** Mandatory step after the tutorial: connect a machine, then sign in to at least one agent. */
@Composable
fun Gate(onDone: () -> Unit) {
    val c = DoTheme.colors
    val settings by Store.settings.collectAsState()
    val states by AgentStatus.states.collectAsState()
    val busy by AgentStatus.busy.collectAsState()
    val scope = rememberCoroutineScope()
    var connected by remember { mutableStateOf(false) }
    var editConn by remember { mutableStateOf(if (Local.active) !Local.installed else !settings.connection.configured) }
    var terminal by remember { mutableStateOf<Pair<String, String>?>(null) }
    var keyFor by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (Local.active && !Local.installed) return@LaunchedEffect
        if (settings.connection.configured) {
            runCatching { Remote.exec("true", 15000) }.onSuccess { connected = it.ok; if (it.ok) AgentStatus.refreshAll() }
        }
    }
    val signedIn = states.values.any { it == AgentState.SignedIn }

    Column(Modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            DoText("Set up your agents", style = DoTheme.type.title)
            DoText("DoAgent drives real CLI agents in a terminal that lives inside the app. Set it up, then sign in to at least one agent.", color = c.textSecondary)

            DoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    DoText("1  Terminal", style = DoTheme.type.bodyStrong)
                    if (connected) DoBadge("Connected", tone = DoTone.Success)
                }
                if (connected && !editConn) {
                    DoText(if (Local.active) "Built-in terminal (Alpine Linux)" else "${settings.connection.user}@${settings.connection.host}:${settings.connection.port}", style = DoTheme.type.monoSmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DoButton("Change", { editConn = true }, kind = DoButtonKind.Subtle, compact = true)
                        if (Local.active) DiagnosticsButton()
                    }
                } else {
                    RuntimeSetup(onConnected = { connected = true; editConn = false; scope.launch { AgentStatus.refreshAll() } }, modifier = Modifier.padding(top = 12.dp))
                }
            }

            DoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    DoText("2  Sign in to an agent", style = DoTheme.type.bodyStrong)
                    DoButton("Recheck", { scope.launch { AgentStatus.refreshAll() } }, icon = Icons.Outlined.Refresh, kind = DoButtonKind.Subtle, compact = true, loading = busy, enabled = connected)
                }
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Registry.all(settings).forEach { a ->
                        AgentRow(a, states[a.id] ?: AgentState.Unknown, connected,
                            onInstall = { terminal = "Install ${a.name}" to Registry.installFor(a) },
                            onLogin = { terminal = "Sign in to ${a.name}" to a.loginCmd },
                            onKey = { keyFor = true })
                    }
                }
            }
            if (connected && !signedIn && !busy) {
                DoInfoBar("No agent is signed in yet", message = "Pick one above. Sign-in happens inside the agent's own CLI, DoAgent never sees your password.", kind = DoInfoKind.Warning)
            }
        }
        Column(Modifier.fillMaxWidth().background(c.layer1).padding(16.dp)) {
            DoButton(if (signedIn) "Continue" else "Sign in to an agent to continue", {
                Store.update { it.copy(gateDone = true) }; onDone()
            }, Modifier.fillMaxWidth(), kind = DoButtonKind.Primary, enabled = signedIn)
        }
    }

    terminal?.let { (title, cmd) ->
        TerminalSheet(title, cmd) {
            terminal = null
            scope.launch { AgentStatus.refreshAll() }
        }
    }
    if (keyFor) OpenCodeKeyDialog(onDismiss = { keyFor = false; scope.launch { AgentStatus.refresh("opencode") } })
}

@Composable
private fun AgentRow(a: AgentConfig, st: AgentState, connected: Boolean, onInstall: () -> Unit, onLogin: () -> Unit, onKey: () -> Unit) {
    val c = DoTheme.colors
    Column(
        Modifier.fillMaxWidth().background(c.layer1, DoTheme.shapes.small).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                DoText(a.name, style = DoTheme.type.bodyStrong)
                if (a.note.isNotBlank()) DoText(a.note, style = DoTheme.type.footnote, color = c.textSecondary)
            }
            when (st) {
                AgentState.SignedIn -> DoBadge("Signed in", tone = DoTone.Success)
                AgentState.SignedOut -> DoBadge("Signed out", tone = DoTone.Warning)
                AgentState.Missing -> DoBadge("Not installed", tone = DoTone.Neutral)
                AgentState.Unknown -> DoBadge(if (connected) "Checking" else "Connect first", tone = DoTone.Neutral)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (st == AgentState.Missing && Registry.installFor(a).isNotBlank()) DoButton("Install", onInstall, icon = Icons.Outlined.Download, compact = true, enabled = connected)
            if (st == AgentState.SignedOut || st == AgentState.SignedIn) {
                if (a.loginCmd.isNotBlank()) DoButton(if (st == AgentState.SignedIn) "Sign in again" else "Sign in", onLogin, kind = if (st == AgentState.SignedOut) DoButtonKind.Primary else DoButtonKind.Standard, compact = true, icon = Icons.Outlined.Key, enabled = connected)
                if (a.kind == "opencode") DoButton("Use API key", onKey, compact = true, enabled = connected)
            }
        }
    }
}

@Composable
fun OpenCodeKeyDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf("openrouter") }
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    DoDialog(onDismiss, "OpenCode API key", actions = {
        DoButton("Cancel", onDismiss, kind = DoButtonKind.Subtle, compact = true)
        DoButton("Save", {
            scope.launch {
                busy = true; err = null
                runCatching { Registry.saveOpenCodeKey(provider, key.trim()) }.onSuccess { onDismiss() }.onFailure { err = it.message }
                busy = false
            }
        }, kind = DoButtonKind.Primary, compact = true, loading = busy, enabled = key.isNotBlank())
    }) {
        DoText("Stored on your machine in OpenCode's own auth file.", style = DoTheme.type.footnote, color = DoTheme.colors.textSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("openrouter", "anthropic", "openai", "google", "opencode").forEach { p -> DoChip(p, { provider = p }, selected = provider == p) }
        }
        DoTextField(key, { key = it }, Modifier.fillMaxWidth(), label = "API key", password = true)
        err?.let { DoText(it, color = DoTheme.colors.danger, style = DoTheme.type.footnote) }
    }
}
