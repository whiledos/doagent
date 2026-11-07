package xyz.whiledo.doagent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.UploadFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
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
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.launch
import xyz.whiledo.dodesign.components.DoBadge
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoDialog
import xyz.whiledo.dodesign.components.DoIconButton
import xyz.whiledo.dodesign.components.DoInfoBar
import xyz.whiledo.dodesign.components.DoInfoKind
import xyz.whiledo.dodesign.components.DoListItem
import xyz.whiledo.dodesign.components.DoMenu
import xyz.whiledo.dodesign.components.DoMenuItem
import xyz.whiledo.dodesign.components.DoProgress
import xyz.whiledo.dodesign.components.DoSheet
import xyz.whiledo.dodesign.components.DoSpinner
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTextField
import xyz.whiledo.dodesign.components.DoTopBar
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.core.RemoteEntry
import xyz.whiledo.doagent.data.Store

@Composable
fun FilesScreen() {
    val c = DoTheme.colors
    val settings by Store.settings.collectAsState()
    val ws = settings.workspaces.firstOrNull { it.id == settings.workspaceId }
    var path by remember(ws?.id) { mutableStateOf(ws?.path ?: "~") }
    var entries by remember { mutableStateOf<List<RemoteEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(path, reload) {
        entries = null; error = null
        runCatching { Remote.list(path) }.onSuccess { entries = it }.onFailure { error = it.message ?: "Couldn't read this folder" }
    }

    val ctx = LocalContext.current
    var importing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var exportPath by remember { mutableStateOf<String?>(null) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val p = exportPath
        if (uri != null && p != null) scope.launch {
            val r = runCatching { ctx.contentResolver.openOutputStream(uri)?.use { Remote.download(p, it) } }
            notice = if (r.isSuccess) true to "Saved ${p.substringAfterLast('/')} to your phone" else false to (r.exceptionOrNull()?.message ?: "Couldn't save")
        }
    }
    val pickFiles = rememberPicker { files ->
        scope.launch {
            importing = true; notice = null
            notice = runCatching { val r = importFiles(ctx, files, path); true to "Imported ${r.size} file(s) into $path" }.getOrElse { false to (it.message ?: "Import failed") }
            importing = false; reload++
        }
    }
    if (editing != null) {
        FileViewer(editing!!, onClose = { editing = null; reload++ }, onOpenFolder = { path = it; editing = null })
        return
    }
    val parent = path.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty() && path.startsWith("/")) "/" else it }
    BackHandler(enabled = path != "~" && path != "/" && path != ws?.path) { path = parent.ifBlank { "~" } }

    Column(Modifier.fillMaxSize().background(c.background)) {
        DoTopBar("Files", subtitle = path, actions = {
            DoIconButton(Icons.Outlined.UploadFile, pickFiles, tint = c.accent)
            DoIconButton(Icons.Outlined.NoteAdd, { dialog = "file" })
            DoIconButton(Icons.Outlined.CreateNewFolder, { dialog = "folder" })
            DoIconButton(Icons.Outlined.Refresh, { reload++ })
        })
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            DoIconButton(Icons.Outlined.ArrowUpward, { path = parent.ifBlank { "~" } }, enabled = path != "/" && path != "~")
            DoText(path, style = DoTheme.type.monoSmall, color = c.textSecondary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (importing) xyz.whiledo.dodesign.components.DoProgress(null)
        notice?.let { (ok, msg) -> Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { DoInfoBar(msg, kind = if (ok) DoInfoKind.Success else DoInfoKind.Error, onClose = { notice = null }) } }
        val list = entries
        when {
            error != null -> Box(Modifier.padding(16.dp)) { DoInfoBar("Can't open this folder", message = error, kind = DoInfoKind.Error) }
            list == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { DoSpinner() }
            list.isEmpty() -> DoText("This folder is empty.", color = c.textSecondary, modifier = Modifier.padding(16.dp))
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
                items(list, key = { it.name }) { e ->
                    val full = path.trimEnd('/') + "/" + e.name
                    Box {
                        DoListItem(
                            e.name, subtitle = if (e.isDir) null else fmtSize(e.size),
                            icon = if (e.isDir) Icons.Outlined.Folder else Icons.AutoMirrored.Outlined.InsertDriveFile,
                            iconTint = if (e.isDir) c.accent else androidx.compose.ui.graphics.Color.Unspecified,
                            onClick = { if (e.isDir) path = full else editing = full },
                            trailing = { DoIconButton(Icons.Outlined.MoreVert, { menuFor = full }, size = 32.dp) },
                        )
                        DoMenu(menuFor == full, { menuFor = null }) {
                            if (!e.isDir) DoMenuItem("Save to phone", { menuFor = null; exportPath = full; exporter.launch(e.name) }, Icons.Outlined.Download)
                            DoMenuItem("Delete", { menuFor = null; scope.launch { Remote.remove(full); reload++ } }, Icons.Outlined.Delete, danger = true)
                        }
                    }
                }
            }
        }
    }
    dialog?.let { kind ->
        var name by remember { mutableStateOf("") }
        DoDialog({ dialog = null }, if (kind == "file") "New file" else "New folder", actions = {
            DoButton("Cancel", { dialog = null }, kind = DoButtonKind.Subtle, compact = true)
            DoButton("Create", {
                val target = path.trimEnd('/') + "/" + name.trim()
                scope.launch {
                    runCatching { if (kind == "file") Remote.writeText(target, "") else Remote.mkdir(target) }
                    dialog = null; reload++
                    if (kind == "file") editing = target
                }
            }, kind = DoButtonKind.Primary, compact = true, enabled = name.isNotBlank())
        }) { DoTextField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = if (kind == "file") "notes.md" else "src") }
    }
}

