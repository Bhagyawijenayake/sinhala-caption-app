package app.sinhalacaptions

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.PowerManager
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Holds the open project for as long as the app's process lives, not only while its window is open. */
class AkuruApp : Application() {
    val studio by lazy { Studio(this) }
}

/**
 * Keeps Android from pausing the app while captions or a video are being made and the person is in another app.
 * The work itself is in [Studio]. This only shows its progress as a notification.
 */
class WorkService : Service() {
    private val scope = MainScope()
    private var watching: Job? = null
    /** The newest start. Stopping with it leaves the service alone if yet another start is already on its way. */
    private var latest = 0
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val studio = (application as AkuruApp).studio
        // Android refuses this if the person has already left the app. The work then goes on without the notification.
        runCatching {
            startForeground(WORKING, Notices.working(this, studio.busy ?: Busy("Finishing", null)), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }
        latest = startId
        // The work can have been stopped before Android got here.
        if (studio.busy == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (awake == null) awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "akuru:work").apply { acquire(6 * 60 * 60 * 1000L) }
        if (watching == null) watching = scope.launch {
            snapshotFlow { studio.busy }.collect { busy ->
                if (busy == null) stopSelf(latest)
                else getSystemService(NotificationManager::class.java).notify(WORKING, Notices.working(this@WorkService, busy))
            }
        }
        // After Android ends the whole process, the work is picked up when the app is opened again.
        return START_NOT_STICKY
    }

    /** Android 15 and newer allow six hours a day, and stop the app by force if it does not listen. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        awake?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        private const val WORKING = 1

        /**
         * Called while the app is on screen. If Android refuses, the work still runs, but may pause in the background.
         * This is a plain start on purpose: after startForegroundService, Android closes the app if a slow phone needs
         * too long to get to [onStartCommand].
         */
        fun start(context: Context) {
            runCatching { context.startService(Intent(context, WorkService::class.java)) }
        }
    }
}

/** What the app is busy with. [percent] is null when it can't be known. */
data class Busy(val text: String, val percent: Int?)

object Notices {
    private const val RESULT = 2

    private fun builder(context: Context, channel: String): Notification.Builder {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel("work", "Work in progress", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel("done", "Finished work", NotificationManager.IMPORTANCE_DEFAULT),
        ))
        val open = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_notice).setColor(0xFFFF6B35.toInt())
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
    }

    fun working(context: Context, busy: Busy): Notification = builder(context, "work")
        .setContentTitle(busy.text).setOngoing(true).setOnlyAlertOnce(true)
        .setProgress(100, busy.percent ?: 0, busy.percent == null).build()

    fun finished(context: Context, text: String) = context.getSystemService(NotificationManager::class.java)
        .notify(RESULT, builder(context, "done").setContentTitle(text).setAutoCancel(true).build())

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(RESULT)
}
