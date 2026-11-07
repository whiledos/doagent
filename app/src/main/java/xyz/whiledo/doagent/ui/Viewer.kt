package xyz.whiledo.doagent.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import xyz.whiledo.dodesign.components.DoBadge
import xyz.whiledo.dodesign.components.DoButton
import xyz.whiledo.dodesign.components.DoButtonKind
import xyz.whiledo.dodesign.components.DoCard
import xyz.whiledo.dodesign.components.DoIconButton
import xyz.whiledo.dodesign.components.DoInfoBar
import xyz.whiledo.dodesign.components.DoInfoKind
import xyz.whiledo.dodesign.components.DoListItem
import xyz.whiledo.dodesign.components.DoProgress
import xyz.whiledo.dodesign.components.DoSheet
import xyz.whiledo.dodesign.components.DoSpinner
import xyz.whiledo.dodesign.components.DoText
import xyz.whiledo.dodesign.components.DoTone
import xyz.whiledo.dodesign.components.DoTopBar
import xyz.whiledo.dodesign.theme.DoTheme
import xyz.whiledo.doagent.core.Archive
import xyz.whiledo.doagent.core.ArcEntry
import xyz.whiledo.doagent.core.Remote
import java.io.File

private const val MAX_IMAGE = 40_000_000

/** Copies a remote file into the app cache so Android APIs (PdfRenderer, ZipFile, other apps) can use it. */
suspend fun cacheCopy(ctx: Context, path: String): File = withContext(Dispatchers.IO) {
    val dir = File(ctx.cacheDir, "view/" + path.hashCode().toUInt().toString(16)).apply { mkdirs() }
    val f = File(dir, path.substringAfterLast('/'))
    f.outputStream().use { Remote.download(path, it) }
    f
}

/** Save a file from the machine to the phone through the system file dialog. */
@Composable
fun rememberExport(path: String): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = path.substringAfterLast('/')
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mimeOf(name))) { uri ->
        if (uri != null) scope.launch {
            val r = runCatching { ctx.contentResolver.openOutputStream(uri)?.use { Remote.download(path, it) } }
            Toast.makeText(ctx, if (r.isSuccess) "Saved to your phone" else (r.exceptionOrNull()?.message ?: "Couldn't save"), Toast.LENGTH_SHORT).show()
        }
    }
    return remember(path) { { launcher.launch(name) } }
}

/** Picks the right viewer for a file: images, PDF and archives get their own, text is editable. */
@Composable
fun FileViewer(path: String, onClose: () -> Unit, onOpenFolder: ((String) -> Unit)? = null) {
    when (kindOf(path.substringAfterLast('/'))) {
        FileKind.Text -> FileEditor(path, onClose)
        FileKind.Image -> ImageViewer(path, onClose)
        FileKind.Svg -> SvgViewer(path, onClose)
        FileKind.Video, FileKind.Audio -> MediaViewer(path, onClose)
        FileKind.Pdf -> PdfViewer(path, onClose)
        FileKind.Archive -> ArchiveViewer(path, onClose, onOpenFolder)
        else -> OtherViewer(path, onClose)
    }
}

