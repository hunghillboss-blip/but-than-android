package com.butthan.sothuchi.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.CountDownTimer
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.butthan.sothuchi.ButThanApp
import com.butthan.sothuchi.MainActivity
import com.butthan.sothuchi.R
import com.butthan.sothuchi.accessibility.ButThanAccessibilityService
import com.butthan.sothuchi.data.ButThanPrefs
import com.butthan.sothuchi.model.ExpenseItem
import com.butthan.sothuchi.model.TxType
import com.butthan.sothuchi.parser.GeminiExpenseParser
import com.butthan.sothuchi.speech.DictationManager
import com.butthan.sothuchi.speech.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

class ButThanForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: ButThanPrefs
    private lateinit var windowManager: WindowManager
    private lateinit var dictationManager: DictationManager
    private var wakeWordEngine: WakeWordEngine? = null

    private var bubbleView: View? = null
    private var cardView: View? = null
    private var autoSubmitTimer: CountDownTimer? = null
    private var isCapturing = false

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        prefs = ButThanPrefs(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        dictationManager = DictationManager(this)
        wakeWordEngine = WakeWordEngine(
            context = this,
            onWakeDetected = {
                mainHandler.post {
                    vibrateShort()
                    triggerOverlayCapture(speakGreeting = true)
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
        when (intent?.action) {
            ACTION_STOP_ALL -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TRIGGER_CAPTURE -> {
                promoteForeground()
                triggerOverlayCapture(speakGreeting = false)
                return START_STICKY
            }
        }

        promoteForeground()
        syncModes()
        return START_STICKY
    }

    private fun promoteForeground() {
        val notification = buildNotification()
        val hasMicPerm = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val fgType = if (prefs.wakeWordEnabled && hasMicPerm) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIFICATION_ID, notification, fgType)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && prefs.wakeWordEnabled && hasMicPerm) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun syncModes() {
        val wantWake = prefs.wakeWordEnabled
        val wantBubble = prefs.bubbleEnabled

        if (!wantWake && !wantBubble) {
            wakeWordEngine?.stop()
            removeBubble()
            stopSelf()
            return
        }

        val hasMicPerm = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (wantWake && hasMicPerm) {
            wakeWordEngine?.start()
        } else {
            wakeWordEngine?.stop()
        }

        if (wantBubble && Settings.canDrawOverlays(this)) {
            showBubble()
        } else {
            removeBubble()
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val speakIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ButThanForegroundService::class.java).apply { action = ACTION_TRIGGER_CAPTURE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val desc = when {
            prefs.wakeWordEnabled && prefs.bubbleEnabled -> "Đang nghe \"Hey Bút Thần\" & hiện nút nổi"
            prefs.wakeWordEnabled -> "Đang lắng nghe câu lệnh \"Hey Bút Thần\""
            else -> "Nút nổi Bút Thần đang sẵn sàng"
        }
        return NotificationCompat.Builder(this, ButThanApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic_logo)
            .setContentTitle("Bút Thần đang hoạt động")
            .setContentText(desc)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Đọc chi tiêu", speakIntent)
            .build()
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun showBubble() {
        if (bubbleView != null || !Settings.canDrawOverlays(this)) return
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_bubble, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 480
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - touchX).toInt()
                    val dy = (ev.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    params.x = initX + dx
                    params.y = initY + dy
                    runCatching { windowManager.updateViewLayout(view, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        vibrateShort()
                        triggerOverlayCapture(speakGreeting = false)
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager.addView(view, params)
            bubbleView = view
        }
    }

    private fun removeBubble() {
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
    }

    @SuppressLint("InflateParams")
    private fun triggerOverlayCapture(speakGreeting: Boolean) {
        if (isCapturing) return
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(MainActivity.EXTRA_START_VOICE, true)
            }
            startActivity(intent)
            return
        }

        isCapturing = true
        wakeWordEngine?.pause()
        removeCard()

        val card = LayoutInflater.from(this).inflate(R.layout.overlay_card, null)
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 140
        }

        val tvTitle = card.findViewById<TextView>(R.id.tvOverlayTitle)
        val tvBody = card.findViewById<TextView>(R.id.tvOverlayBody)
        val btnCancel = card.findViewById<Button>(R.id.btnOverlayCancel)
        val btnRetry = card.findViewById<Button>(R.id.btnOverlayRetry)
        val btnConfirm = card.findViewById<Button>(R.id.btnOverlayConfirm)

        tvTitle.text = if (speakGreeting) "Bút Thần đã thức dậy!" else "Bút Thần đang chuẩn bị nghe..."
        tvBody.text = "Hãy đọc các khoản chi tiêu hôm nay..."

        btnCancel.setOnClickListener {
            finishCaptureAndResumeWake()
        }
        btnRetry.setOnClickListener {
            autoSubmitTimer?.cancel()
            finishCaptureAndResumeWake()
            triggerOverlayCapture(speakGreeting = false)
        }

        runCatching {
            windowManager.addView(card, params)
            cardView = card
        }

        dictationManager.startDictation(speakGreeting, object : DictationManager.Callback {
            override fun onReadyToSpeak() {
                tvTitle.text = "Đang lắng nghe..."
                tvBody.text = "Mời bạn đọc: ví dụ \"Ăn phở 45 nghìn, đổ xăng 70k\""
            }

            override fun onPartialTranscript(text: String) {
                tvBody.text = text
            }

            override fun onFinalTranscript(text: String) {
                tvTitle.text = "Đang phân tích chi tiêu..."
                tvBody.text = "\"$text\""
                scope.launch {
                    val items = GeminiExpenseParser.parseSmart(text, prefs.geminiApiKey)
                    if (items.isEmpty()) {
                        tvTitle.text = "Chưa nhận ra số tiền"
                        tvBody.text = "Nghe được: \"$text\"\nBạn hãy thử đọc kèm số tiền (ví dụ: 50 nghìn)."
                        btnRetry.visibility = View.VISIBLE
                        return@launch
                    }
                    showParsedPreview(items, tvTitle, tvBody, btnRetry, btnConfirm)
                }
            }

            override fun onError(message: String) {
                tvTitle.text = "Chưa nghe rõ"
                tvBody.text = message
                btnRetry.visibility = View.VISIBLE
            }
        })
    }

    private fun showParsedPreview(
        items: List<ExpenseItem>,
        tvTitle: TextView,
        tvBody: TextView,
        btnRetry: Button,
        btnConfirm: Button
    ) {
        val nf = NumberFormat.getInstance(Locale("vi", "VN"))
        val summary = items.joinToString("\n") {
            val sign = if (it.type == TxType.INCOME) "+" else "-"
            "• [${it.category}] $sign${nf.format(it.amount)}đ — ${it.note}"
        }
        tvBody.text = summary
        btnRetry.visibility = View.VISIBLE
        btnConfirm.visibility = View.VISIBLE

        val executeFill = {
            autoSubmitTimer?.cancel()
            val accessibility = ButThanAccessibilityService.instance
            if (accessibility == null) {
                Toast.makeText(this, "Vui lòng bật Quyền Trợ năng cho Bút Thần trước", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finishCaptureAndResumeWake()
            } else {
                removeCard()
                accessibility.runAutomation(
                    items = items,
                    onProgress = { msg ->
                        mainHandler.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
                    },
                    onComplete = { _, finalMsg ->
                        mainHandler.post {
                            Toast.makeText(this, finalMsg, Toast.LENGTH_LONG).show()
                            isCapturing = false
                            if (prefs.wakeWordEnabled) wakeWordEngine?.resume()
                        }
                    }
                )
            }
        }

        btnConfirm.setOnClickListener { executeFill() }

        autoSubmitTimer?.cancel()
        autoSubmitTimer = object : CountDownTimer(3000L, 500L) {
            override fun onTick(millisUntilFinished: Long) {
                val sec = ((millisUntilFinished + 499) / 1000).coerceAtLeast(1)
                tvTitle.text = "Tự điền sau ${sec}s... (${items.size} khoản)"
            }

            override fun onFinish() {
                executeFill()
            }
        }.start()
    }

    private fun finishCaptureAndResumeWake() {
        autoSubmitTimer?.cancel()
        dictationManager.stop()
        removeCard()
        isCapturing = false
        if (prefs.wakeWordEnabled) {
            wakeWordEngine?.resume()
        }
    }

    private fun removeCard() {
        cardView?.let { runCatching { windowManager.removeView(it) } }
        cardView = null
    }

    private fun vibrateShort() {
        val v = getSystemService(Vibrator::class.java) ?: return
        runCatching {
            v.vibrate(VibrationEffect.createOneShot(90L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    override fun onDestroy() {
        isServiceRunning = false
        autoSubmitTimer?.cancel()
        dictationManager.destroy()
        wakeWordEngine?.destroy()
        removeBubble()
        removeCard()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 707
        const val ACTION_SYNC = "com.butthan.sothuchi.SYNC"
        const val ACTION_STOP_ALL = "com.butthan.sothuchi.STOP_ALL"
        const val ACTION_TRIGGER_CAPTURE = "com.butthan.sothuchi.TRIGGER_CAPTURE"

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        var liveWakeStatus: String = "Chưa bật nghe nền"
            private set

        var onWakeStatusListener: ((String) -> Unit)? = null

        fun syncService(context: Context) {
            val prefs = ButThanPrefs(context)
            val intent = Intent(context, ButThanForegroundService::class.java)
            if (prefs.wakeWordEnabled || prefs.bubbleEnabled) {
                intent.action = ACTION_SYNC
                ContextCompat.startForegroundService(context, intent)
            } else if (isServiceRunning) {
                intent.action = ACTION_STOP_ALL
                context.startService(intent)
            }
        }
    }
}
