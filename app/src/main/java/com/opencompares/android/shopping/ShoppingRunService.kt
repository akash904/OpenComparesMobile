package com.opencompares.android.shopping

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.opencompares.android.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Keeps the app running while a shopping run (searching the sites, filling carts) goes on with
 * the app out of sight. Without it Android, and Samsung's app sleeping in particular, may stop
 * an app that holds several web pages and shows nothing. The notification says what the run is
 * doing and can stop it.
 */
class ShoppingRunService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var collector: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Log.i(TAG, "Stop pressed in the run's notification")
            stopRequests.tryEmit(Unit)
            return START_NOT_STICKY
        }
        makeChannel()
        val notification = build(status.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        collector?.cancel()
        collector = scope.launch {
            val manager = getSystemService(NotificationManager::class.java)
            status.collect { manager.notify(NOTIFICATION_ID, build(it)) }
        }
        return START_NOT_STICKY
    }

    /** Android 15 limits how long these may run each day; a run never comes close, but stop if it does. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopRequests.tryEmit(Unit)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        // The run's last status update may have posted the notification again after Android took
        // the service's one down, leaving "shopping for you" up for good: take that one down too.
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    /**
     * The runs' channel. Samsung hides a silent (low importance) notification's buttons, Stop
     * among them, so it is a default one that makes no sound and doesn't vibrate. A channel's
     * importance can't be raised once made, so the old silent one is replaced.
     */
    private fun makeChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel(OLD_CHANNEL_ID)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Shopping runs", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Shows what the app is doing while it searches sites and fills carts, with a Stop button."
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    private fun build(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, ShoppingRunService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val firstLine = text.lineSequence().firstOrNull().orEmpty().ifEmpty { "Working…" }
        return builder
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Open Compares is shopping for you")
            .setContentText(firstLine)
            .setStyle(Notification.BigTextStyle().bigText(text.ifEmpty { "Working…" }))
            .setContentIntent(openApp)
            .addAction(
                Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Stop", stop).build()
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val TAG = "OCShop"
        private const val CHANNEL_ID = "shopping_run_alert"
        /** The first, silent channel, whose notifications Samsung shows without their Stop button. */
        private const val OLD_CHANNEL_ID = "shopping_run"
        private const val NOTIFICATION_ID = 4202
        private const val ACTION_STOP = "com.opencompares.android.STOP_RUN"

        /** What the run is doing, shown in the notification. */
        val status = MutableStateFlow("")

        private val stopRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

        /** The notification's Stop button was pressed. */
        val stops: SharedFlow<Unit> = stopRequests.asSharedFlow()

        /** Starts while the app is on screen; Android refuses a start from the background, which is then skipped. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ShoppingRunService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "couldn't start the run notification: $e")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ShoppingRunService::class.java))
        }
    }
}
