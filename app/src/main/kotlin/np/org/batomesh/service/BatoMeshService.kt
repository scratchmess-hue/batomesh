package np.org.batomesh.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import np.org.batomesh.BatoMeshApp
import np.org.batomesh.MainActivity
import np.org.batomesh.R

class BatoMeshService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as BatoMeshApp
        if (intent?.action == ACTION_STOP) {
            app.transportManager.stopMesh()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(
            cachedCount = app.repository.packets.value.size,
            peersSeen = app.transportManager.bleTransport.peers.value.size,
            relayedToday = app.repository.relayedTodayCount.value
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        app.transportManager.startMesh()

        scope.launch {
            combine(
                app.repository.packets,
                app.transportManager.bleTransport.peers,
                app.repository.relayedTodayCount
            ) { pkts, peers, relayed ->
                Triple(pkts.size, peers.size, relayed)
            }.collect { (cached, peers, relayed) ->
                val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                mgr.notify(NOTIFICATION_ID, buildNotification(cached, peers, relayed))
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.mesh_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.mesh_channel_desc)
                setShowBadge(false)
            }
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(cachedCount: Int, peersSeen: Int, relayedToday: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = "BatoMesh Active • $cachedCount Alerts Cached • $peersSeen Peers • $relayedToday Relayed Today"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.mesh_active_title))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "batomesh_relay_channel"
        const val NOTIFICATION_ID = 4701
        const val ACTION_START = "np.org.batomesh.ACTION_START"
        const val ACTION_STOP = "np.org.batomesh.ACTION_STOP"

        fun start(context: Context) {
            val i = Intent(context, BatoMeshService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }

        fun stop(context: Context) {
            val i = Intent(context, BatoMeshService::class.java).apply { action = ACTION_STOP }
            context.startService(i)
        }
    }
}
