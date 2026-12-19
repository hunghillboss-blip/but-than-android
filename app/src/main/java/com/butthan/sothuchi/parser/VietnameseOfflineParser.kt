package com.butthan.sothuchi.parser

import com.butthan.sothuchi.model.ExpenseItem
import com.butthan.sothuchi.model.TxType
import java.util.Locale
import kotlin.math.roundToLong

object VietnameseOfflineParser {

    private val incomeTriggers = listOf(
        "nhan luong", "linh luong", "luong ve", "thuong", "duoc cho", "duoc tang",
        "ban hang", "ban duoc", "tien lai", "hoan tien", "thu nhap", "co nguoi tra",
        "khach tra", "thu ve"
    )

    private val wordNumbers = mapOf(
        "khong" to 0, "mot" to 1, "mốt" to 1, "hai" to 2, "ba" to 3,
        "bon" to 4, "tu" to 4, "nam" to 5, "lam" to 5, "sau" to 6,
        "bay" to 7, "tam" to 8, "chin" to 9, "muoi" to 10
    )

    private val amountRegex = Regex(
        """(\d+(?:[.,]\d+)?)\s*(trieu|tr|cu|nghin|ngan|k|canh|tram|chuc|d|dong|vnd)?(?:\s+(ruoi|ruỡi|\d))?""",
        RegexOption.IGNORE_CASE
    )

    fun parse(rawTranscript: String): List<ExpenseItem> {
        val cleaned = cleanFillerPrefix(rawTranscript)
        if (cleaned.isBlank()) return emptyList()

        val clauses = splitClauses(cleaned)
        val results = mutableListOf<ExpenseItem>()
        for (clause in clauses) {
            parseClause(clause)?.let { results.add(it) }
        }
        return results
    }

    private fun cleanFillerPrefix(input: String): String {
        var text = input.trim()
        val prefixes = listOf(
            "hey bút thần", "ê bút thần", "bút thần ơi", "ơi bút thần", "bút thần",
            "hôm nay tôi đã chi tiêu", "hôm nay tôi chi tiêu", "hôm nay tôi chi",
            "hôm nay chi tiêu", "hôm nay", "ghi giúp tôi", "ghi hộ tôi", "ghi cho tôi"
        )
        var changed = true
        while (changed) {
            changed = false
            val lower = text.lowercase()
            for (p in prefixes) {
                if (lower.startsWith(p)) {
                    text = text.substring(p.length).trimStart(' ', ',', '.', ':', '-')
                    changed = true
                    break
                }
            }
        }
        return text
    }

