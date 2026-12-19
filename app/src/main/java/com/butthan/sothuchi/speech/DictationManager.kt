package com.butthan.sothuchi.speech

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.util.Locale

class DictationManager(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var offlineListenJob: Job? = null
    private var activeCallback: Callback? = null
    private var latestPartial = ""
    private var isListening = false

    interface Callback {
        fun onReadyToSpeak()
        fun onPartialTranscript(text: String)
        fun onFinalTranscript(text: String)
        fun onError(message: String)
    }

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale("vi", "VN"))
                ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    fun startDictation(speakGreeting: Boolean, callback: Callback) {
        stop()
        activeCallback = callback
        latestPartial = ""

        if (!speakGreeting) {
            playBeep()
            mainHandler.postDelayed({ beginRecognition() }, 180L)
            return
        }

        if (ttsReady && tts != null) {
            var started = false
            val timeoutRunnable = Runnable {
                if (!started) {
                    started = true
                    beginRecognition()
                }
            }
            mainHandler.postDelayed(timeoutRunnable, 1400L)

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    mainHandler.removeCallbacks(timeoutRunnable)
                    mainHandler.post {
                        if (!started) {
                            started = true
                            beginRecognition()
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.removeCallbacks(timeoutRunnable)
                    mainHandler.post {
                        if (!started) {
                            started = true
                            beginRecognition()
                        }
                    }
                }
            })

            val params = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_NOTIFICATION)
            }
            tts?.speak("Dạ, mời bạn đọc chi tiêu", TextToSpeech.QUEUE_FLUSH, params, "bt_greet")
        } else {
            playBeep()
            mainHandler.postDelayed({ beginRecognition() }, 220L)
        }
    }

    private fun playBeep() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 140)
            mainHandler.postDelayed({ runCatching { tg.release() } }, 300L)
        }
    }

    private fun beginRecognition() {
        if (activeCallback == null) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.w(TAG, "Android SpeechRecognizer unavailable; using Vosk offline fallback")
            startVoskOfflineDictation()
            return
        }

        mainHandler.post {
            try {
                isListening = true
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        activeCallback?.onReadyToSpeak()
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        if (!isListening) return
                        isListening = false
                        if (latestPartial.isNotBlank()) {
                            val text = latestPartial
                            activeCallback?.onFinalTranscript(text)
                            return
                        }
                        if (error == SpeechRecognizer.ERROR_NETWORK ||
                            error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                            error == SpeechRecognizer.ERROR_SERVER
                        ) {
                            Log.w(TAG, "SpeechRecognizer network error $error; falling back to Vosk offline")
                            startVoskOfflineDictation()
                        } else {
                            activeCallback?.onError(mapError(error))
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        if (!isListening) return
                        isListening = false
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val text = matches?.firstOrNull()?.trim().orEmpty().ifBlank { latestPartial }
                        if (text.isBlank()) {
                            activeCallback?.onError("Chưa nghe rõ nội dung chi tiêu, bạn thử đọc lại nhé")
                        } else {
                            activeCallback?.onFinalTranscript(text)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val partial = matches?.firstOrNull()?.trim().orEmpty()
                        if (partial.isNotBlank()) {
                            latestPartial = partial
                            activeCallback?.onPartialTranscript(partial)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "vi-VN")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                Log.e(TAG, "SpeechRecognizer failed", e)
                startVoskOfflineDictation()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startVoskOfflineDictation() {
        offlineListenJob?.cancel()
        offlineListenJob = ioScope.launch {
            var model: Model? = null
            var recognizer: Recognizer? = null
            var recorder: AudioRecord? = null
            try {
                val modelDir = AssetModelUnpacker.ensureUnpacked(context)
                model = Model(modelDir.absolutePath)
                val sampleRate = 16000
                recognizer = Recognizer(model, sampleRate.toFloat())
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    withContext(Dispatchers.Main) {
                        activeCallback?.onError("Không khởi động được micro")
                    }
                    return@launch
                }

                recorder.startRecording()
                withContext(Dispatchers.Main) { activeCallback?.onReadyToSpeak() }

                val buffer = ShortArray(2048)
                val accumulated = StringBuilder()
                val startMs = System.currentTimeMillis()
                var lastSpeechMs = startMs
                var heardAny = false

                while (isActive) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read <= 0) continue
                    val isFinal = recognizer.acceptWaveForm(buffer, read)
                    val json = if (isFinal) recognizer.result else recognizer.partialResult
                    val obj = JSONObject(json)
                    if (isFinal) {
                        val txt = obj.optString("text", "").trim()
                        if (txt.isNotBlank()) {
                            if (accumulated.isNotEmpty()) accumulated.append(", ")
                            accumulated.append(txt)
                            heardAny = true
                            lastSpeechMs = System.currentTimeMillis()
                        }
                    } else {
                        val part = obj.optString("partial", "").trim()
                        if (part.isNotBlank()) {
                            heardAny = true
                            lastSpeechMs = System.currentTimeMillis()
                            val preview = if (accumulated.isEmpty()) part else "$accumulated, $part"
                            withContext(Dispatchers.Main) {
                                activeCallback?.onPartialTranscript(preview)
                            }
                        }
                    }
                    val now = System.currentTimeMillis()
                    if (heardAny && now - lastSpeechMs > 2300L) break
                    if (!heardAny && now - startMs > 8000L) break
                    if (now - startMs > 25000L) break
                }

                val tail = JSONObject(recognizer.finalResult).optString("text", "").trim()
                if (tail.isNotBlank()) {
                    if (accumulated.isNotEmpty()) accumulated.append(", ")
                    accumulated.append(tail)
                }

                val finalText = accumulated.toString().trim()
                withContext(Dispatchers.Main) {
                    if (finalText.isBlank()) {
                        activeCallback?.onError("Chưa nghe rõ nội dung chi tiêu")
                    } else {
                        activeCallback?.onFinalTranscript(finalText)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    activeCallback?.onError("Lỗi nhận diện giọng nói: ${e.message}")
                }
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                runCatching { recognizer?.close() }
                runCatching { model?.close() }
            }
        }
    }

    fun stopListeningAndFinish() {
        mainHandler.post {
            if (isListening) {
                runCatching { speechRecognizer?.stopListening() }
            }
        }
    }

    fun stop() {
        isListening = false
        offlineListenJob?.cancel()
        offlineListenJob = null
        mainHandler.post {
            runCatching { speechRecognizer?.cancel() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
    }

    fun destroy() {
        stop()
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        ioScope.cancel()
    }

    private fun mapError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Lỗi thu âm micro"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Chưa cấp quyền micro"
        SpeechRecognizer.ERROR_NO_MATCH -> "Không nghe rõ câu nói, bạn thử đọc lại"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Hết thời gian chờ giọng nói"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Bộ nhận diện giọng nói đang bận"
        else -> "Lỗi nhận diện giọng nói (mã $error)"
    }

    companion object {
        private const val TAG = "DictationManager"
    }
}
