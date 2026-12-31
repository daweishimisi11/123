package com.av123.video.data.playback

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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 后台下载保活前台服务（`dataSync`）：
 * - 仅在存在至少 1 个 `DOWNLOADING` 活跃任务时运行，全部暂停/完成/失败/取消后立即移除通知并退出；
 * - 使用 `IMPORTANCE_LOW` 静默通知渠道 + 隐私中性文案（不展示标题、编号或站点信息）；
 * - 适配 Android 15+ `dataSync` 时长上限：收到 [onTimeout] 时优雅暂停全部任务并退出。
 */
class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var lastSummary: DownloadNotificationSummary? = null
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
            ACTION_PAUSE_ALL -> {
                appContainer()?.pauseAllActiveDownloads()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
        }

        val container = appContainer()
        if (container == null) {
            startForegroundWithDataSync(
                DownloadNotificationSummary(activeCount = 1, progressPercent = null)
            )
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val currentSummary = summarizeActiveDownloads(
            hlsTasks = container.offlineDownloadManager.tasks.value,
            mp4Tasks = container.mp4DownloadManager.tasks.value
        )
        // startForegroundService 启动后必须立刻调用 startForeground，避免 ANR/异常
        startForegroundWithDataSync(
            currentSummary ?: DownloadNotificationSummary(activeCount = 1, progressPercent = null)
        )
        if (currentSummary == null) {
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }
        lastSummary = currentSummary
        lastNotifyAtMs = System.currentTimeMillis()
        ensureObservingTasks()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLog.w(TAG, "dataSync 前台服务达到系统时长上限，自动暂停全部活跃下载任务")
        appContainer()?.pauseAllActiveDownloads()
        stopForegroundAndSelf()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureObservingTasks() {
        if (observerJob?.isActive == true) return
        val container = appContainer() ?: return
        observerJob = serviceScope.launch {
            combine(
                container.offlineDownloadManager.tasks,
                container.mp4DownloadManager.tasks
            ) { hls, mp4 ->
                summarizeActiveDownloads(hls, mp4)
            }.collect { summary ->
                if (summary == null) {
                    stopForegroundAndSelf()
                    return@collect
                }
                val now = System.currentTimeMillis()
                if (shouldEmitDownloadNotificationUpdate(
                        previous = lastSummary,
                        current = summary,
                        lastEmitAtMs = lastNotifyAtMs,
                        nowMs = now,
                        minIntervalMs = NOTIFY_THROTTLE_MS
                    )
                ) {
                    lastSummary = summary
                    lastNotifyAtMs = now
                    notificationManager.notify(NOTIFICATION_ID, buildNotification(summary))
                }
            }
        }
    }

    private fun startForegroundWithDataSync(summary: DownloadNotificationSummary) {
        val notification = buildNotification(summary)
        startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    private fun stopForegroundAndSelf() {
        observerJob?.cancel()
        observerJob = null
        lastSummary = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.download_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.download_notification_channel_desc)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(summary: DownloadNotificationSummary): Notification {
        val title = getString(R.string.download_notification_title, summary.activeCount)
        val contentText = summary.progressPercent?.let {
            getString(R.string.download_notification_progress_percent, it)
        } ?: getString(R.string.download_notification_progress_preparing)

        val openDownloadsIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_DOWNLOADS, true)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_DOWNLOADS,
            openDownloadsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseAllIntent = Intent(this, DownloadForegroundService::class.java).apply {
            action = ACTION_PAUSE_ALL
        }
        val pauseAllPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_PAUSE_ALL,
            pauseAllIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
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
            .setProgress(100, summary.progressPercent ?: 0, summary.progressPercent == null)
            .addAction(
                0,
                getString(R.string.download_notification_pause_all),
                pauseAllPendingIntent
            )

        // 锁屏公共版本同样只保留中性进度摘要，避免任何敏感内容外露
        val publicVersion = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setSilent(true)
            .setShowWhen(false)
            .build()

        return builder
            .setPublicVersion(publicVersion)
            .build()
    }

    private fun appContainer() = (application as? VideoHubApp)?.let {
        runCatching { it.container }.getOrNull()
    }

    companion object {
        private const val TAG = "DownloadFgService"
        private const val CHANNEL_ID = "download_background_channel"
        private const val NOTIFICATION_ID = 4201
        private const val REQUEST_CODE_OPEN_DOWNLOADS = 4202
        private const val REQUEST_CODE_PAUSE_ALL = 4203
        private const val NOTIFY_THROTTLE_MS = 1_000L

        const val ACTION_START_OR_SYNC = "com.av123.video.action.DOWNLOAD_SERVICE_SYNC"
        const val ACTION_PAUSE_ALL = "com.av123.video.action.DOWNLOAD_SERVICE_PAUSE_ALL"
        const val ACTION_STOP = "com.av123.video.action.DOWNLOAD_SERVICE_STOP"

        fun startOrSync(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_START_OR_SYNC
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { error ->
                // 极少数后台受限场景可能抛 ForegroundServiceStartNotAllowedException，避免崩溃
                AppLog.w(TAG, "启动后台下载前台服务失败: ${error.message}")
            }
        }
    }
}
