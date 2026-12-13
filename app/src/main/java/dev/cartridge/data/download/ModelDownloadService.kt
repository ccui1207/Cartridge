package dev.cartridge.data.download

import dev.cartridge.localized
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class ModelDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val coordinator by lazy { DownloadCoordinator.get(this) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var observer: Job? = null
    private var update: Job? = null
    private var lastStart = 0
    private var finished = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        finished = false
        if (intent?.action == ACTION_CANCEL) {
            coordinator.cancelFromNotification(intent.getLongExtra(EXTRA_REQUEST, Long.MIN_VALUE))
            finishIfIdle()
            return START_NOT_STICKY
        }

        createChannel()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(coordinator.notification.value), type)
        } catch (exception: RuntimeException) {
            coordinator.serviceStopped(exception.localizedMessage ?: localized("无法启动后台下载", "Could not start background download"))
            finish()
            return START_NOT_STICKY
        }
        coordinator.serviceStarted()
        if (observer == null) {
            observer = scope.launch {
                coordinator.notification.collect { current ->
                    if (current == null) {
                        finishIfIdle()
                    } else if (update == null) {
                        update = launch {
                            delay(NOTIFICATION_INTERVAL_MS)
                            update = null
                            coordinator.notification.value?.let { state ->
                                // Android still runs the foreground service if notification permission is denied.
                                runCatching { notifications.notify(NOTIFICATION_ID, notification(state)) }
                            }
                        }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        coordinator.serviceStopped(localized("后台下载已达到系统时限", "Background download reached the system time limit"))
        finish()
    }

    override fun onDestroy() {
        if (!finished) coordinator.serviceStopped(localized("后台下载已停止", "Background download stopped"))
        scope.cancel()
        super.onDestroy()
    }

    private fun finishIfIdle() {
        if (coordinator.notification.value == null) finish()
    }

    private fun finish() {
        if (finished) return
        finished = true
        update?.cancel()
        update = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(lastStart)
    }

    private fun createChannel() {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, localized("模型下载", "Model downloads"), NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
    }

    private fun notification(state: DownloadNotificationState?): Notification {
        val percent = state?.filePercent
        val content = buildList {
            if (state == null) add(localized("正在准备", "Preparing…"))
            else {
                add("${state.index}/${state.total}")
                if (percent != null) add("$percent%")
                if (state.mirrorLabel.isNotBlank()) add(state.mirrorLabel)
                if (state.bytesPerSecond > 0L) add(rate(state.bytesPerSecond))
            }
        }.joinToString(" · ")
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(localized("正在下载模型", "Downloading model"))
            .setContentText(content)
            .setProgress(100, percent ?: 0, percent == null)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (state != null) {
            val cancel = Intent(this, ModelDownloadService::class.java)
                .setAction(ACTION_CANCEL)
                .setData(Uri.parse("cartridge://download/${state.requestId}"))
                .putExtra(EXTRA_REQUEST, state.requestId)
            val pending = PendingIntent.getService(this, 0, cancel, PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, localized("取消", "Cancel"), pending)
        }
        return builder.build()
    }

    private fun rate(bytesPerSecond: Long): String = when {
        bytesPerSecond >= 1_048_576 -> String.format(Locale.ROOT, "%.1f MB/s", bytesPerSecond / 1_048_576.0)
        bytesPerSecond >= 1_024 -> String.format(Locale.ROOT, "%.1f KB/s", bytesPerSecond / 1_024.0)
        else -> "$bytesPerSecond B/s"
    }

    companion object {
        private const val CHANNEL_ID = "model_downloads"
        private const val NOTIFICATION_ID = 41
        private const val NOTIFICATION_INTERVAL_MS = 500L
        private const val ACTION_CANCEL = "dev.cartridge.action.CANCEL_MODEL_DOWNLOAD"
        private const val EXTRA_REQUEST = "request_id"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, ModelDownloadService::class.java))
        }
    }
}
