package com.shahaabapps.obscura.similar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.shahaabapps.obscura.MainActivity
import com.shahaabapps.obscura.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps the app alive while Find similar reads the vault in the background, with a progress
 * notification and a Stop button. The notification never shows file names, and is hidden on
 * the lock screen.
 */
@AndroidEntryPoint
class SimilarService : Service() {

    @Inject
    lateinit var indexer: SimilarIndexer

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var following = false
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Reading photos", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while Obscura reads your photos and videos for Find similar and search"
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_STOP) {
            indexer.stop()
            // Nothing running (the app was restarted under the notification, say): go now.
            if (!indexer.progress.value.running) stopSelf(startId)
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(indexer.progress.value),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (following) {
            // Over before this start arrived, so the follower below has nothing more to hear.
            if (!indexer.progress.value.running) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        following = true
        scope.launch {
            indexer.progress
                .distinctUntilChangedBy { Triple(it.done, it.total, it.running) }
                // Android drops updates past about five a second; twice a second is plenty.
                .conflate()
                .collect { progress ->
                    if (!progress.running) {
                        ServiceCompat.stopForeground(this@SimilarService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        // Only if no newer start arrived: a new run keeps its notification.
                        stopSelf(lastStartId)
                    } else {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(progress))
                        kotlinx.coroutines.delay(500)
                    }
                }
        }
        return START_NOT_STICKY
    }

    /** Android 15+ limits data-sync services to 6 hours a day; stop cleanly if we hit it. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        indexer.stop()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(progress: SimilarIndexer.Progress): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SimilarService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val percent = if (progress.total == 0) 0 else progress.done * 100 / progress.total
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_seal)
            .setContentTitle("Reading photos for search")
            .setContentText("%,d of %,d · vault stays open until done".format(progress.done, progress.total))
            .setProgress(100, percent, progress.total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        private const val CHANNEL = "similar"
        private const val NOTIFICATION_ID = 44
        private const val ACTION_STOP = "com.shahaabapps.obscura.similar.STOP"
    }
}
