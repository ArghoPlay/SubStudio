package com.example.data.whisper

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.LumaPlayApplication
import com.example.MainActivity
import com.example.R
import com.example.data.local.GenerationStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class SubtitleTranscriptionService : Service() {

    companion object {
        private const val CHANNEL_ID = "subtitle_transcription"
        private const val NOTIFICATION_ID = 4101
        private const val RESULT_NOTIFICATION_ID = 4102
        private const val ACTION_START = "com.example.action.START_TRANSCRIPTION_SERVICE"
        private const val ACTION_PAUSE = "com.example.action.PAUSE_TRANSCRIPTION"

        fun start(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, SubtitleTranscriptionService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = (application as LumaPlayApplication).container.subtitleGenerationManager

        if (intent?.action == ACTION_PAUSE) {
            manager.pauseGeneration()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val initialProgress = manager.progress.value
        val initialNotification = buildProgressNotification(
            title = initialProgress?.videoTitle?.ifBlank { null } ?: getString(R.string.app_name),
            detail = initialProgress?.stageLabel ?: "Preparing audio transcription…",
            current = initialProgress?.currentChunk ?: 0,
            total = initialProgress?.totalChunks ?: 0
        )

        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotification, fgType)

        if (observerJob == null) {
            observerJob = serviceScope.launch {
                manager.progress.collectLatest { progress ->
                    if (progress == null) {
                        ServiceCompat.stopForeground(
                            this@SubtitleTranscriptionService,
                            ServiceCompat.STOP_FOREGROUND_REMOVE
                        )
                        stopSelf()
                        return@collectLatest
                    }

                    when (progress.status) {
                        GenerationStatus.IN_PROGRESS -> {
                            val notification = buildProgressNotification(
                                title = "Transcribing ${progress.videoTitle}",
                                detail = progress.stageLabel,
                                current = progress.currentChunk,
                                total = progress.totalChunks
                            )
                            notifyIfPermitted(NOTIFICATION_ID, notification)
                        }
                        GenerationStatus.COMPLETED -> {
                            postCompletionNotification(
                                title = "Subtitles ready",
                                text = "${progress.videoTitle} saved locally."
                            )
                            ServiceCompat.stopForeground(
                                this@SubtitleTranscriptionService,
                                ServiceCompat.STOP_FOREGROUND_REMOVE
                            )
                            stopSelf()
                        }
                        GenerationStatus.PAUSED -> {
                            postCompletionNotification(
                                title = "Transcription paused",
                                text = "${progress.videoTitle} (${progress.currentChunk}/${progress.totalChunks} segments saved)"
                            )
                            ServiceCompat.stopForeground(
                                this@SubtitleTranscriptionService,
                                ServiceCompat.STOP_FOREGROUND_REMOVE
                            )
                            stopSelf()
                        }
                        GenerationStatus.ERROR -> {
                            postCompletionNotification(
                                title = "Transcription stopped",
                                text = progress.errorMessage ?: "Saved completed segments locally."
                            )
                            ServiceCompat.stopForeground(
                                this@SubtitleTranscriptionService,
                                ServiceCompat.STOP_FOREGROUND_REMOVE
                            )
                            stopSelf()
                        }
                        GenerationStatus.IDLE -> Unit
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        handleTimeout()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleTimeout()
    }

    private fun handleTimeout() {
        val manager = (application as LumaPlayApplication).container.subtitleGenerationManager
        manager.pauseGeneration()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Subtitle Generation",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows progress while generating subtitles in the background"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildProgressNotification(
        title: String,
        detail: String,
        current: Int,
        total: Int
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = Intent(this, SubtitleTranscriptionService::class.java).apply {
            action = ACTION_PAUSE
        }
        val pausePending = PendingIntent.getService(
            this,
            1,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val indeterminate = total <= 0
        val percent = if (total > 0) ((current * 100f) / total).toInt().coerceIn(0, 100) else 0
        val progressText = if (total > 0) "$current/$total ($percent%) · $detail" else detail

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_subtitles)
            .setContentTitle(title)
            .setContentText(progressText)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(contentPending)
            .setProgress(total.coerceAtLeast(1), current.coerceAtLeast(0), indeterminate)
            .addAction(0, "Pause", pausePending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun postCompletionNotification(title: String, text: String) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            2,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_subtitles)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(contentPending)
            .build()

        notifyIfPermitted(RESULT_NOTIFICATION_ID, notification)
    }

    private fun notifyIfPermitted(id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        NotificationManagerCompat.from(this).notify(id, notification)
    }
}