@Composable
private fun ViewerFrame(path: String, onClose: () -> Unit, extra: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}, content: @Composable () -> Unit) {
    val export = rememberExport(path)
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().background(DoTheme.colors.background)) {
        DoTopBar(path.substringAfterLast('/'), subtitle = path, onBack = onClose, actions = {
            extra()
            DoIconButton(Icons.Outlined.Download, export)
        })
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

internal fun decode(bytes: ByteArray, maxDim: Int = 2400): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    var sample = 1
    while (o.outWidth / sample > maxDim || o.outHeight / sample > maxDim) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

@Composable
fun ZoomableImage(bitmap: Bitmap, modifier: Modifier = Modifier) {
    var scale by remember { mutableFloatStateOf(1f) }
    var ox by remember { mutableFloatStateOf(0f) }
    var oy by remember { mutableFloatStateOf(0f) }
    Box(
        modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 8f)
                if (scale > 1f) { ox += pan.x; oy += pan.y } else { ox = 0f; oy = 0f }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap.asImageBitmap(), null,
            Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = ox; translationY = oy },
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
private fun ImageViewer(path: String, onClose: () -> Unit) {
    val bmp by produceState<Result<Bitmap>?>(null, path) {
        value = withContext(Dispatchers.IO) { runCatching { decode(Remote.readBytes(path, MAX_IMAGE)) ?: error("This image format can't be shown") } }
    }
    ViewerFrame(path, onClose) {
        val r = bmp
        when {
            r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { DoSpinner() }
            r.isFailure -> Box(Modifier.padding(16.dp)) { DoInfoBar("Can't show this image", message = r.exceptionOrNull()?.message, kind = DoInfoKind.Error) }
            else -> ZoomableImage(r.getOrThrow())
        }
    }
}

@Composable
private fun PdfViewer(path: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val mutex = remember { Mutex() }
    val doc by produceState<Result<Pair<PdfRenderer, ParcelFileDescriptor>>?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val f = cacheCopy(ctx, path)
                val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
                PdfRenderer(pfd) to pfd
            }
        }
    }
    DisposableEffect(doc) { onDispose { doc?.getOrNull()?.let { runCatching { it.first.close(); it.second.close() } } } }
    ViewerFrame(path, onClose) {
        val d = doc
        when {
            d == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { DoSpinner() }
            d.isFailure -> Box(Modifier.padding(16.dp)) { DoInfoBar("Can't open this PDF", message = d.exceptionOrNull()?.message, kind = DoInfoKind.Error) }
            else -> {
                val renderer = d.getOrThrow().first
                LazyColumn(Modifier.fillMaxSize().background(Color(0xFF202428)), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
                    items(renderer.pageCount) { i ->
                        val page by produceState<Bitmap?>(null, i) {
                            value = withContext(Dispatchers.IO) {
                                mutex.withLock {
                                    runCatching {
                                        renderer.openPage(i).use { p ->
                                            val w = 1200; val h = (w.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(AColor.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                                        }
                                    }.getOrNull()
                                }
                            }
                        }
                        val b = page
                        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                        else Box(Modifier.fillMaxWidth().padding(vertical = 60.dp), contentAlignment = Alignment.Center) { DoSpinner() }
                    }
                }
            }
        }
    }
}

@Composable
private fun OtherViewer(path: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val c = DoTheme.colors
    val scope = rememberCoroutineScope()
    val name = path.substringAfterLast('/')
    val size by produceState<Long?>(null, path) { value = runCatching { Remote.fileSize(path) }.getOrNull() }
    var busy by remember { mutableStateOf(false) }
    var asText by remember { mutableStateOf(false) }
    if (asText) { FileEditor(path, onClose = { asText = false }); return }
    ViewerFrame(path, onClose) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DoCard {
                Row2(name, size)
            }
            DoText("DoAgent can't preview this type. Open it in another app, save it to your phone, or view it as text.", color = c.textSecondary, style = DoTheme.type.footnote)
            DoButton("Open with another app", {
                scope.launch { busy = true; runCatching { openExternally(ctx, cacheCopy(ctx, path), mimeOf(name)) }; busy = false }
            }, Modifier.fillMaxWidth(), kind = DoButtonKind.Primary, icon = Icons.Outlined.OpenInNew, loading = busy)
            DoButton("View as text", { asText = true }, Modifier.fillMaxWidth(), icon = Icons.Outlined.Description, enabled = (size ?: Long.MAX_VALUE) < 600_000)
        }
    }
}

@Composable
private fun Row2(name: String, size: Long?) {
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        xyz.whiledo.dodesign.components.DoIcon(Icons.Outlined.InsertDriveFile, tint = DoTheme.colors.accent, size = 28.dp)
        Column(Modifier.weight(1f)) {
            DoText(name, style = DoTheme.type.bodyStrong, maxLines = 2, overflow = TextOverflow.Ellipsis)
            DoText(listOfNotNull(mimeOf(name), size?.let { fmtSize(it) }).joinToString("  ·  "), style = DoTheme.type.footnote, color = DoTheme.colors.textSecondary)
        }
    }
}