    private fun splitClauses(text: String): List<String> {
        val primaryParts = text.split(Regex("""[,;\n]+|\s+(?:và|với|rồi|xong|thêm|tiếp theo|tiếp)\s+""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val finalClauses = mutableListOf<String>()
        for (part in primaryParts) {
            val subMatches = splitMultipleAmountsInOnePhrase(part)
            finalClauses.addAll(subMatches)
        }
        return finalClauses
    }

    private fun splitMultipleAmountsInOnePhrase(phrase: String): List<String> {
        val norm = CategoryCatalog.normalize(phrase)
        val matches = Regex("""\b\d+(?:[.,]\d+)?\s*(?:trieu|tr|cu|nghin|ngan|k|canh|tram|d|dong)?\b""").findAll(norm).toList()
        if (matches.size <= 1) return listOf(phrase)

        // When user didn't pause with commas: "ăn phở 45k đổ xăng 70k"
        val out = mutableListOf<String>()
        var startIdx = 0
        for (i in 0 until matches.size - 1) {
            val end = matches[i].range.last + 1
            if (end <= phrase.length) {
                val slice = phrase.substring(startIdx, end).trim()
                if (slice.isNotBlank()) out.add(slice)
                startIdx = end
            }
        }
        if (startIdx < phrase.length) {
            val tail = phrase.substring(startIdx).trim()
            if (tail.isNotBlank()) out.add(tail)
        }
        return if (out.isEmpty()) listOf(phrase) else out
    }

    private fun parseClause(clause: String): ExpenseItem? {
        val norm = CategoryCatalog.normalize(clause)
        val extracted = extractAmount(norm) ?: return null
        val amount = extracted.first
        if (amount <= 0L) return null

        val noteRaw = removeMatchedAmount(clause, norm, extracted.second).ifBlank { clause }
        val note = formatNote(noteRaw)

        val isIncome = incomeTriggers.any { norm.contains(it) }
        val type = if (isIncome) TxType.INCOME else TxType.EXPENSE
        val category = matchCategory(norm, type)

        return ExpenseItem(
            type = type,
            amount = amount,
            category = category,
            note = note
        )
    }

    private fun extractAmount(norm: String): Pair<Long, IntRange>? {
        // 1. Try numeric amount first: e.g. "45k", "1.5 trieu", "1 trieu ruoi", "1 trieu 5", "45000", "2 tram ruoi"
        val m = Regex("""(\d+(?:[.,]\d+)?)\s*(trieu|tr|cu|nghin|ngan|k|canh|tram|chuc|d|dong|vnd)?(?:\s+(ruoi|\d))?""").find(norm)
        if (m != null) {
            val numStr = m.groupValues[1].replace(',', '.')
            val baseVal = numStr.toDoubleOrNull() ?: return null
            val unit = m.groupValues[2]
            val suffix = m.groupValues[3]

            var amount = when (unit) {
                "trieu", "tr", "cu" -> {
                    var v = baseVal * 1_000_000.0
                    if (suffix == "ruoi") v += 500_000.0
                    else if (suffix.toIntOrNull() != null && baseVal % 1.0 == 0.0) {
                        v += suffix.toInt() * 100_000.0
                    }
                    v
                }
                "tram" -> {
                    var v = baseVal * 100_000.0
                    if (suffix == "ruoi") v += 50_000.0
                    else if (suffix.toIntOrNull() != null) v += suffix.toInt() * 10_000.0
                    v
                }
                "chuc" -> baseVal * 10_000.0
                "nghin", "ngan", "k", "canh" -> baseVal * 1_000.0
                "d", "dong", "vnd" -> if (baseVal < 1000) baseVal * 1_000.0 else baseVal
                else -> if (baseVal < 1000) baseVal * 1_000.0 else baseVal
            }
            return amount.roundToLong() to m.range
        }

        // 2. Spoken word numbers without digits: "tram ruoi", "hai tram", "nam chuc", "ba muoi nghin", "mot trieu"
        val wordMatch = Regex("""(?:(mot|hai|ba|bon|tu|nam|sau|bay|tam|chin|muoi)\s+)?(trieu|cu|tram|chuc|nghin|ngan)(?:\s+(ruoi|mot|hai|ba|bon|tu|nam|lam|sau|bay|tam|chin))?""").find(norm)
        if (wordMatch != null) {
            val leadWord = wordMatch.groupValues[1]
            val unitWord = wordMatch.groupValues[2]
            val tailWord = wordMatch.groupValues[3]
            val lead = wordNumbers[leadWord] ?: 1
            val amount = when (unitWord) {
                "trieu", "cu" -> {
                    var v = lead * 1_000_000L
                    if (tailWord == "ruoi") v += 500_000L
                    else wordNumbers[tailWord]?.let { v += it * 100_000L }
                    v
                }
                "tram" -> {
                    var v = lead * 100_000L
                    if (tailWord == "ruoi") v += 50_000L
                    else wordNumbers[tailWord]?.let { v += it * 10_000L }
                    v
                }
                "chuc" -> lead * 10_000L
                "nghin", "ngan" -> lead * 1_000L
                else -> 0L
            }
            if (amount > 0L) return amount to wordMatch.range
        }

        return null
    }

    private fun removeMatchedAmount(original: String, norm: String, range: IntRange): String {
        val matchedSub = norm.substring(range)
        val pattern = matchedSub.split(" ").filter { it.isNotBlank() }.joinToString("\\s*") { Regex.escape(it) }
        val stripped = original.replace(Regex("""\b\d+(?:[.,]\d+)?\s*(?:triệu|tr|củ|nghìn|ngàn|k|cành|trăm|chục|đồng|đ|vnd)?(?:\s+(?:rưỡi|\d))?""", RegexOption.IGNORE_CASE), " ")
        return stripped
            .replace(Regex("""\b(?:hết|mất|hết khoảng|khoảng|tầm|giá)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', ',', '.', '-', ':')
    }

    private fun formatNote(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale("vi", "VN")) else it.toString()
        }
    }

    private fun matchCategory(norm: String, type: TxType): String {
        val rules = if (type == TxType.INCOME) CategoryCatalog.incomeRules else CategoryCatalog.expenseRules
        for (rule in rules) {
            for (kw in rule.keywords) {
                if (Regex("""(^|\s)${Regex.escape(kw)}(\s|$)""").containsMatchIn(norm) || norm.contains(kw)) {
                    return rule.category
                }
            }
        }
        return "Khác"
    }
}