/** Full-screen text editor for a remote file. Creates the file from [template] when it doesn't exist. */
@Composable
fun FileEditor(path: String, onClose: () -> Unit, title: String? = null, template: String? = null) {
    val c = DoTheme.colors
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf<String?>(null) }
    var original by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var existed by remember { mutableStateOf(true) }
    LaunchedEffect(path) {
        runCatching { Remote.readText(path) }
            .onSuccess { t ->
                if (t == null) { existed = false; text = template ?: ""; original = "" } else { text = t; original = t }
            }
            .onFailure { error = it.message }
    }
    val dirty = text != null && (text != original || !existed)
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().background(c.background)) {
        DoTopBar(title ?: path.substringAfterLast('/'), subtitle = path, onBack = onClose, actions = {
            if (dirty) DoBadge("Unsaved", tone = xyz.whiledo.dodesign.components.DoTone.Warning)
            DoIconButton(Icons.Outlined.Save, {
                scope.launch {
                    saving = true
                    runCatching { Remote.writeText(path, text ?: "") }.onSuccess { original = text ?: ""; existed = true }.onFailure { error = it.message }
                    saving = false
                }
            }, tint = c.accent, enabled = dirty && !saving)
        })
        if (saving) DoProgress(null)
        when {
            error != null -> Box(Modifier.padding(16.dp)) { DoInfoBar("Can't open this file", message = error, kind = DoInfoKind.Error) }
            text == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { DoSpinner() }
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                if (!existed) DoText("New file. It will be created when you save.", style = DoTheme.type.footnote, color = c.textSecondary, modifier = Modifier.padding(bottom = 8.dp))
                DoTextField(text!!, { text = it }, Modifier.fillMaxWidth(), singleLine = false, minLines = 20, mono = true, bare = false)
            }
        }
    }
}

/** Remote folder browser used to pick a project directory. */
@Composable
fun FolderPicker(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val c = DoTheme.colors
    var path by remember { mutableStateOf("~") }
    var home by remember { mutableStateOf("") }
    var dirs by remember { mutableStateOf<List<RemoteEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { home = runCatching { Remote.home() }.getOrDefault("") ; if (home.isNotBlank()) path = home }
    LaunchedEffect(path, reload) {
        dirs = null; error = null
        runCatching { Remote.list(path).filter { it.isDir } }.onSuccess { dirs = it }.onFailure { error = it.message }
    }
    DoSheet(onDismiss, title = "Pick a project folder", fullHeight = true) {
        DoText(path, style = DoTheme.type.monoSmall, color = c.textSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DoButton("Up", { path = path.trimEnd('/').substringBeforeLast('/', "/").ifBlank { "/" } }, icon = Icons.Outlined.ArrowUpward, compact = true, enabled = path != "/")
            DoButton("Use this folder", { onPick(path) }, kind = DoButtonKind.Primary, compact = true)
        }
        error?.let { DoInfoBar("Can't read this folder", message = it, kind = DoInfoKind.Error) }
        val list = dirs
        if (list == null && error == null) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { DoSpinner() }
        list?.forEach { d -> DoListItem(d.name, icon = Icons.Outlined.Folder, iconTint = c.accent, onClick = { path = path.trimEnd('/') + "/" + d.name }) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            DoTextField(newName, { newName = it }, Modifier.weight(1f), placeholder = "New folder name")
            DoButton("Create", {
                val t = path.trimEnd('/') + "/" + newName.trim()
                scope.launch { runCatching { Remote.mkdir(t) }; newName = ""; path = t; reload++ }
            }, enabled = newName.isNotBlank())
        }
    }
}