@Composable
private fun ArchiveViewer(path: String, onClose: () -> Unit, onOpenFolder: ((String) -> Unit)?) {
    val ctx = LocalContext.current
    val c = DoTheme.colors
    val scope = rememberCoroutineScope()
    val name = path.substringAfterLast('/')
    val state by produceState<Result<Pair<File, List<ArcEntry>>>?>(null, path) {
        value = withContext(Dispatchers.IO) { runCatching { val f = cacheCopy(ctx, path); f to Archive.list(f, name) } }
    }
    var preview by remember { mutableStateOf<ArcEntry?>(null) }
    var extracting by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val parent = path.substringBeforeLast('/', "")
    val target = parent + "/" + name.substringBeforeLast('.').removeSuffix(".tar")

    ViewerFrame(path, onClose) {
        val s = state
        when {
            s == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { DoSpinner() }
            s.isFailure -> Box(Modifier.padding(16.dp)) { DoInfoBar("Can't read this archive", message = s.exceptionOrNull()?.message, kind = DoInfoKind.Error) }
            else -> {
                val (file, entries) = s.getOrThrow()
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            DoBadge("${entries.size} entries", tone = DoTone.Accent)
                            DoBadge(fmtSize(entries.sumOf { maxOf(it.size, 0) }) + " unpacked")
                        }
                        DoButton(if (extracting) "Extracting" else "Extract all to ${target.substringAfterLast('/')}/", {
                            scope.launch {
                                extracting = true; result = null
                                result = runCatching {
                                    val n = withContext(Dispatchers.IO) { Archive.extractAll(file, name) { rel, ins -> Remote.upload("$target/$rel", ins) } }
                                    true to "Extracted $n files to $target"
                                }.getOrElse { false to (it.message ?: "Extraction failed") }
                                extracting = false
                            }
                        }, Modifier.fillMaxWidth(), kind = DoButtonKind.Primary, icon = Icons.Outlined.FolderZip, loading = extracting)
                        if (extracting) DoProgress(null)
                        result?.let { (ok, msg) ->
                            DoInfoBar(if (ok) "Done" else "Couldn't extract", message = msg, kind = if (ok) DoInfoKind.Success else DoInfoKind.Error,
                                actions = if (ok && onOpenFolder != null) ({ DoButton("Open folder", { onOpenFolder(target) }, compact = true) }) else null)
                        }
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                        itemsIndexed(entries) { _, e ->
                            DoListItem(
                                e.name.trimEnd('/'), subtitle = if (e.isDir) null else fmtSize(maxOf(e.size, 0)),
                                icon = if (e.isDir) Icons.Outlined.Folder else when (kindOf(e.name)) { FileKind.Image -> Icons.Outlined.PhotoLibrary; FileKind.Text -> Icons.Outlined.Description; else -> Icons.Outlined.InsertDriveFile },
                                iconTint = if (e.isDir) c.accent else Color.Unspecified,
                                onClick = if (e.isDir) null else ({ preview = e }),
                            )
                        }
                    }
                }
                preview?.let { e -> EntryPreview(file, name, e, target) { preview = null } }
            }
        }
    }
}

@Composable
private fun EntryPreview(file: File, archiveName: String, entry: ArcEntry, target: String, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val kind = kindOf(entry.name)
    val data by produceState<Result<ByteArray>?>(null, entry.name) {
        value = withContext(Dispatchers.IO) { runCatching { Archive.readEntry(file, archiveName, entry.name, if (kind == FileKind.Image) MAX_IMAGE else 400_000) } }
    }
    var saved by remember { mutableStateOf(false) }
    DoSheet(onDismiss, title = entry.name.substringAfterLast('/'), fullHeight = true) {
        val d = data
        when {
            d == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { DoSpinner() }
            d.isFailure -> DoInfoBar("Can't preview", message = d.exceptionOrNull()?.message, kind = DoInfoKind.Warning)
            kind == FileKind.Image -> decode(d.getOrThrow())?.let { bmp ->
                Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
            } ?: DoText("This image format can't be shown.", color = DoTheme.colors.textSecondary)
            kind == FileKind.Text || kind == FileKind.Other -> DoText(String(d.getOrThrow(), Charsets.UTF_8).take(60_000), style = DoTheme.type.monoSmall)
            else -> DoText("No preview for this type. Extract it to use it.", color = DoTheme.colors.textSecondary)
        }
        DoButton(if (saved) "Extracted" else "Extract this file", {
            scope.launch {
                val rel = Archive.safePath(entry.name) ?: return@launch
                withContext(Dispatchers.IO) { Archive.readEntry(file, archiveName, entry.name, 600_000_000).inputStream().use { Remote.upload("$target/$rel", it) } }
                saved = true
            }
        }, Modifier.fillMaxWidth(), enabled = !saved)
    }
}


