package com.butthan.sothuchi

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.butthan.sothuchi.accessibility.ButThanAccessibilityService
import com.butthan.sothuchi.data.ButThanPrefs
import com.butthan.sothuchi.model.ExpenseItem
import com.butthan.sothuchi.model.TxType
import com.butthan.sothuchi.parser.GeminiExpenseParser
import com.butthan.sothuchi.service.ButThanForegroundService
import com.butthan.sothuchi.speech.DictationManager
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

class VoiceCaptureActivity : AppCompatActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var prefs: ButThanPrefs
    private lateinit var dictationManager: DictationManager

    private lateinit var tvTitle: TextView
    private lateinit var tvBody: TextView
    private lateinit var btnCancel: Button
    private lateinit var btnRetry: Button
    private lateinit var btnConfirm: Button

    private var autoSubmitTimer: CountDownTimer? = null
    private var isAutomating = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_voice_capture)

        prefs = ButThanPrefs(this)
        dictationManager = DictationManager(this)

        tvTitle = findViewById(R.id.tvCaptureTitle)
        tvBody = findViewById(R.id.tvCaptureBody)
        btnCancel = findViewById(R.id.btnCaptureCancel)
        btnRetry = findViewById(R.id.btnCaptureRetry)
        btnConfirm = findViewById(R.id.btnCaptureConfirm)

        findViewById<View>(R.id.captureScrim).setOnClickListener { cancelAndFinish() }
        btnCancel.setOnClickListener { cancelAndFinish() }
        btnRetry.setOnClickListener {
            autoSubmitTimer?.cancel()
            btnRetry.visibility = View.GONE
            btnConfirm.visibility = View.GONE
            startCapture(speakGreeting = false)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Vui lòng cấp quyền Micro trong ứng dụng Bút Thần", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }

        startCapture(speakGreeting = intent?.getBooleanExtra(EXTRA_SPEAK_GREETING, false) == true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!isAutomating) {
            autoSubmitTimer?.cancel()
            btnRetry.visibility = View.GONE
            btnConfirm.visibility = View.GONE
            startCapture(speakGreeting = intent.getBooleanExtra(EXTRA_SPEAK_GREETING, false))
        }
    }

    private fun startCapture(speakGreeting: Boolean) {
        ButThanForegroundService.pauseWakeWord()
        tvTitle.text = if (speakGreeting) "Bút Thần đã thức dậy!" else "Bút Thần đang chuẩn bị nghe..."
        tvBody.text = "Hãy đọc các khoản chi tiêu hôm nay..."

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
                lifecycleScope.launch {
                    val items = GeminiExpenseParser.parseSmart(text, prefs.geminiApiKey)
                    if (items.isEmpty()) {
                        tvTitle.text = "Chưa nhận ra số tiền"
                        tvBody.text = "Nghe được: \"$text\"\nBạn hãy thử đọc kèm số tiền (ví dụ: 50 nghìn)."
                        btnRetry.visibility = View.VISIBLE
                        return@launch
                    }
                    showParsedPreview(items)
                }
            }

            override fun onError(message: String) {
                tvTitle.text = "Chưa nghe rõ"
                tvBody.text = message
                btnRetry.visibility = View.VISIBLE
            }
        })
    }

    private fun showParsedPreview(items: List<ExpenseItem>) {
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
                cancelAndFinish()
            } else {
                isAutomating = true
                val appCtx = applicationContext
                accessibility.runAutomation(
                    items = items,
                    onProgress = { msg ->
                        mainHandler.post { Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show() }
                    },
                    onComplete = { _, finalMsg ->
                        mainHandler.post {
                            Toast.makeText(appCtx, finalMsg, Toast.LENGTH_LONG).show()
                            ButThanForegroundService.resumeWakeWord()
                        }
                    }
                )
                finish()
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

    private fun cancelAndFinish() {
        autoSubmitTimer?.cancel()
        dictationManager.stop()
        finish()
    }

    override fun onDestroy() {
        autoSubmitTimer?.cancel()
        dictationManager.destroy()
        if (!isAutomating) {
            ButThanForegroundService.resumeWakeWord()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SPEAK_GREETING = "extra_speak_greeting"
    }
}
