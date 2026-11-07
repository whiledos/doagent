package xyz.whiledo.doagent.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import xyz.whiledo.doagent.chat.OutgoingFile
import xyz.whiledo.doagent.core.Remote
import xyz.whiledo.doagent.data.Attachment
import java.io.File

enum class FileKind { Image, Svg, Pdf, Archive, Text, Audio, Video, Other }

fun kindOf(name: String): FileKind {
    val n = name.lowercase()
    val ext = n.substringAfterLast('.', "")
    return when {
        xyz.whiledo.doagent.core.Archive.isArchive(n) && ext != "docx" && ext != "xlsx" && ext != "pptx" && ext != "odt" && ext != "epub" -> FileKind.Archive
        ext in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif") -> FileKind.Image
        ext == "svg" -> FileKind.Svg
        ext == "pdf" -> FileKind.Pdf
        ext in setOf("mp3", "wav", "ogg", "m4a", "flac", "aac") -> FileKind.Audio
        ext in setOf("mp4", "mkv", "webm", "mov", "3gp") -> FileKind.Video
        ext in setOf("txt", "md", "json", "yaml", "yml", "toml", "xml", "html", "htm", "css", "js", "mjs", "ts", "tsx", "jsx", "kt", "kts", "java", "py", "rb", "go", "rs", "c", "h", "cpp", "hpp", "cs", "sh", "bash", "zsh", "sql", "gradle", "properties", "conf", "ini", "cfg", "log", "csv", "tsv", "env", "gitignore", "lock", "dockerfile", "makefile", "") -> FileKind.Text
        else -> FileKind.Other
    }
}

fun mimeOf(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

/** Name, size and type of a picked document. */
fun describe(ctx: Context, uri: Uri): OutgoingFile {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    var size = 0L
    runCatching {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) ?: name }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = c.getLong(it) }
            }
        }
    }
    val mime = ctx.contentResolver.getType(uri) ?: mimeOf(name)
    return OutgoingFile(uri, name.replace('/', '_'), mime, size)
}

/** Opens the system document picker for any file type, several at once. */
@Composable
fun rememberPicker(onPicked: (List<OutgoingFile>) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onPicked(uris.map { describe(ctx, it) })
    }
    return remember { { launcher.launch(arrayOf("*/*")) } }
}

/** Free file name inside [dir]: photo.png, photo-1.png, photo-2.png ... */
suspend fun uniqueName(dir: String, name: String): String {
    val base = name.substringBeforeLast('.', name)
    val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
    var candidate = name; var i = 0
    while (Remote.exists(dir.trimEnd('/') + "/" + candidate)) { i++; candidate = "$base-$i$ext" }
    return candidate
}

/** Copies picked documents into [dir] on the machine. Returns where each one landed. */
suspend fun importFiles(ctx: Context, files: List<OutgoingFile>, dir: String): List<Attachment> =
    files.map { f ->
        val unique = uniqueName(dir, f.name)
        val path = dir.trimEnd('/') + "/" + unique
        ctx.contentResolver.openInputStream(f.uri)?.use { Remote.upload(path, it) } ?: throw xyz.whiledo.doagent.core.RemoteException("Can't read ${f.name}")
        Attachment(unique, path, f.mime, f.size)
    }

/** Hands a file in the cache to another app. */
fun openExternally(ctx: Context, file: File, mime: String) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(Intent.createChooser(i, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Files chosen for the next chat message (from the picker or shared in from another app). */
object PendingFiles {
    val files = MutableStateFlow<List<OutgoingFile>>(emptyList())
}

/** Files shared into DoAgent from other apps, waiting for the user to choose what to do with them. */
object SharedInbox {
    val files = MutableStateFlow<List<OutgoingFile>>(emptyList())

    fun handle(ctx: Context, intent: Intent?) {
        if (intent == null) return
        val uris = ArrayList<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
        }
        val clip: ClipData? = intent.clipData
        if (uris.isEmpty() && clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it }
        if (uris.isNotEmpty()) files.value = uris.map { describe(ctx, it) }
    }
}
