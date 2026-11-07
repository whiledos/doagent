package xyz.whiledo.doagent.core

import com.jcraft.jsch.Channel
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import xyz.whiledo.doagent.data.Store
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicReference

class RemoteException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class ExecResult(val exit: Int, val out: String, val err: String) {
    val ok get() = exit == 0
}

data class RemoteEntry(val name: String, val isDir: Boolean, val size: Long, val mtime: Long)

fun shQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

/** `cd` into a path that may start with ~ . */
fun cdCmd(path: String): String = when {
    path.isBlank() || path == "~" -> "cd \"\$HOME\""
    path.startsWith("~/") -> "cd \"\$HOME\"/" + shQuote(path.removePrefix("~/"))
    else -> "cd " + shQuote(path)
}

private class LineSink(private val onLine: (String) -> Unit) : OutputStream() {
    private val buf = ByteArrayOutputStream()
    override fun write(b: Int) {
        if (b == '\n'.code) flushLine() else buf.write(b)
    }
    override fun write(b: ByteArray, off: Int, len: Int) { for (i in off until off + len) write(b[i].toInt()) }
    private fun flushLine() { onLine(buf.toString(Charsets.UTF_8).trimEnd('\r')); buf.reset() }
    override fun close() { if (buf.size() > 0) flushLine() }
}

/** One long-lived SSH session per configured host; channels are opened on demand. */
object Remote {
    private var session: Session? = null
    private var sessionSig: String = ""
    private val _state = MutableStateFlow("idle")
    val state: StateFlow<String> = _state

    private fun signature(): String {
        val c = Store.settings.value.connection
        return "${c.key}|${c.auth}"
    }

    @Synchronized
    fun reset() {
        runCatching { session?.disconnect() }
        session = null
        _state.value = "idle"
    }

    @Synchronized
    fun session(): Session {
        val sig = signature()
        val s = session
        if (s != null && s.isConnected && sessionSig == sig) return s
        runCatching { s?.disconnect() }
        val conn = Store.settings.value.connection
        if (!conn.configured) throw RemoteException("No connection configured")
        val jsch = JSch()
        val pw = Store.getSecret("ssh.password")
        val pk = Store.getSecret("ssh.privateKey")
        val pass = Store.getSecret("ssh.passphrase")
        if (conn.auth == "key") {
            if (pk.isNullOrBlank()) throw RemoteException("No private key saved")
            jsch.addIdentity("doagent", pk.toByteArray(Charsets.UTF_8), null, pass?.toByteArray(Charsets.UTF_8))
        }
        val ses = jsch.getSession(conn.user, conn.host, conn.port)
        if (conn.auth == "password") ses.setPassword(pw ?: "")
        ses.setConfig("StrictHostKeyChecking", "no")
        ses.setConfig("PreferredAuthentications", if (conn.auth == "key") "publickey" else "password,keyboard-interactive")
        ses.setServerAliveInterval(15000)
        ses.setServerAliveCountMax(8)
        try {
            _state.value = "connecting"
            ses.connect(15000)
        } catch (e: Exception) {
            _state.value = "error"
            throw RemoteException(friendly(e), e)
        }
        // Trust on first use: remember the host key fingerprint and refuse a changed key.
        val fp = runCatching { ses.hostKey.getFingerPrint(jsch) }.getOrNull()
        if (fp != null) {
            val known = Store.settings.value.hostKeys[conn.key]
            if (known == null) Store.update { it.copy(hostKeys = it.hostKeys + (conn.key to fp)) }
            else if (known != fp) {
                ses.disconnect()
                _state.value = "error"
                throw RemoteException("Host key for ${conn.key} changed. If you reinstalled that machine, forget the saved key in Settings > Connection.")
            }
        }
        session = ses
        sessionSig = sig
        _state.value = "connected"
        return ses
    }

    private fun friendly(e: Exception): String {
        val m = e.message ?: e.toString()
        return when {
            "Auth fail" in m || "Auth cancel" in m -> "Authentication failed. Check the user name and password or key."
            "timeout" in m.lowercase() || "connect timed out" in m.lowercase() -> "Connection timed out. Is the host reachable and sshd running?"
            "refused" in m.lowercase() -> "Connection refused. Is sshd running on that port?"
            "UnknownHost" in m || "unknown host" in m.lowercase() -> "Unknown host."
            else -> m
        }
    }

    private fun wrap(cmd: String): String {
        val prefix = Store.settings.value.shellPrefix
        return "sh -c " + shQuote(prefix + cmd)
    }

