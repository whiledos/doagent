package xyz.whiledo.doagent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoCard
import xyz.whiledo.dodesign.components.DoInfoBar
import xyz.whiledo.dodesign.components.DoInfoKind
import xyz.whiledo.dodesign.components.DoSegmented
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTextField
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.data.Connection
import xyz.whiledo.doagent.data.Store

private val termuxSteps = listOf(
    "pkg update -y && pkg install -y openssh",
    "passwd",
    "sshd",
    "whoami",
)

@Composable
fun ConnectionForm(onConnected: () -> Unit, modifier: Modifier = Modifier) {
    val c = DoTheme.colors
    val saved = Store.settings.collectAsState().value.connection
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val copy = rememberCopy()
    var preset by remember { mutableStateOf(saved.preset) }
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

    fun applyPreset(p: String) {
        preset = p
        if (p == "termux") { host = "127.0.0.1"; port = "8022"; auth = "password" }
        else if (host == "127.0.0.1") { host = ""; port = "22" }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DoSegmented(listOf("This phone (Termux)", "Computer or server"), if (preset == "termux") 0 else 1, { applyPreset(if (it == 0) "termux" else "ssh") })

        if (preset == "termux") {
            DoCard(color = c.layer1) {
                DoText("Set up Termux once", style = DoTheme.type.bodyStrong)
                DoText("Install Termux from F-Droid, open it and run these lines. Use the user name printed by whoami below.", style = DoTheme.type.footnote, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
                termuxSteps.forEach { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        DoText(s, style = DoTheme.type.monoSmall, modifier = Modifier.weight(1f))
                        xyz.whiledo.dodesign.components.DoIconButton(Icons.Outlined.ContentCopy, { copy(s) }, size = 30.dp)
                    }
                }
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DoButton("Open Termux", { launchPackage(ctx, "com.termux") }, icon = Icons.Outlined.OpenInNew, compact = true)
                }
            }
        }

        DoTextField(host, { host = it.trim() }, Modifier.fillMaxWidth(), label = "Host", placeholder = "192.168.0.21 or my-server.com")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DoTextField(user, { user = it.trim() }, Modifier.weight(1f), label = "User", placeholder = if (preset == "termux") "u0_a123" else "root")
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
                    Store.update { it.copy(connection = Connection(host, p, user, auth, preset)) }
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
        @Suppress("UNUSED_EXPRESSION") Icons.Outlined.Refresh
    }
}
