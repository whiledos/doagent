package xyz.whiledo.doagent.ui

import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Send
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoChip
import xyz.whiledo.dodesign.components.DoIconButton
import xyz.whiledo.dodesign.components.DoSheet
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTextField
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.core.PtySession

private val urlRegex = Regex("https?://[^\\s\"'<>]+")

@Composable
fun TerminalPane(session: PtySession, modifier: Modifier = Modifier) {
    val c = DoTheme.colors
    val lines by session.lines.collectAsState()
    val alive by session.alive.collectAsState()
    val state = rememberLazyListState()
    val open = rememberOpenUrl()
    val copy = rememberCopy()
    val ctx = LocalContext.current
    var input by remember { mutableStateOf("") }
    val urls = remember(lines.size, lines.lastOrNull()) { lines.flatMap { urlRegex.findAll(it).map { m -> m.value.trimEnd('.', ',', ')') }.toList() }.distinct().takeLast(2) }

    LaunchedEffect(lines.size, lines.lastOrNull()) { if (lines.isNotEmpty()) state.scrollToItem(lines.lastIndex) }

    Column(modifier.fillMaxWidth()) {
        if (urls.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                urls.forEach { u ->
                    DoChip("Open link", { open(u) }, icon = Icons.Outlined.Link)
                    DoChip("Copy", { copy(u) })
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(c.layer1)) {
            LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
                items(lines) { l -> DoText(l.ifEmpty { " " }, style = DoTheme.type.monoSmall, color = c.text) }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("↑" to "\u001b[A", "↓" to "\u001b[B", "←" to "\u001b[D", "→" to "\u001b[C", "Enter" to "\r", "Esc" to "\u001b", "Tab" to "\t", "Space" to " ", "Ctrl+C" to "\u0003", "Ctrl+D" to "\u0004").forEach { (l, s) ->
                DoChip(l, { session.send(s) })
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            DoTextField(
                input, { input = it }, Modifier.weight(1f), placeholder = if (alive) "Type here, Enter to send" else "Session ended", mono = true,
                enabled = alive,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { session.send(input + "\r"); input = "" }),
            )
            DoIconButton(Icons.Outlined.ContentPaste, {
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                val t = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                input += t
            })
            DoIconButton(Icons.Outlined.Send, { session.send(input + "\r"); input = "" }, filled = true, enabled = alive)
        }
    }
}

/** Runs one command in a terminal sheet (login, install). */
@Composable
fun TerminalSheet(title: String, command: String, onClose: () -> Unit) {
    val session = remember { PtySession(command) }
    val alive by session.alive.collectAsState()
    LaunchedEffect(session) { session.run() }
    DisposableEffect(session) { onDispose { session.close() } }
    val h = (LocalConfiguration.current.screenHeightDp * 0.66f).dp
    DoSheet(onDismiss = onClose, title = title, fullHeight = true) {
        TerminalPane(session, Modifier.height(h))
        DoButton(if (alive) "Close" else "Done", onClose, kind = if (alive) DoButtonKind.Standard else DoButtonKind.Primary, modifier = Modifier.fillMaxWidth())
    }
}