    /** Runs a command and streams its output line by line. Returns the exit status. Cancels cleanly. */
    suspend fun stream(
        cmd: String,
        onOut: (String) -> Unit,
        onErr: (String) -> Unit = {},
        raw: Boolean = false,
    ): Int = if (Local.active) Local.stream(cmd, onOut, onErr) else coroutineScope {
        val ref = AtomicReference<ChannelExec?>()
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val watcher = launch(Dispatchers.IO) {
            try { awaitCancellation() } finally {
                withContext(NonCancellable) {
                    if (!finished.get()) ref.get()?.let { ch ->
                        runCatching { ch.sendSignal("INT") }
                        delay(250)
                        runCatching { ch.disconnect() }
                    }
                }
            }
        }
        try {
            withContext(Dispatchers.IO) {
                val ch = session().openChannel("exec") as ChannelExec
                ch.setCommand(if (raw) cmd else wrap(cmd))
                ch.setInputStream(null)
                val errSink = LineSink(onErr)
                ch.setErrStream(errSink, true)
                val ins = ch.inputStream
                ref.set(ch)
                ch.connect(15000)
                ins.bufferedReader(Charsets.UTF_8).use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        onOut(line)
                    }
                }
                var waited = 0
                while (!ch.isClosed && waited < 100) { Thread.sleep(50); waited++ }
                errSink.close()
                val code = ch.exitStatus
                runCatching { ch.disconnect() }
                code
            }
        } finally {
            finished.set(true)
            watcher.cancel()
        }
    }

    /** Runs a command and collects its output (stdout and stderr), with a timeout. */
    suspend fun exec(cmd: String, timeoutMs: Long = 30000): ExecResult = withTimeout(timeoutMs) {
        val out = StringBuilder()
        val err = StringBuilder()
        val code = stream(cmd, { out.appendLine(it) }, { err.appendLine(it) })
        ExecResult(code, out.toString().trimEnd(), err.toString().trimEnd())
    }

    // ---- SFTP ----
    suspend fun <T> sftp(block: (ChannelSftp) -> T): T = withContext(Dispatchers.IO) {
        val ch = session().openChannel("sftp") as ChannelSftp
        ch.connect(15000)
        try { block(ch) } finally { runCatching { ch.disconnect() } }
    }

    private fun resolve(ch: ChannelSftp, p: String): String = when {
        p == "~" || p.isBlank() -> ch.home
        p.startsWith("~/") -> ch.home.trimEnd('/') + "/" + p.removePrefix("~/")
        else -> p
    }

    suspend fun home(): String = if (Local.active) "/root" else sftp { it.home }

    suspend fun list(path: String): List<RemoteEntry> = if (Local.active) withContext(Dispatchers.IO) { Local.list(path) } else sftp { ch ->
        val dir = resolve(ch, path)
        ch.ls(dir).filterIsInstance<ChannelSftp.LsEntry>()
            .filter { it.filename != "." && it.filename != ".." }
            .map { RemoteEntry(it.filename, it.attrs.isDir, it.attrs.size, it.attrs.mTime * 1000L) }
            .sortedWith(compareByDescending<RemoteEntry> { it.isDir }.thenBy { it.name.lowercase() })
    }

    suspend fun exists(path: String): Boolean = if (Local.active) withContext(Dispatchers.IO) { Local.exists(path) } else sftp { ch -> runCatching { ch.stat(resolve(ch, path)) }.isSuccess }

    suspend fun readText(path: String, maxBytes: Int = 600_000): String? = if (Local.active) withContext(Dispatchers.IO) { Local.readText(path, maxBytes) } else sftp { ch ->
        val p = resolve(ch, path)
        val st = runCatching { ch.stat(p) }.getOrNull() ?: return@sftp null
        if (st.size > maxBytes) throw RemoteException("File is larger than ${maxBytes / 1000} KB")
        ch.get(p).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    suspend fun writeText(path: String, text: String, mkdirs: Boolean = true): Unit = if (Local.active) withContext(Dispatchers.IO) { Local.writeText(path, text) } else sftp { ch ->
        val p = resolve(ch, path)
        if (mkdirs) mkdirP(ch, p.substringBeforeLast('/', ""))
        ch.put(text.toByteArray(Charsets.UTF_8).inputStream(), p, ChannelSftp.OVERWRITE)
        Unit
    }

    private fun mkdirP(ch: ChannelSftp, dir: String) {
        if (dir.isBlank() || dir == "/") return
        if (runCatching { ch.stat(dir) }.isSuccess) return
        mkdirP(ch, dir.substringBeforeLast('/', ""))
        runCatching { ch.mkdir(dir) }
    }

    suspend fun mkdir(path: String): Unit = if (Local.active) withContext(Dispatchers.IO) { Local.mkdir(path) } else sftp { ch -> mkdirP(ch, resolve(ch, path)) }

    suspend fun remove(path: String) { if (Local.active) withContext(Dispatchers.IO) { Local.remove(path) } else exec("rm -rf " + pathArg(path)) }

    /** Shell-safe path argument that supports a leading ~ . */
    fun pathArg(p: String): String = when {
        p == "~" -> "\"\$HOME\""
        p.startsWith("~/") -> "\"\$HOME\"/" + shQuote(p.removePrefix("~/"))
        else -> shQuote(p)
    }

    // ---- binary files ----
    suspend fun fileSize(path: String): Long? =
        if (Local.active) withContext(Dispatchers.IO) { Local.hostFile(path).takeIf { it.exists() && it.isFile }?.length() }
        else sftp { ch -> runCatching { ch.stat(resolve(ch, path)).size }.getOrNull() }

    /** Copies a stream into a file on the machine, creating folders as needed. */
    suspend fun upload(path: String, input: InputStream) {
        if (Local.active) withContext(Dispatchers.IO) {
            val f = Local.hostFile(path)
            f.parentFile?.mkdirs()
            f.outputStream().use { out -> input.copyTo(out) }
        } else sftp { ch ->
            val p = resolve(ch, path)
            mkdirP(ch, p.substringBeforeLast('/', ""))
            ch.put(input, p, ChannelSftp.OVERWRITE)
        }
    }

    /** Streams a file from the machine into [out]. */
    suspend fun download(path: String, out: OutputStream) {
        if (Local.active) withContext(Dispatchers.IO) { Local.hostFile(path).inputStream().use { it.copyTo(out) } }
        else sftp { ch -> ch.get(resolve(ch, path)).use { it.copyTo(out) } }
    }

    suspend fun readBytes(path: String, maxBytes: Int): ByteArray {
        val size = fileSize(path) ?: throw RemoteException("File not found")
        if (size > maxBytes) throw RemoteException("File is larger than ${maxBytes / 1_000_000} MB")
        val bos = ByteArrayOutputStream()
        download(path, bos)
        return bos.toByteArray()
    }

    // ---- key generation ----
    data class GeneratedKey(val privatePem: String, val publicLine: String)

    fun generateKey(comment: String = "doagent"): GeneratedKey {
        val jsch = JSch()
        val kp = runCatching { KeyPair.genKeyPair(jsch, KeyPair.ED25519) }.getOrElse { KeyPair.genKeyPair(jsch, KeyPair.RSA, 3072) }
        val priv = ByteArrayOutputStream()
        kp.writePrivateKey(priv)
        val pub = ByteArrayOutputStream()
        kp.writePublicKey(pub, comment)
        return GeneratedKey(priv.toString(Charsets.UTF_8), pub.toString(Charsets.UTF_8).trim())
    }
}

