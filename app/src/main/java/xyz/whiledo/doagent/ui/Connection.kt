package xyz.whiledo.doagent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoCard
import xyz.whiledo.dodesign.components.DoDialog
import xyz.whiledo.dodesign.components.DoInfoBar
import xyz.whiledo.dodesign.components.DoInfoKind
import xyz.whiledo.dodesign.components.DoProgress
import xyz.whiledo.dodesign.components.DoSegmented
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTextField
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.agents.AgentStatus
import xyz.whiledo.doagent.core.Local
import xyz.whiledo.doagent.core.LocalSetup
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.data.Connection
import xyz.whiledo.doagent.data.Store

/** Where the agents run: the built-in terminal (default) or another machine over SSH. */
@Composable
fun RuntimeSetup(onConnected: () -> Unit, modifier: Modifier = Modifier) {
    val conn = Store.settings.collectAsState().value.connection
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DoSegmented(
            listOf("Built-in terminal", "Another machine (SSH)"),
            if (conn.preset == "local") 0 else 1,
            { i ->
                Store.update { it.copy(connection = it.connection.copy(preset = if (i == 0) "local" else "ssh")) }
                Remote.reset()
            },
        )
        if (conn.preset == "local") BuiltInSetup(onConnected) else ConnectionForm(onConnected)
    }
}

@Composable
private fun BuiltInSetup(onConnected: () -> Unit) {
    val c = DoTheme.colors
    val ui by LocalSetup.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var confirmReset by remember { mutableStateOf(false) }
    val ready = ui.done && Local.installed
    LaunchedEffect(ready) { if (ready) onConnected() }

    if (!Local.supported) {
        DoInfoBar("This device can't run the built-in terminal", message = "It needs a 64-bit ARM phone. Use another machine over SSH instead.", kind = DoInfoKind.Error)
        return
    }
    if (ready) {
        DoInfoBar("Built-in terminal is ready", message = "Alpine Linux with Node, git and curl. Agents you install stay inside DoAgent.", kind = DoInfoKind.Success)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DiagnosticsButton()
            DoButton("Reset built-in terminal", { confirmReset = true }, kind = DoButtonKind.Danger, compact = true, icon = Icons.Outlined.Delete)
        }
        if (confirmReset) DoDialog({ confirmReset = false }, "Reset the built-in terminal?", actions = {
            DoButton("Cancel", { confirmReset = false }, kind = DoButtonKind.Subtle, compact = true)
            DoButton("Delete everything", {
                confirmReset = false
                scope.launch { withContext(Dispatchers.IO) { Local.reset() }; LocalSetup.refresh(); AgentStatus.refreshAll() }
            }, kind = DoButtonKind.Danger, compact = true)
        }) { DoText("This removes the Linux files, installed agents, their sign-ins and every project stored inside it.", color = c.textSecondary) }
        return
    }
    DoCard(color = c.layer1) {
        DoText("A private Linux terminal inside DoAgent", style = DoTheme.type.bodyStrong)
        DoText(
            "No Termux and no extra apps. One tap downloads a small Alpine Linux image (about 150 MB in total with Node and git) and runs it without root.",
            style = DoTheme.type.footnote, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp),
        )
        if (ui.running) {
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DoProgress(ui.progress)
                DoText(ui.lines.lastOrNull().orEmpty(), style = DoTheme.type.monoSmall, color = c.textSecondary, maxLines = 2)
            }
        }
        ui.error?.let { DoInfoBar("Setup failed", message = it, kind = DoInfoKind.Error, modifier = Modifier.padding(top = 12.dp)) }
        DoButton(
            if (ui.running) "Setting up" else if (ui.error != null) "Try again" else "Set up",
            { LocalSetup.start() }, Modifier.padding(top = 12.dp).fillMaxWidth(),
            kind = DoButtonKind.Primary, loading = ui.running, enabled = !ui.running,
        )
    }
    if (ui.lines.isNotEmpty() && !ui.running && ui.error != null) {
        DoText(ui.lines.takeLast(6).joinToString("\n"), style = DoTheme.type.monoSmall, color = c.textTertiary)
    }
}

