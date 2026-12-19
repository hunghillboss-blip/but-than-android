package com.butthan.sothuchi.parser

import android.util.Log
import com.butthan.sothuchi.model.ExpenseItem
import com.butthan.sothuchi.model.TxType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object GeminiExpenseParser {

    private const val TAG = "GeminiExpenseParser"

    suspend fun parseSmart(transcript: String, apiKey: String): List<ExpenseItem> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isNotEmpty()) {
            val models = listOf("gemini-3.5-flash-lite", "gemini-3.5-flash", "gemini-2.5-flash")
            for (model in models) {
                val aiResult = runCatching { callGemini(transcript, cleanKey, model) }
                    .onFailure { Log.w(TAG, "Gemini $model failed: ${it.message}") }
                    .getOrNull()
                if (!aiResult.isNullOrEmpty()) {
                    return@withContext aiResult
                }
            }
        }
        VietnameseOfflineParser.parse(transcript)
    }

    private fun callGemini(transcript: String, apiKey: String, model: String): List<ExpenseItem> {
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8000
            readTimeout = 10000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }

        val expenseCats = CategoryCatalog.expenseCategories.joinToString(", ")
        val incomeCats = CategoryCatalog.incomeCategories.joinToString(", ")
        val prompt = """
            Bạn là trợ lý phân tích thu chi tiếng Việt. Hãy trích xuất TẤT CẢ các khoản chi tiêu hoặc thu nhập từ câu nói dưới đây thành mảng JSON.
            Mỗi phần tử JSON gồm đúng 4 trường:
            - "type": "EXPENSE" hoặc "INCOME"
            - "amount": số nguyên VNĐ (ví dụ "45 nghìn" -> 45000, "1 triệu rưỡi" -> 1500000, "70k" -> 70000)
            - "category": chọn ĐÚNG 1 tên từ danh sách:
              + Nếu EXPENSE: [$expenseCats]
              + Nếu INCOME: [$incomeCats]
            - "note": mô tả ngắn gọn nội dung (ví dụ "Ăn phở", "Đổ xăng")

            Câu nói: "$transcript"
        """.trimIndent()

        val body = JSONObject().apply {
            put("contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
            ))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.1)
                put("responseMimeType", "application/json")
            })
        }

        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val responseText = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        if (code !in 200..299) {
            throw IllegalStateException("HTTP $code: $responseText")
        }

        val root = JSONObject(responseText)
        val rawJson = root.getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val arr = JSONArray(rawJson)
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val typeStr = obj.optString("type", "EXPENSE").uppercase()
                val type = if (typeStr == "INCOME") TxType.INCOME else TxType.EXPENSE
                val amount = obj.optLong("amount", 0L)
                if (amount <= 0L) continue
                val cat = obj.optString("category", "Khác").ifBlank { "Khác" }
                val note = obj.optString("note", "").trim()
                add(ExpenseItem(type = type, amount = amount, category = cat, note = note))
            }
        }
    }
}
