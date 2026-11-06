package xyz.whiledo.doagent.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import io.sigpipe.jbsdiff.Patch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import xyz.whiledo.doagent.BuildConfig
import xyz.whiledo.doagent.data.Store
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

@Serializable data class ApkInfo(val name: String, val size: Long, val sha256: String)
@Serializable data class PatchInfo(val from: Int, val name: String, val size: Long, val sha256: String)
@Serializable
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val notes: String = "",
    val apk: ApkInfo,
    val patches: List<PatchInfo> = emptyList(),
)

data class UpdateOffer(
    val manifest: UpdateManifest,
    val tag: String,
    val assetUrls: Map<String, String>,
    val patch: PatchInfo?,
) {
    val downloadBytes: Long get() = patch?.size ?: manifest.apk.size
}

enum class Phase { Idle, Checking, UpToDate, Available, Downloading, Applying, Installing, Error }

data class UpdateUi(val phase: Phase = Phase.Idle, val fraction: Float = 0f, val message: String = "")

object Updater {
    private val _offer = MutableStateFlow<UpdateOffer?>(null)
    val offer: StateFlow<UpdateOffer?> = _offer
    private val _ui = MutableStateFlow(UpdateUi())
    val ui: StateFlow<UpdateUi> = _ui
    var dismissedThisSession = false

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 30000
            setRequestProperty("User-Agent", "DoAgent/${BuildConfig.VERSION_NAME}")
            setRequestProperty("Accept", "application/json, application/octet-stream, */*")
            instanceFollowRedirects = true
        }

    private fun getText(url: String): String {
        val c = open(url)
        if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode} from ${URL(url).host}")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** Asks the Git server for the latest release and decides whether a patch or the full APK is needed. */
    suspend fun check(manual: Boolean = false): UpdateOffer? = withContext(Dispatchers.IO) {
        _ui.value = UpdateUi(Phase.Checking)
        try {
            val s = Store.settings.value
            val api = "${s.updateBase.trimEnd('/')}/api/v1/repos/${s.updateRepo}/releases/latest"
            val rel = Store.jsonCodec.parseToJsonElement(getText(api)) as kotlinx.serialization.json.JsonObject
            val tag = (rel["tag_name"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
            val assets = (rel["assets"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull {
                val o = it as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val n = (o["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
                val u = (o["browser_download_url"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
                n to u
            }.toMap()
            val manifestUrl = assets["update.json"] ?: throw IllegalStateException("Release has no update.json")
            val m = Store.jsonCodec.decodeFromString<UpdateManifest>(getText(manifestUrl))
            Store.update { it.copy(lastUpdateCheck = System.currentTimeMillis()) }
            if (m.versionCode <= BuildConfig.VERSION_CODE) {
                _offer.value = null
                _ui.value = UpdateUi(Phase.UpToDate, message = "You're on the latest version (${BuildConfig.VERSION_NAME}).")
                return@withContext null
            }
            val patch = m.patches.firstOrNull { it.from == BuildConfig.VERSION_CODE && assets.containsKey(it.name) }
            val offer = UpdateOffer(m, tag, assets, patch)
            _offer.value = offer
            _ui.value = UpdateUi(Phase.Available)
            offer
        } catch (e: Exception) {
            _ui.value = UpdateUi(if (manual) Phase.Error else Phase.Idle, message = e.message ?: "Could not check for updates")
            null
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins -> val b = ByteArray(65536); while (true) { val n = ins.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun download(url: String, dest: File, onFraction: (Float) -> Unit) {
        val c = open(url)
        if (c.responseCode !in 200..299) throw IllegalStateException("Download failed: HTTP ${c.responseCode}")
        val total = c.contentLengthLong
        c.inputStream.use { ins ->
            dest.outputStream().use { out ->
                val buf = ByteArray(65536); var done = 0L
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) onFraction(done.toFloat() / total)
                }
            }
        }
    }

    /** Downloads the patch (or the full APK as a fallback), rebuilds the new APK and verifies it. */
    suspend fun prepare(ctx: Context, offer: UpdateOffer): File? = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val target = File(dir, offer.manifest.apk.name)
        try {
            var usedPatch = false
            if (offer.patch != null) {
                try {
                    _ui.value = UpdateUi(Phase.Downloading, 0f, "Downloading patch")
                    val pf = File(dir, offer.patch.name)
                    download(offer.assetUrls.getValue(offer.patch.name), pf) { _ui.value = UpdateUi(Phase.Downloading, it, "Downloading patch") }
                    if (sha256(pf) != offer.patch.sha256) throw IllegalStateException("Patch checksum mismatch")
                    _ui.value = UpdateUi(Phase.Applying, 0f, "Applying patch")
                    val old = File(ctx.applicationInfo.sourceDir).readBytes()
                    target.outputStream().use { Patch.patch(old, pf.readBytes(), it) }
                    if (sha256(target) != offer.manifest.apk.sha256) throw IllegalStateException("Patched APK checksum mismatch")
                    usedPatch = true
                } catch (e: Exception) {
                    target.delete()
                }
            }
            if (!usedPatch) {
                _ui.value = UpdateUi(Phase.Downloading, 0f, "Downloading full APK")
                download(offer.assetUrls[offer.manifest.apk.name] ?: throw IllegalStateException("APK asset missing"), target) {
                    _ui.value = UpdateUi(Phase.Downloading, it, "Downloading full APK")
                }
                if (sha256(target) != offer.manifest.apk.sha256) throw IllegalStateException("APK checksum mismatch")
            }
            target
        } catch (e: Exception) {
            _ui.value = UpdateUi(Phase.Error, message = e.message ?: "Update failed")
            null
        }
    }

    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun install(ctx: Context, apk: File) {
        _ui.value = UpdateUi(Phase.Installing, message = "Waiting for Android to install")
        val pi = ctx.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        pi.openSession(id).use { s ->
            apk.inputStream().use { ins ->
                s.openWrite("base.apk", 0, apk.length()).use { out -> ins.copyTo(out); s.fsync(out) }
            }
            val intent = Intent(ctx, InstallResultReceiver::class.java).setPackage(ctx.packageName)
            val pending = PendingIntent.getBroadcast(ctx, id, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            s.commit(pending.intentSender)
        }
    }

    internal fun reportInstall(message: String, error: Boolean) {
        _ui.value = UpdateUi(if (error) Phase.Error else Phase.Installing, message = message)
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val i = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                if (i != null) context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.reportInstall("Installed", false)
            else -> Updater.reportInstall(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Install failed ($status)", true)
        }
    }
}
