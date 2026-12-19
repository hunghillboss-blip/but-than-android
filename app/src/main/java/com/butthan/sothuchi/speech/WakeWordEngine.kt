package com.butthan.sothuchi.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.text.Normalizer

class WakeWordEngine(
    private val context: Context,
    private val onWakeDetected: () -> Unit,
    private val onStatusChanged: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var model: Model? = null
    private var listenJob: Job? = null

    @Volatile
    private var isPaused = false

    @Volatile
    private var isStarted = false

    fun start() {
        if (isStarted) return
        isStarted = true
        isPaused = false

        scope.launch {
            try {
                onStatusChanged("Đang tải mô hình \"Hey Bút Thần\"...")
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                val modelDir = AssetModelUnpacker.ensureUnpacked(context)
                if (model == null) {
                    model = Model(modelDir.absolutePath)
                }
                startWakeLoop()
            } catch (e: Exception) {
                Log.e(TAG, "WakeWordEngine start failed", e)
                isStarted = false
                onStatusChanged("Lỗi mô hình giọng nói: ${e.message}")
            }
        }
    }

    fun pause() {
        isPaused = true
        listenJob?.cancel()
        listenJob = null
    }

    fun resume() {
        if (!isStarted) return
        isPaused = false
        if (listenJob?.isActive != true) {
            startWakeLoop()
        }
    }

    fun stop() {
        isStarted = false
        isPaused = true
        listenJob?.cancel()
        listenJob = null
        model?.close()
        model = null
        onStatusChanged("Đã tắt chế độ gọi \"Hey Bút Thần\"")
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    @SuppressLint("MissingPermission")
    private fun startWakeLoop() {
        val loadedModel = model ?: return
        listenJob?.cancel()
        listenJob = scope.launch {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            } catch (e: Exception) {
                Log.e(TAG, "AudioRecord init failed", e)
                onStatusChanged("Không mở được micro: ${e.message}")
                return@launch
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                onStatusChanged("Micro chưa sẵn sàng")
                return@launch
            }

            val grammarPhrases = listOf(
                "hey bút thần",
                "bút thần ơi",
                "không", "có", "là", "của", "tôi", "bạn", "anh", "em", "chị", "ơi",
                "hôm nay", "đi", "làm", "nói", "ăn", "uống", "mua", "tiền",
                "một", "hai", "ba", "bốn", "năm",
                "với", "rồi", "thì", "mà", "cho", "này", "đó", "cái", "người",
                "được", "đang", "rất", "quá", "nhé", "nha",
                "[unk]"
            )
            val grammar = JSONArray(grammarPhrases).toString()
            val recognizer = Recognizer(loadedModel, sampleRate.toFloat(), grammar).apply {
                setWords(true)
            }
            val buffer = ShortArray(2048)

            try {
                recorder.startRecording()
                onStatusChanged("Đang lắng nghe \"Hey Bút Thần\" / \"Bút Thần ơi\"...")

                while (isActive && !isPaused) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read <= 0) continue

                    val isFinal = recognizer.acceptWaveForm(buffer, read)
                    if (!isFinal) continue

                    val json = recognizer.result
                    val avgConf = matchWakeWithConfidence(json)
                    if (avgConf != null) {
                        val phrase = runCatching { JSONObject(json).optString("text", "") }.getOrDefault("")
                        Log.i(TAG, "Wake phrase confirmed: '$phrase' (avgConf=${"%.2f".format(avgConf)})")
                        runCatching { recognizer.reset() }
                        isPaused = true
                        onWakeDetected()
                        break
                    }
                }
            } catch (e: Exception) {
                if (!isPaused) {
                    Log.e(TAG, "Wake loop error", e)
                    onStatusChanged("Tạm gián đoạn micro: ${e.message}")
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                runCatching { recognizer.close() }
            }
        }
    }

    private fun matchWakeWithConfidence(json: String): Double? {
        return try {
            val obj = JSONObject(json)
            val normText = normalize(obj.optString("text", ""))
            if (normText.isBlank()) return null

            val tokens = normText.split(" ").filter { it.isNotBlank() }
            val hasExactText = containsSpan(tokens, listOf("hey", "but", "than")) ||
                containsSpan(tokens, listOf("but", "than", "oi"))
            if (!hasExactText) return null

            val wordsArr = obj.optJSONArray("result") ?: return null
            val wordPairs = buildList {
                for (i in 0 until wordsArr.length()) {
                    val item = wordsArr.optJSONObject(i) ?: continue
                    val w = normalize(item.optString("word", ""))
                    val c = item.optDouble("conf", 0.0)
                    if (w.isNotBlank()) add(w to c)
                }
            }

            findConfidentSpan(wordPairs, listOf("hey", "but", "than"))
                ?: findConfidentSpan(wordPairs, listOf("but", "than", "oi"))
        } catch (_: Exception) {
            null
        }
    }

    private fun containsSpan(tokens: List<String>, target: List<String>): Boolean {
        if (tokens.size < target.size) return false
        for (i in 0..tokens.size - target.size) {
            if ((0 until target.size).all { j -> tokens[i + j] == target[j] }) {
                return true
            }
        }
        return false
    }

    private fun findConfidentSpan(words: List<Pair<String, Double>>, target: List<String>): Double? {
        if (words.size < target.size) return null
        for (i in 0..words.size - target.size) {
            val matches = (0 until target.size).all { j -> words[i + j].first == target[j] }
            if (matches) {
                val confs = (0 until target.size).map { j -> words[i + j].second }
                val minConf = confs.minOrNull() ?: 0.0
                val avgConf = confs.average()
                if (minConf >= MIN_WORD_CONF && avgConf >= MIN_AVG_CONF) {
                    return avgConf
                } else {
                    Log.d(TAG, "Rejected low-conf wake span: ${target.joinToString(" ")} confs=$confs")
                }
            }
        }
        return null
    }

    private fun normalize(s: String): String {
        val nfd = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        return nfd.replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), "")
            .replace('đ', 'd')
            .replace("\\s+".toRegex(), " ")
            .trim()
    }

    companion object {
        private const val TAG = "WakeWordEngine"
        private const val MIN_WORD_CONF = 0.72
        private const val MIN_AVG_CONF = 0.80
    }
}
