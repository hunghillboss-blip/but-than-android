package com.butthan.sothuchi

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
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
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: ButThanPrefs
    private lateinit var dictationManager: DictationManager

    private lateinit var tvWakeStatus: TextView
    private lateinit var btnSpeakNow: Button
    private lateinit var tvLiveTranscript: TextView
    private lateinit var layoutPreviewBox: LinearLayout
    private lateinit var tvPreviewItems: TextView
    private lateinit var btnFillNow: Button
    private lateinit var btnCancelPreview: Button
    private lateinit var etManualText: EditText
    private lateinit var btnParseManual: Button
    private lateinit var switchWakeWord: SwitchMaterial
    private lateinit var switchFloatingBubble: SwitchMaterial
    private lateinit var tvPermMicStatus: TextView
    private lateinit var tvPermAccessibilityStatus: TextView
    private lateinit var tvPermOverlayStatus: TextView
    private lateinit var etGeminiKey: EditText
    private lateinit var btnSaveKey: Button
    private lateinit var tvHistoryList: TextView

    private var pendingItems: List<ExpenseItem> = emptyList()
    private var suppressSwitchCallbacks = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true || hasMicPermission()
        if (micGranted) {
            ButThanForegroundService.syncService(this)
        } else {
            prefs.wakeWordEnabled = false
            Toast.makeText(this, "Cần cấp quyền Micro để đọc chi tiêu bằng giọng nói", Toast.LENGTH_LONG).show()
        }
        refreshUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = ButThanPrefs(this)
        dictationManager = DictationManager(this)

        bindViews()
        setupListeners()
        refreshUi()

        if (intent?.getBooleanExtra(EXTRA_START_VOICE, false) == true) {
            startInAppDictation()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        ButThanForegroundService.onWakeStatusListener = { msg ->
            runOnUiThread { tvWakeStatus.text = msg }
        }
        val shouldRunFg = (prefs.wakeWordEnabled && hasMicPermission()) ||
            (prefs.bubbleEnabled && Settings.canDrawOverlays(this))
        if (shouldRunFg && !ButThanForegroundService.isServiceRunning) {
            runCatching { ButThanForegroundService.syncService(this) }
        }
    }

    override fun onPause() {
        ButThanForegroundService.onWakeStatusListener = null
        super.onPause()
    }

    override fun onDestroy() {
        dictationManager.destroy()
        super.onDestroy()
    }

    private fun bindViews() {
        tvWakeStatus = findViewById(R.id.tvWakeStatus)
        btnSpeakNow = findViewById(R.id.btnSpeakNow)
        tvLiveTranscript = findViewById(R.id.tvLiveTranscript)
        layoutPreviewBox = findViewById(R.id.layoutPreviewBox)
        tvPreviewItems = findViewById(R.id.tvPreviewItems)
        btnFillNow = findViewById(R.id.btnFillNow)
        btnCancelPreview = findViewById(R.id.btnCancelPreview)
        etManualText = findViewById(R.id.etManualText)
        btnParseManual = findViewById(R.id.btnParseManual)
        switchWakeWord = findViewById(R.id.switchWakeWord)
        switchFloatingBubble = findViewById(R.id.switchFloatingBubble)
        tvPermMicStatus = findViewById(R.id.tvPermMicStatus)
        tvPermAccessibilityStatus = findViewById(R.id.tvPermAccessibilityStatus)
        tvPermOverlayStatus = findViewById(R.id.tvPermOverlayStatus)
        etGeminiKey = findViewById(R.id.etGeminiKey)
        btnSaveKey = findViewById(R.id.btnSaveKey)
        tvHistoryList = findViewById(R.id.tvHistoryList)

        etGeminiKey.setText(prefs.geminiApiKey)
    }

    private fun setupListeners() {
        btnSpeakNow.setOnClickListener { startInAppDictation() }

        btnParseManual.setOnClickListener {
            val txt = etManualText.text?.toString()?.trim().orEmpty()
            if (txt.isBlank()) {
                Toast.makeText(this, "Hãy nhập câu chi tiêu thử nghiệm", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            parseTranscriptAndShowPreview(txt)
        }

        btnFillNow.setOnClickListener {
            if (pendingItems.isEmpty()) return@setOnClickListener
            if (!ButThanAccessibilityService.isReady()) {
                Toast.makeText(
                    this,
                    "Hãy bật Quyền Trợ năng cho \"Bút Thần\" để tự điền vào Sổ Thu Chi",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnClickListener
            }
            val itemsToFill = pendingItems
            layoutPreviewBox.visibility = View.GONE
            pendingItems = emptyList()
            ButThanAccessibilityService.instance?.runAutomation(
                items = itemsToFill,
                onProgress = { msg -> runOnUiThread { tvLiveTranscript.text = msg } },
                onComplete = { _, summary ->
                    runOnUiThread {
                        tvLiveTranscript.text = summary
                        refreshHistory()
                        Toast.makeText(this, summary, Toast.LENGTH_LONG).show()
                    }
                }
            )
        }

        btnCancelPreview.setOnClickListener {
            pendingItems = emptyList()
            layoutPreviewBox.visibility = View.GONE
            tvLiveTranscript.text = "Đã hủy. Bấm nút Micro để đọc lại."
        }

        switchWakeWord.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            if (isChecked && !hasMicPermission()) {
                requestMicAndNotificationPermissions()
                prefs.wakeWordEnabled = true
                return@setOnCheckedChangeListener
            }
            prefs.wakeWordEnabled = isChecked
            ButThanForegroundService.syncService(this)
            if (isChecked) requestBatteryIgnoreIfNeeded()
            refreshWakeStatusText()
        }

        switchFloatingBubble.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
            if (isChecked && !Settings.canDrawOverlays(this)) {
                prefs.bubbleEnabled = false
                suppressSwitchCallbacks = true
                switchFloatingBubble.isChecked = false
                suppressSwitchCallbacks = false
                openOverlayPermissionSettings()
                return@setOnCheckedChangeListener
            }
            prefs.bubbleEnabled = isChecked
            ButThanForegroundService.syncService(this)
            refreshWakeStatusText()
        }

        findViewById<View>(R.id.rowPermMic).setOnClickListener {
            requestMicAndNotificationPermissions()
        }
        findViewById<View>(R.id.rowPermAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<View>(R.id.rowPermOverlay).setOnClickListener {
            openOverlayPermissionSettings()
        }

        btnSaveKey.setOnClickListener {
            prefs.geminiApiKey = etGeminiKey.text?.toString().orEmpty()
            Toast.makeText(this, "Đã lưu Gemini API Key", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startInAppDictation() {
        if (!hasMicPermission()) {
            requestMicAndNotificationPermissions()
            return
        }
        btnSpeakNow.isEnabled = false
        btnSpeakNow.text = "Đang chuẩn bị micro..."
        tvLiveTranscript.text = "Hãy đọc các khoản chi tiêu của bạn..."
        layoutPreviewBox.visibility = View.GONE

        dictationManager.startDictation(speakGreeting = false, object : DictationManager.Callback {
            override fun onReadyToSpeak() {
                btnSpeakNow.isEnabled = true
                btnSpeakNow.text = "Đang nghe... (bấm để đọc lại)"
            }

            override fun onPartialTranscript(text: String) {
                tvLiveTranscript.text = text
            }

            override fun onFinalTranscript(text: String) {
                btnSpeakNow.isEnabled = true
                btnSpeakNow.text = "Bấm để đọc chi tiêu ngay"
                tvLiveTranscript.text = "Đã nghe: \"$text\""
                parseTranscriptAndShowPreview(text)
            }

            override fun onError(message: String) {
                btnSpeakNow.isEnabled = true
                btnSpeakNow.text = "Bấm để đọc chi tiêu ngay"
                tvLiveTranscript.text = message
            }
        })
    }

    private fun parseTranscriptAndShowPreview(transcript: String) {
        tvLiveTranscript.text = "Đang phân tích: \"$transcript\"..."
        lifecycleScope.launch {
            val items = GeminiExpenseParser.parseSmart(transcript, prefs.geminiApiKey)
            if (items.isEmpty()) {
                layoutPreviewBox.visibility = View.GONE
                tvLiveTranscript.text = "Chưa nhận diện được khoản tiền nào trong câu: \"$transcript\""
                return@launch
            }
            pendingItems = items
            val nf = NumberFormat.getInstance(Locale("vi", "VN"))
            tvPreviewItems.text = items.joinToString("\n") { item ->
                val sign = if (item.type == TxType.INCOME) "+" else "-"
                "• [${item.category}] $sign${nf.format(item.amount)}đ — ${item.note}"
            }
            layoutPreviewBox.visibility = View.VISIBLE
            tvLiveTranscript.text = "Tìm thấy ${items.size} khoản. Kiểm tra rồi bấm \"Điền vào Sổ Thu Chi\"."
        }
    }

    private fun refreshUi() {
        suppressSwitchCallbacks = true
        switchWakeWord.isChecked = prefs.wakeWordEnabled
        switchFloatingBubble.isChecked = prefs.bubbleEnabled && Settings.canDrawOverlays(this)
        suppressSwitchCallbacks = false

        val micOk = hasMicPermission()
        tvPermMicStatus.text = if (micOk) "Đã bật" else "Chạm để bật"
        tvPermMicStatus.setTextColor(ContextCompat.getColor(this, if (micOk) R.color.ok_green else R.color.warn_amber))

        val accOk = ButThanAccessibilityService.isReady()
        tvPermAccessibilityStatus.text = if (accOk) "Đã bật" else "Chạm để bật"
        tvPermAccessibilityStatus.setTextColor(ContextCompat.getColor(this, if (accOk) R.color.ok_green else R.color.warn_amber))

        val ovOk = Settings.canDrawOverlays(this)
        tvPermOverlayStatus.text = if (ovOk) "Đã bật" else "Chạm để bật"
        tvPermOverlayStatus.setTextColor(ContextCompat.getColor(this, if (ovOk) R.color.ok_green else R.color.warn_amber))

        refreshWakeStatusText()
        refreshHistory()
    }

    private fun refreshWakeStatusText() {
        tvWakeStatus.text = when {
            prefs.wakeWordEnabled -> ButThanForegroundService.liveWakeStatus
            prefs.bubbleEnabled && Settings.canDrawOverlays(this) -> "Nút nổi đang bật trên màn hình"
            else -> "Sẵn sàng bấm nút để đọc"
        }
    }

    private fun refreshHistory() {
        val list = prefs.getHistory()
        if (list.isEmpty()) {
            tvHistoryList.text = "Chưa có khoản nào được ghi."
            return
        }
        val nf = NumberFormat.getInstance(Locale("vi", "VN"))
        val sdf = SimpleDateFormat("dd/MM HH:mm", Locale("vi", "VN"))
        tvHistoryList.text = list.take(10).joinToString("\n") { h ->
            val sign = if (h.type == TxType.INCOME) "+" else "-"
            "${sdf.format(Date(h.timestampMillis))} • [${h.category}] $sign${nf.format(h.amount)}đ (${h.note}) — ${h.status}"
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun requestMicAndNotificationPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        micPermissionLauncher.launch(perms.toTypedArray())
    }

    private fun openOverlayPermissionSettings() {
        Toast.makeText(this, "Hãy bật quyền \"Hiển thị trên ứng dụng khác\" cho Bút Thần", Toast.LENGTH_LONG).show()
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
        )
    }

    private fun requestBatteryIgnoreIfNeeded() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isIgnoringBatteryOptimizations(packageName)) {
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
    }

    companion object {
        const val EXTRA_START_VOICE = "extra_start_voice"
    }
}
