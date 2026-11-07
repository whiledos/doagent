package xyz.whiledo.doagent.core

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import xyz.whiledo.doagent.data.Store
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The built-in Linux environment: an Alpine root filesystem run through proot. No root needed.
 * proot and its loader ship as native libraries (they must live in the app's native lib dir to be executable).
 */
object Local {
    private lateinit var app: Context
    private const val ALPINE_BRANCH = "v3.21" // apk-tools 2.x: apk-tools 3 can't write its database under proot
    private const val GUEST_PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
    const val PACKAGES = "nodejs npm curl git bash openssh-client ripgrep libgcc libstdc++ util-linux-misc ca-certificates"

    fun init(ctx: Context) { app = ctx.applicationContext }

    val root: File get() = File(app.filesDir, "rootfs")
    private val marker: File get() = File(root, ".doagent-ready")
    private val tmpDir: File get() = File(app.cacheDir, "proot-tmp")
    private val libDir: String get() = app.applicationInfo.nativeLibraryDir
    private val proot: File get() = File(libDir, "libproot.so")
    private val loader: File get() = File(libDir, "libproot-loader.so")

    val installed: Boolean get() = ::app.isInitialized && marker.exists()
    val active: Boolean get() = Store.settings.value.connection.preset == "local"
    val supported: Boolean get() = Build.SUPPORTED_ABIS.contains("arm64-v8a") && proot.exists() && loader.exists()
    val freeBytes: Long get() = app.filesDir.usableSpace

    // ------------------------------------------------------------------ processes
    /** Tuning knobs for proot, changed by diagnostics to find what Android allows. */
    // Found with on-device diagnostics: with PROOT_NO_SECCOMP set, Android rejects fchdir, access and exec from
    // inside the guest (ENOSYS). With seccomp mode on everything works. Fake root is only needed by apk.
    @Volatile var fakeRoot = false
    @Volatile var noSeccomp = false
    @Volatile var extraFlags: List<String> = emptyList()

    private fun processBuilder(inner: List<String>): ProcessBuilder {
        tmpDir.mkdirs()
        val cmd = mutableListOf(proot.path)
        if (fakeRoot) cmd += "-0"
        cmd += listOf("--kill-on-exit") + extraFlags + listOf(
            "-r", root.path,
            "-b", "/dev", "-b", "/proc", "-b", "/sys", "-w", "/root",
            "/usr/bin/env", "-i",
            "HOME=/root", "USER=root", "LOGNAME=root", "SHELL=/bin/sh", "LANG=C.UTF-8",
            "TERM=xterm-256color", "TMPDIR=/tmp", "PATH=$GUEST_PATH",
            "npm_config_update_notifier=false", "NO_UPDATE_NOTIFIER=1",
        )
        cmd += inner
        return ProcessBuilder(cmd).directory(app.filesDir).also { pb ->
            pb.environment().apply {
                put("PROOT_TMP_DIR", tmpDir.path)
                put("PROOT_LOADER", loader.path)
                if (noSeccomp) put("PROOT_NO_SECCOMP", "1") else remove("PROOT_NO_SECCOMP")
            }
        }
    }

    /** Runs a shell command inside the guest and streams its output. Cancels cleanly. */
    suspend fun stream(cmd: String, onOut: (String) -> Unit, onErr: (String) -> Unit = {}): Int = coroutineScope {
        if (!installed) throw RemoteException("The built-in terminal isn't set up yet.")
        val proc = withContext(Dispatchers.IO) { processBuilder(listOf("/bin/sh", "-c", cmd)).start() }
        val finished = AtomicBoolean(false)
        val watcher = launch(Dispatchers.IO) {
            try { awaitCancellation() } finally {
                withContext(NonCancellable) { if (!finished.get()) runCatching { proc.destroy(); Thread.sleep(300); proc.destroyForcibly() } }
            }
        }
        try {
            withContext(Dispatchers.IO) {
                proc.outputStream.close()
                val errThread = Thread { runCatching { proc.errorStream.bufferedReader(Charsets.UTF_8).forEachLine(onErr) } }.apply { isDaemon = true; start() }
                proc.inputStream.bufferedReader(Charsets.UTF_8).forEachLine(onOut)
                errThread.join(3000)
                proc.waitFor()
            }
        } finally {
            finished.set(true)
            if (proc.isAlive) proc.destroyForcibly()
            watcher.cancel()
        }
    }

    /** Starts a process attached to a pseudo terminal (via util-linux `script`). command == null opens a shell. */
    fun startPty(command: String?): Process {
        if (!installed) throw RemoteException("The built-in terminal isn't set up yet.")
        val body = "stty cols 120 rows 40 2>/dev/null; " + (command ?: "if command -v bash >/dev/null 2>&1; then exec bash -l; else exec sh -l; fi")
        return processBuilder(listOf("/bin/sh", "-c", "exec script -qfc " + shQuote(body) + " /dev/null")).redirectErrorStream(true).start()
    }

    // ------------------------------------------------------------------ files (guest paths mapped into the rootfs)
    fun hostFile(p: String): File {
        val abs = when {
            p.isBlank() || p == "~" -> "/root"
            p.startsWith("~/") -> "/root/" + p.removePrefix("~/")
            p.startsWith("/") -> p
            else -> "/root/$p"
        }
        val f = File(root, abs.trimStart('/'))
        val base = root.canonicalPath
        val parent = f.parentFile?.canonicalPath ?: base
        if (!parent.startsWith(base)) throw RemoteException("Path is outside the built-in terminal")
        return f
    }

    fun list(path: String): List<RemoteEntry> {
        val dir = hostFile(path)
        val files = dir.listFiles() ?: throw RemoteException("Can't read $path")
        return files.map { RemoteEntry(it.name, it.isDirectory, it.length(), it.lastModified()) }
            .sortedWith(compareByDescending<RemoteEntry> { it.isDir }.thenBy { it.name.lowercase() })
    }

    fun readText(path: String, maxBytes: Int): String? {
        val f = hostFile(path)
        if (!f.exists()) return null
        if (f.length() > maxBytes) throw RemoteException("File is larger than ${maxBytes / 1000} KB")
        return f.readText()
    }

    fun writeText(path: String, text: String) {
        val f = hostFile(path)
        f.parentFile?.mkdirs()
        f.writeText(text)
    }

    fun mkdir(path: String) { hostFile(path).mkdirs() }
    fun exists(path: String) = hostFile(path).exists()
    fun remove(path: String) { deleteTree(hostFile(path).toPath()) }

    private fun deleteTree(p: Path) {
        if (!Files.exists(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(p, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult { runCatching { Files.delete(file) }; return FileVisitResult.CONTINUE }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult { runCatching { Files.delete(dir) }; return FileVisitResult.CONTINUE }
        })
    }

    fun reset() { deleteTree(root.toPath()) }

    /** Runs a set of probe commands under several proot configurations and returns a readable report. */
    fun diagnose(): String {
        val probe = "echo env-node: $(env node --version 2>&1 | head -n 1); " +
            "echo sh-node: $(node --version 2>&1 | head -n 1); " +
            "echo git: $(git --version 2>&1 | head -n 1); " +
            "echo access: $(test -r /root/.config/git/config; echo rc=$?); " +
            "echo cd: $(cd /usr/lib && pwd); " +
            "echo npm: $(npm --version 2>&1 | head -n 1)"
        val variants = listOf(
            Triple("A fake root, no seccomp", Triple(true, true, emptyList<String>()), 0),
            Triple("B no fake root", Triple(false, true, emptyList<String>()), 0),
            Triple("C fake root, seccomp on", Triple(true, false, emptyList<String>()), 0),
            Triple("D no fake root, seccomp on", Triple(false, false, emptyList<String>()), 0),
            Triple("E fake root, sysvipc", Triple(true, true, listOf("--sysvipc")), 0),
        )
        val sb = StringBuilder()
        val saved = Triple(fakeRoot, noSeccomp, extraFlags)
        try {
            for ((name, cfg, _) in variants) {
                fakeRoot = cfg.first; noSeccomp = cfg.second; extraFlags = cfg.third
                sb.appendLine("== $name")
                runCatching {
                    val p = processBuilder(listOf("/bin/sh", "-c", probe)).redirectErrorStream(true).start()
                    p.outputStream.close()
                    val out = p.inputStream.bufferedReader().readText()
                    if (!p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly()
                    sb.appendLine(out.trim())
                }.onFailure { sb.appendLine("failed: ${it.message}") }
            }
        } finally { fakeRoot = saved.first; noSeccomp = saved.second; extraFlags = saved.third }
        return sb.toString()
    }

    // ------------------------------------------------------------------ installation
    private fun httpGet(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000; readTimeout = 60000
            setRequestProperty("User-Agent", "DoAgent")
            instanceFollowRedirects = true
        }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Downloads Alpine, unpacks it, configures DNS and installs Node, git and friends through apk. */
    suspend fun install(log: (String) -> Unit, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        if (!supported) throw RemoteException("This device can't run the built-in terminal (needs 64-bit ARM).")
        if (freeBytes < 700L * 1024 * 1024) throw RemoteException("Not enough free storage. About 700 MB is needed.")
        val base = "https://dl-cdn.alpinelinux.org/alpine/$ALPINE_BRANCH/releases/aarch64"
        log("Looking up the latest Alpine $ALPINE_BRANCH image")
        val yaml = httpGet("$base/latest-releases.yaml").inputStream.bufferedReader().use { it.readText() }.lines()
        val idx = yaml.indexOfFirst { it.trim().startsWith("file: alpine-minirootfs-") }
        if (idx < 0) throw RemoteException("Couldn't find the Alpine image")
        val fileName = yaml[idx].trim().removePrefix("file:").trim()
        val wantSha = yaml.drop(idx).take(10).firstOrNull { it.trim().startsWith("sha256:") }?.trim()?.removePrefix("sha256:")?.trim()

        val tgz = File(app.cacheDir, fileName)
        log("Downloading $fileName")
        val c = httpGet("$base/$fileName")
        if (c.responseCode !in 200..299) throw RemoteException("Download failed: HTTP ${c.responseCode}")
        val total = c.contentLengthLong
        c.inputStream.use { ins ->
            tgz.outputStream().use { out ->
                val buf = ByteArray(65536); var done = 0L
                while (true) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n; if (total > 0) progress(0.12f * done / total) }
            }
        }
        if (wantSha != null && sha256(tgz) != wantSha) { tgz.delete(); throw RemoteException("Checksum mismatch for the downloaded image") }

        log("Unpacking")
        reset(); root.mkdirs()
        extract(tgz)
        tgz.delete()
        progress(0.2f)
        File(root, "etc").mkdirs()
        File(root, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        File(root, "etc/hosts").writeText("127.0.0.1 localhost\n::1 localhost\n")
        for (d in listOf("tmp", "root", "proc", "sys", "dev", "home")) File(root, d).mkdirs()
        File(root, "tmp").setWritable(true, false)

        log("Installing packages (this takes a few minutes)")
        var lines = 0
        // --no-scripts: apk's post-install triggers call fchdir, which Android's app sandbox rejects (ENOSYS).
        // The packages themselves install fine and need no scripts.
        fakeRoot = true
        val code = try {
            runBlockingStream("apk add --no-cache --no-scripts $PACKAGES 2>&1") { l ->
                log(l); lines++; progress((0.2f + 0.7f * (lines / 120f)).coerceAtMost(0.9f))
            }
        } finally { fakeRoot = false }
        if (code != 0) throw RemoteException("Package install failed (exit $code)")
        log("Checking Node")
        val check = StringBuilder()
        val vcode = runBlockingStream("node --version 2>&1") { l -> check.appendLine(l); log(l) }
        if (vcode != 0 || !check.contains("v")) throw RemoteException("Installed, but Node did not start: " + check.toString().trim().take(200))
        val gitCheck = StringBuilder()
        runBlockingStream("git --version 2>&1; env node --version 2>&1; script --version 2>&1 | head -n 1") { l -> gitCheck.appendLine(l); log(l) }
        if (!gitCheck.contains("git version")) throw RemoteException("Installed, but git did not start: " + gitCheck.toString().trim().take(200))
        File(root, "root/.profile").writeText("export PATH=\"$GUEST_PATH\"\n")
        marker.writeText("alpine $ALPINE_BRANCH\n")
        progress(1f)
        log("Ready")
    }

    private suspend fun runBlockingStream(cmd: String, onLine: (String) -> Unit): Int {
        // marker is not written yet, so run the process directly
        val proc = processBuilder(listOf("/bin/sh", "-c", cmd)).redirectErrorStream(true).start()
        proc.outputStream.close()
        try {
            proc.inputStream.bufferedReader(Charsets.UTF_8).forEachLine(onLine)
            return proc.waitFor()
        } finally { if (proc.isAlive) proc.destroyForcibly() }
    }

    private fun extract(tgz: File) {
        val rootCanon = root.canonicalPath
        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(tgz.inputStream()))).use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                val name = e.name.removePrefix("./").trimStart('/')
                if (name.isEmpty()) continue
                val dest = File(root, name)
                val parentCanon = (dest.parentFile ?: root).canonicalPath
                if (!parentCanon.startsWith(rootCanon)) continue
                when {
                    e.isDirectory -> { dest.mkdirs(); dest.setWritable(true, true); dest.setReadable(true, false); dest.setExecutable(true, false) }
                    e.isSymbolicLink -> {
                        dest.parentFile?.mkdirs()
                        runCatching { Files.deleteIfExists(dest.toPath()) }
                        Files.createSymbolicLink(dest.toPath(), Paths.get(e.linkName))
                    }
                    e.isLink -> {
                        val src = File(root, e.linkName.removePrefix("./").trimStart('/'))
                        dest.parentFile?.mkdirs()
                        if (src.exists()) src.copyTo(dest, overwrite = true)
                        if (e.mode and 0b001001001 != 0) dest.setExecutable(true, false)
                    }
                    e.isFile -> {
                        dest.parentFile?.mkdirs()
                        dest.outputStream().use { out -> tar.copyTo(out) }
                        dest.setReadable(true, false); dest.setWritable(true, true)
                        if (e.mode and 0b001001001 != 0) dest.setExecutable(true, false)
                    }
                }
            }
        }
    }
}

data class SetupUi(
    val running: Boolean = false,
    val progress: Float = 0f,
    val lines: List<String> = emptyList(),
    val error: String? = null,
    val done: Boolean = false,
)

/** Runs the one-time setup in the background so it survives screen changes. */
object LocalSetup {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val _ui = MutableStateFlow(SetupUi(done = Local.installed))
    val ui: StateFlow<SetupUi> = _ui

    fun refresh() { _ui.update { it.copy(done = Local.installed) } }

    fun start(onDone: () -> Unit = {}) {
        if (_ui.value.running) return
        _ui.value = SetupUi(running = true)
        scope.launch {
            try {
                Local.install(
                    log = { l -> _ui.update { it.copy(lines = (it.lines + l).takeLast(60)) } },
                    progress = { p -> _ui.update { it.copy(progress = p) } },
                )
                _ui.update { it.copy(running = false, done = true, progress = 1f) }
                Remote.reset()
                onDone()
            } catch (e: Exception) {
                _ui.update { it.copy(running = false, error = e.message ?: e.toString()) }
            }
        }
    }
}