@Composable
private fun SvgViewer(path: String, onClose: () -> Unit) {
    var source by remember { mutableStateOf(false) }
    var darkBg by remember { mutableStateOf(false) }
    if (source) { FileEditor(path, onClose = { source = false }); return }
    val svg by produceState<Result<String>?>(null, path) {
        value = withContext(Dispatchers.IO) { runCatching { String(Remote.readBytes(path, 5_000_000), Charsets.UTF_8) } }
    }
    ViewerFrame(path, onClose, extra = {
        DoIconButton(Icons.Outlined.Brightness6, { darkBg = !darkBg })
        DoIconButton(Icons.Outlined.Code, { source = true })
    }) {
        val r = svg
        when {
            r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { DoSpinner() }
            r.isFailure -> Box(Modifier.padding(16.dp)) { DoInfoBar("Can't open this SVG", message = r.exceptionOrNull()?.message, kind = DoInfoKind.Error) }
            else -> {
                val text = r.getOrThrow()
                androidx.compose.ui.viewinterop.AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { c ->
                        android.webkit.WebView(c).apply {
                            // the SVG is shown as an <img>: scripts and external loads never run
                            settings.javaScriptEnabled = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.blockNetworkLoads = true
                            settings.setSupportZoom(true)
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                        }
                    },
                    update = { wv ->
                        val b64 = android.util.Base64.encodeToString(text.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                        val bg = if (darkBg) "#14181B" else "#ffffff"
                        wv.setBackgroundColor(android.graphics.Color.parseColor(bg))
                        wv.loadDataWithBaseURL(null, "<html><body style=\"margin:0;background:$bg;display:flex;align-items:center;justify-content:center;min-height:100vh\"><img style=\"max-width:100%;height:auto\" src=\"data:image/svg+xml;base64,$b64\"></body></html>", "text/html", "utf-8", null)
                    },
                )
            }
        }
    }
}

@Composable
private fun MediaViewer(path: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val name = path.substringAfterLast('/')
    val file by produceState<Result<File>?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val size = Remote.fileSize(path) ?: error("File not found")
                if (size > 600_000_000) error("This file is larger than 600 MB. Save it to your phone instead.")
                cacheCopy(ctx, path)
            }
        }
    }
    var failed by remember { mutableStateOf(false) }
    var holder by remember { mutableStateOf<android.widget.VideoView?>(null) }
    DisposableEffect(Unit) { onDispose { runCatching { holder?.stopPlayback() } } }
    ViewerFrame(path, onClose, extra = {
        val f = file?.getOrNull()
        if (f != null) DoIconButton(Icons.Outlined.OpenInNew, { openExternally(ctx, f, mimeOf(name)) })
    }) {
        val r = file
        when {
            r == null -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                DoSpinner(); DoText("Loading $name", style = DoTheme.type.footnote, color = DoTheme.colors.textSecondary, modifier = Modifier.padding(top = 12.dp))
            }
            r.isFailure -> Box(Modifier.padding(16.dp)) { DoInfoBar("Can't play this file", message = r.exceptionOrNull()?.message, kind = DoInfoKind.Error) }
            failed -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DoInfoBar("This format isn't supported by the built-in player", message = "Open it in another app instead.", kind = DoInfoKind.Warning)
                DoButton("Open with another app", { openExternally(ctx, r.getOrThrow(), mimeOf(name)) }, Modifier.fillMaxWidth(), kind = DoButtonKind.Primary, icon = Icons.Outlined.OpenInNew)
            }
            else -> androidx.compose.ui.viewinterop.AndroidView(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                factory = { c ->
                    val frame = android.widget.FrameLayout(c)
                    val vv = android.widget.VideoView(c)
                    frame.addView(vv, android.widget.FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER))
                    val mc = android.widget.MediaController(c)
                    mc.setAnchorView(frame)
                    vv.setMediaController(mc)
                    vv.setOnErrorListener { _, _, _ -> failed = true; true }
                    vv.setOnPreparedListener { it.isLooping = false; vv.start() }
                    vv.setVideoURI(android.net.Uri.fromFile(r.getOrThrow()))
                    holder = vv
                    frame
                },
            )
        }
    }
}
