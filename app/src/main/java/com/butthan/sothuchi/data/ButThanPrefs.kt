package com.butthan.sothuchi.data

import android.content.Context
import com.butthan.sothuchi.model.HistoryRecord
import com.butthan.sothuchi.model.TxType
import org.json.JSONArray
import org.json.JSONObject

class ButThanPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("but_than_prefs", Context.MODE_PRIVATE)

    var geminiApiKey: String
        get() = prefs.getString(KEY_GEMINI_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GEMINI_API_KEY, value.trim()).apply()

    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKE_WORD_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_WAKE_WORD_ENABLED, value).apply()

    var bubbleEnabled: Boolean
        get() = prefs.getBoolean(KEY_BUBBLE_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_BUBBLE_ENABLED, value).apply()

    fun addHistory(record: HistoryRecord) {
        val list = getHistory().toMutableList()
        list.add(0, record)
        val trimmed = list.take(20)
        val arr = JSONArray()
        for (item in trimmed) {
            arr.put(
                JSONObject().apply {
                    put("ts", item.timestampMillis)
                    put("type", item.type.name)
                    put("amount", item.amount)
                    put("category", item.category)
                    put("note", item.note)
                    put("status", item.status)
                }
            )
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun getHistory(): List<HistoryRecord> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val type = runCatching {
                        TxType.valueOf(obj.optString("type", TxType.EXPENSE.name))
                    }.getOrDefault(TxType.EXPENSE)
                    add(
                        HistoryRecord(
                            timestampMillis = obj.optLong("ts", 0L),
                            type = type,
                            amount = obj.optLong("amount", 0L),
                            category = obj.optString("category", ""),
                            note = obj.optString("note", ""),
                            status = obj.optString("status", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
        private const val KEY_BUBBLE_ENABLED = "bubble_enabled"
        private const val KEY_HISTORY = "history_json"
    }
}
