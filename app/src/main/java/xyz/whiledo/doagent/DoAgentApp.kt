package xyz.whiledo.doagent

import android.app.Application
import xyz.whiledo.doagent.chat.Chat
import xyz.whiledo.doagent.data.Store

class DoAgentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        xyz.whiledo.doagent.core.Local.init(this)
        Chat.init(this)
        // previews are cached copies of remote files; drop anything older than a day
        Thread { runCatching { java.io.File(cacheDir, "view").listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.deleteRecursively() } } }.start()
    }
}