/** Interactive PTY: either a plain shell (command == null) or one command attached to a terminal. */
class PtySession(private val command: String?) {
    val term = TermBuffer()
    private val _lines = MutableStateFlow<List<String>>(listOf(""))
    val lines: StateFlow<List<String>> = _lines
    private val _alive = MutableStateFlow(true)
    val alive: StateFlow<Boolean> = _alive
    private var channel: Channel? = null
    private var out: OutputStream? = null

    suspend fun run() = withContext(Dispatchers.IO) {
        if (Local.active) { runLocal(); return@withContext }
        try {
            val ses = Remote.session()
            val ch: Channel
            if (command != null) {
                val e = ses.openChannel("exec") as ChannelExec
                val prefix = Store.settings.value.shellPrefix
                e.setCommand("sh -c " + shQuote(prefix + command))
                e.setPty(true)
                e.setPtyType("xterm-256color")
                e.setPtySize(500, 40, 0, 0)
                ch = e
            } else {
                val s = ses.openChannel("shell") as com.jcraft.jsch.ChannelShell
                s.setPtyType("xterm-256color")
                s.setPtySize(500, 40, 0, 0)
                ch = s
            }
            val ins: InputStream = ch.inputStream
            out = ch.outputStream
            ch.connect(15000)
            channel = ch
            val buf = ByteArray(4096)
            var lastPush = 0L
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                term.feed(String(buf, 0, n, Charsets.UTF_8))
                val now = System.currentTimeMillis()
                // show output at once when the stream goes quiet, throttle only while data keeps pouring in
                if (ins.available() == 0 || now - lastPush > 40) { _lines.value = term.snapshot(); lastPush = now }
            }
            _lines.value = term.snapshot()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            term.feed("\r\n[${e.message ?: e}]\r\n")
            _lines.value = term.snapshot()
        } finally {
            _alive.value = false
            close()
        }
    }

    private var proc: Process? = null

    private fun runLocal() {
        try {
            val p = Local.startPty(command)
            proc = p
            out = p.outputStream
            val ins = p.inputStream
            val buf = ByteArray(4096)
            var lastPush = 0L
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                term.feed(String(buf, 0, n, Charsets.UTF_8))
                val now = System.currentTimeMillis()
                // show output at once when the stream goes quiet, throttle only while data keeps pouring in
                if (ins.available() == 0 || now - lastPush > 40) { _lines.value = term.snapshot(); lastPush = now }
            }
            _lines.value = term.snapshot()
        } catch (e: Exception) {
            term.feed("\r\n[${e.message ?: e}]\r\n")
            _lines.value = term.snapshot()
        } finally {
            _alive.value = false
            close()
        }
    }

    fun send(text: String) {
        val o = out ?: return
        Thread { runCatching { o.write(text.toByteArray(Charsets.UTF_8)); o.flush() } }.start()
    }

    fun close() {
        runCatching { channel?.disconnect() }
        runCatching { proc?.let { if (it.isAlive) it.destroyForcibly() } }
    }
}
