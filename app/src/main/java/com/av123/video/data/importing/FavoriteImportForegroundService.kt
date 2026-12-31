package com.av123.video.data.importing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.av123.video.MainActivity
import com.av123.video.R
import com.av123.video.VideoHubApp
import com.av123.video.ui.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 收藏列表后台导入保活前台服务（`dataSync`）：
 * - 仅在导入任务处于 [ImportTaskStatus.RUNNING] 时运行，暂停/完成/取消后立即移除通知并退出；
 * - 使用 `IMPORTANCE_LOW` 静默通知渠道 + 隐私中性文案（不展示编号、标题、收藏夹名或站点）；
 * - 适配 Android 15+ `dataSync` 时长上限：收到 [onTimeout] 时优雅暂停任务并退出。
 */
class FavoriteImportForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var lastProcessed: Int = -1
    private var lastTotal: Int = -1
    private var lastNotifyAtMs: Long = 0L

    private val notificationManager: NotificationManager by lazy {
        getSystemService(NotificationManager::class.java)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                appContainer()?.favoriteImportManager?.pause()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
        }

        val container = appContainer()
        val current = container?.favoriteImportManager?.task?.value
        // startForegroundService 启动后必须立刻调用 startForeground，避免 ANR/异常
        startForegroundWithDataSync(
            processed = current?.processedCount ?: 0,
            total = current?.totalCount ?: 0
        )
        if (current == null || !current.isRunning) {
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }
        lastProcessed = current.processedCount
        lastTotal = current.totalCount
        lastNotifyAtMs = System.currentTimeMillis()
        ensureObservingTask()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLog.w(TAG, "dataSync 导入前台服务达到系统时长上限，自动暂停导入任务")
        appContainer()?.favoriteImportManager?.pause(FavoriteImportManager.REASON_INTERRUPTED)
        stopForegroundAndSelf()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureObservingTask() {
        if (observerJob?.isActive == true) return
        val manager = appContainer()?.favoriteImportManager ?: return
        observerJob = serviceScope.launch {
            manager.task.collect { task ->
                if (task == null || !task.isRunning) {
                    stopForegroundAndSelf()
                    return@collect
                }
                val now = System.currentTimeMillis()
                val changed = task.processedCount != lastProcessed || task.totalCount != lastTotal
                if (changed && (now - lastNotifyAtMs >= NOTIFY_THROTTLE_MS || task.processedCount == task.totalCount)) {
                    lastProcessed = task.processedCount
                    lastTotal = task.totalCount
                    lastNotifyAtMs = now
                    notificationManager.notify(
                        NOTIFICATION_ID,
                        buildNotification(task.processedCount, task.totalCount)
                    )
                }
            }
        }
    }

    private fun startForegroundWithDataSync(processed: Int, total: Int) {
        startForeground(
            NOTIFICATION_ID,
            buildNotification(processed, total),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    private fun stopForegroundAndSelf() {
        observerJob?.cancel()
        observerJob = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.favorite_import_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.favorite_import_notification_channel_desc)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(processed: Int, total: Int): Notification {
        val title = getString(R.string.favorite_import_notification_title)
        val contentText = if (total > 0) {
            getString(R.string.favorite_import_notification_progress, processed, total)
        } else {
            getString(R.string.favorite_import_notification_preparing)
        }

        val openFavoritesIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_FAVORITES, true)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_FAVORITES,
            openFavoritesIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, FavoriteImportForegroundService::class.java).apply {
            action = ACTION_PAUSE
        }
        val pausePendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_PAUSE,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val publicVersion = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setSilent(true)
            .setShowWhen(false)
            .build()

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentPendingIntent)
            .setProgress(total.coerceAtLeast(1), processed.coerceIn(0, total.coerceAtLeast(1)), total <= 0)
            .addAction(
                0,
                getString(R.string.favorite_import_pause),
                pausePendingIntent
            )
            .setPublicVersion(publicVersion)
            .build()
    }

    private fun appContainer() = (application as? VideoHubApp)?.let {
        runCatching { it.container }.getOrNull()
    }

    companion object {
        private const val TAG = "FavImportFgService"
        private const val CHANNEL_ID = "favorite_import_background_channel"
        private const val NOTIFICATION_ID = 4211
        private const val REQUEST_CODE_OPEN_FAVORITES = 4212
        private const val REQUEST_CODE_PAUSE = 4213
        private const val NOTIFY_THROTTLE_MS = 1_000L

        const val ACTION_START_OR_SYNC = "com.av123.video.action.FAVORITE_IMPORT_SYNC"
        const val ACTION_PAUSE = "com.av123.video.action.FAVORITE_IMPORT_PAUSE"
        const val ACTION_STOP = "com.av123.video.action.FAVORITE_IMPORT_STOP"

        fun startOrSync(context: Context) {
            val intent = Intent(context, FavoriteImportForegroundService::class.java).apply {
                action = ACTION_START_OR_SYNC
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { error ->
                AppLog.w(TAG, "启动后台导入前台服务失败: ${error.message}")
            }
        }
    }
}
