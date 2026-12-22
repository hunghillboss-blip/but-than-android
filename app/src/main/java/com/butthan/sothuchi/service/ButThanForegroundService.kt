package com.butthan.sothuchi.service

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.butthan.sothuchi.ButThanApp
import com.butthan.sothuchi.MainActivity
import com.butthan.sothuchi.R
import com.butthan.sothuchi.VoiceCaptureActivity
import com.butthan.sothuchi.data.ButThanPrefs
import com.butthan.sothuchi.speech.WakeWordEngine

class ButThanForegroundService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: ButThanPrefs
    private var wakeWordEngine: WakeWordEngine? = null

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        activeInstance = this
        prefs = ButThanPrefs(this)
        wakeWordEngine = WakeWordEngine(
            context = this,
            onWakeDetected = {
                mainHandler.post {
                    vibrateShort()
                    launchVoiceCapture(speakGreeting = true)
                }
            },
            onStatusChanged = { msg ->
                liveWakeStatus = msg
                onWakeStatusListener?.invoke(msg)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isServiceRunning = true
        activeInstance = this

        if (intent?.action == ACTION_STOP_ALL) {
            wakeWordEngine?.stop()
            stopSelf()
            return START_NOT_STICKY
        }

        val hasMicPerm = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!prefs.wakeWordEnabled || !hasMicPerm) {
            wakeWordEngine?.stop()
            stopSelf()
            return START_NOT_STICKY
        }

        promoteForeground()
        wakeWordEngine?.start()
        return START_STICKY
    }

    private fun promoteForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val speakIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, VoiceCaptureActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(VoiceCaptureActivity.EXTRA_SPEAK_GREETING, false)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, ButThanApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic_logo)
            .setContentTitle("Bút Thần đang lắng nghe")
            .setContentText("Gọi \"Hey Bút Thần\" hoặc \"Bút Thần ơi\" để đọc chi tiêu")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Đọc chi tiêu", speakIntent)
            .build()
    }

    private fun launchVoiceCapture(speakGreeting: Boolean) {
        val captureIntent = Intent(this, VoiceCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(VoiceCaptureActivity.EXTRA_SPEAK_GREETING, speakGreeting)
        }
        runCatching { startActivity(captureIntent) }
    }

    private fun vibrateShort() {
        val v = getSystemService(Vibrator::class.java) ?: return
        runCatching {
            v.vibrate(VibrationEffect.createOneShot(90L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    override fun onDestroy() {
        isServiceRunning = false
        if (activeInstance === this) {
            activeInstance = null
        }
        wakeWordEngine?.destroy()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 707
        const val ACTION_SYNC = "com.butthan.sothuchi.SYNC"
        const val ACTION_STOP_ALL = "com.butthan.sothuchi.STOP_ALL"

        @Volatile
        private var activeInstance: ButThanForegroundService? = null

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        var liveWakeStatus: String = "Chưa bật nghe nền"
            private set

        var onWakeStatusListener: ((String) -> Unit)? = null

        fun pauseWakeWord() {
            activeInstance?.wakeWordEngine?.pause()
        }

        fun resumeWakeWord() {
            val svc = activeInstance ?: return
            if (svc.prefs.wakeWordEnabled) {
                svc.wakeWordEngine?.resume()
            }
        }

        fun syncService(context: Context) {
            val prefs = ButThanPrefs(context)
            val hasMic = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val intent = Intent(context, ButThanForegroundService::class.java)
            if (prefs.wakeWordEnabled && hasMic) {
                intent.action = ACTION_SYNC
                ContextCompat.startForegroundService(context, intent)
            } else if (isServiceRunning) {
                intent.action = ACTION_STOP_ALL
                context.startService(intent)
            }
        }
    }
}