@Composable
fun ConnectionForm(onConnected: () -> Unit, modifier: Modifier = Modifier) {
    val c = DoTheme.colors
    val saved = Store.settings.collectAsState().value.connection
    val scope = rememberCoroutineScope()
    val copy = rememberCopy()
    var host by remember { mutableStateOf(saved.host) }
    var port by remember { mutableStateOf(saved.port.toString()) }
    var user by remember { mutableStateOf(saved.user) }
    var auth by remember { mutableStateOf(saved.auth) }
    var password by remember { mutableStateOf("") }
    var privateKey by remember { mutableStateOf("") }
    var publicLine by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val hasSavedSecret = remember { Store.getSecret("ssh.password") != null || Store.getSecret("ssh.privateKey") != null }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DoText("Run the agents on a computer or server you control. Needs an SSH server there.", style = DoTheme.type.footnote, color = c.textSecondary)
        DoTextField(host, { host = it.trim() }, Modifier.fillMaxWidth(), label = "Host", placeholder = "192.168.0.21 or my-server.com")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DoTextField(user, { user = it.trim() }, Modifier.weight(1f), label = "User", placeholder = "root")
            DoTextField(port, { port = it.filter(Char::isDigit).take(5) }, Modifier.weight(0.45f), label = "Port", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        DoSegmented(listOf("Password", "SSH key"), if (auth == "password") 0 else 1, { auth = if (it == 0) "password" else "key" })
        if (auth == "password") {
            DoTextField(password, { password = it }, Modifier.fillMaxWidth(), label = "Password", password = true,
                placeholder = if (hasSavedSecret) "Saved. Leave empty to keep it" else "")
        } else {
            DoTextField(privateKey, { privateKey = it }, Modifier.fillMaxWidth(), label = "Private key (PEM)", singleLine = false, minLines = 3, maxLines = 6, mono = true,
                placeholder = if (hasSavedSecret) "Saved. Leave empty to keep it" else "-----BEGIN OPENSSH PRIVATE KEY-----")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DoButton("Generate key", {
                    scope.launch {
                        val k = withContext(Dispatchers.Default) { Remote.generateKey() }
                        privateKey = k.privatePem; publicLine = k.publicLine
                    }
                }, icon = Icons.Outlined.Key, compact = true)
            }
            if (publicLine.isNotBlank()) {
                DoInfoBar("Add this public key to the host", message = "Append it to ~/.ssh/authorized_keys on that machine, then press Connect.", body = {
                    DoText(publicLine, style = DoTheme.type.monoSmall)
                }, actions = { DoButton("Copy public key", { copy(publicLine) }, compact = true) })
            }
        }

        result?.let { (ok, msg) -> DoInfoBar(if (ok) "Connected" else "Couldn't connect", message = msg, kind = if (ok) DoInfoKind.Success else DoInfoKind.Error) }

        DoButton(
            if (busy) "Connecting" else "Connect", {
                scope.launch {
                    busy = true; result = null
                    val p = port.toIntOrNull() ?: 22
                    Store.update { it.copy(connection = Connection(host, p, user, auth, "ssh")) }
                    if (password.isNotEmpty()) Store.putSecret("ssh.password", password)
                    if (privateKey.isNotBlank()) Store.putSecret("ssh.privateKey", privateKey.trim() + "\n")
                    Remote.reset()
                    result = try {
                        val r = Remote.exec("echo connected; uname -sm", 20000)
                        if (r.ok) true to r.out.lines().drop(1).joinToString(" ").ifBlank { "Shell is ready." } else false to (r.err.ifBlank { "Command failed" })
                    } catch (e: Exception) { false to (e.message ?: e.toString()) }
                    busy = false
                    if (result?.first == true) onConnected()
                }
            },
            Modifier.fillMaxWidth(), kind = DoButtonKind.Primary, loading = busy, enabled = host.isNotBlank() && user.isNotBlank() && !busy,
        )
    }
}

/** Runs probe commands under several proot setups and shows what the device allows. */
@Composable
fun DiagnosticsButton() {
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    DoButton("Run diagnostics", { scope.launch { running = true; report = withContext(Dispatchers.IO) { Local.diagnose() }; running = false } }, compact = true, loading = running)
    report?.let { r -> DoDialog({ report = null }, "Diagnostics", actions = { DoButton("Close", { report = null }, compact = true) }) { DoText(r, style = DoTheme.type.monoSmall) } }
}
