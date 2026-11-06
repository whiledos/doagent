package xyz.whiledo.doagent.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import xyz.whiledo.doagent.R

/** Keeps the process alive while an agent run is streaming in the background. */
class RunService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Agent runs", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_do)
            .setContentTitle("DoAgent is working")
            .setContentText("An agent run is in progress")
            .setOngoing(true)
            .build()
        runCatching {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "runs"
        fun start(ctx: Context) {
            runCatching { ctx.startForegroundService(Intent(ctx, RunService::class.java)) }
        }
        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, RunService::class.java)) }
        }
    }
}
