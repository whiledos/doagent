package xyz.whiledo.doagent

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import xyz.whiledo.doagent.ui.DoAgentRoot

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        runCatching { notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        xyz.whiledo.doagent.ui.SharedInbox.handle(this, intent)
        setContent { DoAgentRoot() }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        xyz.whiledo.doagent.ui.SharedInbox.handle(this, intent)
    }
}
