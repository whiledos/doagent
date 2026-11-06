package xyz.whiledo.doagent

import android.app.Application
import xyz.whiledo.doagent.chat.Chat
import xyz.whiledo.doagent.data.Store

class DoAgentApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Chat.init(this)
    }
}
