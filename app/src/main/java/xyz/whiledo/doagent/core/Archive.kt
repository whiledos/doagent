package xyz.whiledo.doagent.core

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

data class ArcEntry(val name: String, val size: Long, val isDir: Boolean)

/** Reads zip and tar(.gz) archives from a local cache file. Entries are never extracted outside their target folder. */
object Archive {
    private const val MAX_ENTRIES = 100_000
    private const val MAX_TOTAL = 4L * 1024 * 1024 * 1024

    fun isZip(name: String) = name.lowercase().substringAfterLast('.') in setOf("zip", "jar", "apk", "aar", "docx", "xlsx", "pptx", "odt", "epub")
    fun isTar(name: String): Boolean { val n = name.lowercase(); return n.endsWith(".tar") || n.endsWith(".tar.gz") || n.endsWith(".tgz") }
    fun isArchive(name: String) = isZip(name) || isTar(name)

    private fun tarStream(file: File, name: String): TarArchiveInputStream {
        val raw = BufferedInputStream(file.inputStream())
        val n = name.lowercase()
        return TarArchiveInputStream(if (n.endsWith(".gz") || n.endsWith(".tgz")) GzipCompressorInputStream(raw) else raw)
    }

    fun list(file: File, name: String): List<ArcEntry> {
        val out = ArrayList<ArcEntry>()
        if (isZip(name)) {
            ZipFile(file).use { z ->
                val en = z.entries()
                while (en.hasMoreElements() && out.size < MAX_ENTRIES) { val e = en.nextElement(); out += ArcEntry(e.name, e.size, e.isDirectory) }
            }
        } else tarStream(file, name).use { tar ->
            while (out.size < MAX_ENTRIES) { val e = tar.nextEntry ?: break; out += ArcEntry(e.name, e.size, e.isDirectory) }
        }
        return out
    }

    fun readEntry(file: File, name: String, entry: String, maxBytes: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        fun copy(ins: InputStream) {
            val buf = ByteArray(32768); var total = 0
            while (true) { val n = ins.read(buf); if (n < 0) break; total += n; if (total > maxBytes) throw RemoteException("Entry is larger than ${maxBytes / 1_000_000} MB"); bos.write(buf, 0, n) }
        }
        if (isZip(name)) ZipFile(file).use { z -> z.getEntry(entry)?.let { z.getInputStream(it).use(::copy) } ?: throw RemoteException("Entry not found") }
        else tarStream(file, name).use { tar ->
            while (true) { val e = tar.nextEntry ?: throw RemoteException("Entry not found"); if (e.name == entry) { copy(tar); break } }
        }
        return bos.toByteArray()
    }

    /** Safe relative path for an entry, or null when it would escape the target folder. */
    fun safePath(entry: String): String? {
        val parts = entry.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." } || entry.startsWith("/")) return null
        return parts.joinToString("/")
    }

    /** Streams every file entry to [sink]; returns the number extracted. Skips unsafe paths and stops at size limits. */
    suspend fun extractAll(file: File, name: String, sink: suspend (relativePath: String, data: InputStream) -> Unit): Int {
        var count = 0; var total = 0L
        if (isZip(name)) {
            ZipFile(file).use { z ->
                val en = z.entries()
                while (en.hasMoreElements() && count < MAX_ENTRIES) {
                    val e = en.nextElement()
                    if (e.isDirectory) continue
                    val rel = safePath(e.name) ?: continue
                    total += maxOf(e.size, 0); if (total > MAX_TOTAL) throw RemoteException("Archive is too large to extract")
                    z.getInputStream(e).use { sink(rel, it) }; count++
                }
            }
        } else tarStream(file, name).use { tar ->
            while (count < MAX_ENTRIES) {
                val e = tar.nextEntry ?: break
                if (e.isDirectory || !e.isFile) continue
                val rel = safePath(e.name) ?: continue
                total += maxOf(e.size, 0); if (total > MAX_TOTAL) throw RemoteException("Archive is too large to extract")
                sink(rel, object : InputStream() {
                    override fun read(): Int = tar.read()
                    override fun read(b: ByteArray, off: Int, len: Int): Int = tar.read(b, off, len)
                    override fun close() {}
                }); count++
            }
        }
        return count
    }
}
