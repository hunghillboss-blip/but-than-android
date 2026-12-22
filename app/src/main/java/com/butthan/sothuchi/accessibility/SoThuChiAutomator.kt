package com.butthan.sothuchi.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.butthan.sothuchi.data.ButThanPrefs
import com.butthan.sothuchi.model.ExpenseItem
import com.butthan.sothuchi.model.HistoryRecord
import com.butthan.sothuchi.model.TxType
import com.butthan.sothuchi.parser.CategoryCatalog
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

object SoThuChiAutomator {

    private const val TARGET_PKG = "com.hg.moneymanager.budgetapp"
    private const val TARGET_ACTIVITY = "com.next.bookkeeping3.MainActivity"
    private const val TAG = "SoThuChiAutomator"

    suspend fun fillTransactions(
        service: AccessibilityService,
        items: List<ExpenseItem>,
        onProgress: (String) -> Unit
    ): Pair<Int, String> {
        if (items.isEmpty()) return 0 to "Không có khoản nào để điền"

        val prefs = ButThanPrefs(service)
        Log.i(TAG, "Starting fillTransactions for ${items.size} item(s)")
        launchTargetApp(service)

        val homeReady = waitForHomeOrDismissAd(service, timeoutMs = 12_000L)
        if (!homeReady) {
            Log.w(TAG, "Timed out waiting for Sổ Thu Chi home screen")
            return 0 to "Không mở được màn hình chính Sổ Thu Chi"
        }

        var successCount = 0
        for ((idx, item) in items.withIndex()) {
            onProgress("Đang điền (${idx + 1}/${items.size}): ${item.category} ${item.amount}đ...")
            val ok = fillSingleItem(service, item)
            val status = if (ok) "Đã điền" else "Thất bại"
            prefs.addHistory(
                HistoryRecord(
                    timestampMillis = System.currentTimeMillis(),
                    type = item.type,
                    amount = item.amount,
                    category = item.category,
                    note = item.note,
                    status = status
                )
            )
            if (ok) {
                successCount++
                Log.i(TAG, "Successfully filled item ${idx + 1}/${items.size}: $item")
            } else {
                Log.w(TAG, "Failed filling item: $item")
                recoverToHome(service)
            }
            delay(450L)
        }

        return successCount to "Đã điền $successCount/${items.size} khoản vào Sổ Thu Chi"
    }

    private fun launchTargetApp(context: Context) {
        val intent = Intent().apply {
            setClassName(TARGET_PKG, TARGET_ACTIVITY)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { context.startActivity(intent) }
            .onFailure {
                context.packageManager.getLaunchIntentForPackage(TARGET_PKG)?.let { fallback ->
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(fallback)
                }
            }
    }

    private fun getTargetRoots(service: AccessibilityService): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val winList = runCatching { service.windows }.getOrNull()
        if (!winList.isNullOrEmpty()) {
            for (win in winList.asReversed()) {
                val root = win.root ?: continue
                if (root.packageName?.toString() == TARGET_PKG) {
                    roots.add(root)
                }
            }
        }
        if (roots.isEmpty()) {
            service.rootInActiveWindow?.let { active ->
                if (active.packageName?.toString() == TARGET_PKG) {
                    roots.add(active)
                }
            }
        }
        return roots
    }

    private fun isImeVisible(service: AccessibilityService): Boolean {
        val winList = runCatching { service.windows }.getOrNull() ?: return false
        return winList.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    }

    private suspend fun dismissImeIfVisible(service: AccessibilityService) {
        repeat(2) {
            if (!isImeVisible(service)) return
            Log.i(TAG, "IME visible, dismissing via GLOBAL_ACTION_BACK")
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            delay(450L)
        }
    }

    private suspend fun waitForHomeOrDismissAd(service: AccessibilityService, timeoutMs: Long): Boolean {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val roots = getTargetRoots(service)
            for (root in roots) {
                if (findNodeByDesc(root, "Ghi chép") != null) {
                    return true
                }
            }
            var acted = false
            for (root in roots) {
                val closeAd = findNodeByDesc(root, "Close Ad")
                if (closeAd != null) {
                    val clickable = findClickableSelfOrParent(closeAd)
                    if (clickable != null && clickable.isEnabled) {
                        Log.i(TAG, "Dismissing splash ad")
                        clickNodeOrGesture(service, clickable)
                        acted = true
                        break
                    }
                }
                val backBtn = findNodeByDesc(root, "Quay lại")
                if (backBtn != null) {
                    Log.i(TAG, "Closing open entry screen via Quay lại")
                    clickNodeOrGesture(service, backBtn)
                    acted = true
                    break
                }
                val closeSheet = findNodeByDesc(root, "Đóng trang tính")
                if (closeSheet != null) {
                    Log.i(TAG, "Closing open bottom sheet via Đóng trang tính")
                    clickNodeOrGesture(service, closeSheet)
                    acted = true
                    break
                }
            }
            delay(if (acted) 500L else 300L)
        }
        return false
    }

    private suspend fun fillSingleItem(service: AccessibilityService, item: ExpenseItem): Boolean {
        // 1. Click "+ Ghi chép" on Home screen
        Log.i(TAG, "Step 1: Finding 'Ghi chép' button")
        val rootHome = waitForNode(service, 4000L) { findNodeByDesc(it, "Ghi chép") }
        if (rootHome == null) {
            Log.w(TAG, "Step 1 failed: 'Ghi chép' not found")
            return false
        }
        if (!clickNodeOrGesture(service, rootHome)) {
            Log.w(TAG, "Step 1 failed: could not click 'Ghi chép'")
            return false
        }

        // 2. Wait for Category Sheet ("Chi tiêu" / "Thu nhập")
        Log.i(TAG, "Step 2: Waiting for Category sheet")
        val catSheetReady = waitForCondition(service, 4500L) { root ->
            findNodeByText(root, "Chi tiêu") != null || findNodeByText(root, "Thu nhập") != null
        }
        if (!catSheetReady) {
            Log.w(TAG, "Step 2 failed: Category sheet did not appear")
            return false
        }
        delay(250L)

        // 3. Switch tab ("Chi tiêu" vs "Thu nhập")
        val targetTabText = if (item.type == TxType.INCOME) "Thu nhập" else "Chi tiêu"
        Log.i(TAG, "Step 3: Selecting tab '$targetTabText'")
        findAcrossRoots(service) { findNodeByText(it, targetTabText) }?.let { tabNode ->
            clickNodeOrGesture(service, tabNode)
            delay(350L)
        }

        // 4. Select matching category
        Log.i(TAG, "Step 4: Selecting category '${item.category}'")
        if (!selectCategory(service, item.category)) {
            Log.w(TAG, "Step 4 failed: could not select category '${item.category}'")
            return false
        }

        // 5. Wait for Amount/Note Entry screen ("Xong" or "Nhập ghi chú…")
        Log.i(TAG, "Step 5: Waiting for Entry screen")
        val entryReady = waitForCondition(service, 4500L) { root ->
            findNodeByDesc(root, "Xong") != null || findNodeByText(root, "Nhập ghi chú…") != null
        }
        if (!entryReady) {
            Log.w(TAG, "Step 5 failed: Entry screen did not appear")
            return false
        }
        delay(250L)

        // 6. Enter Amount digits on keypad (keypad keys sit at bounds.top >= 1200)
        val digits = item.amount.toString()
        Log.i(TAG, "Step 6: Entering amount digits '$digits'")
        for (ch in digits) {
            val digitNode = waitForNode(service, 1500L) { root ->
                findKeypadDigitNode(root, ch.toString())
            }
            if (digitNode == null) {
                Log.w(TAG, "Step 6 failed: digit '$ch' not found")
                return false
            }
            if (!clickNodeOrGesture(service, digitNode)) {
                Log.w(TAG, "Step 6 failed: tap digit '$ch' failed")
                return false
            }
            delay(110L)
        }

        // 7. Enter Note into EditText, then ALWAYS dismiss IME
        if (item.note.isNotBlank()) {
            Log.i(TAG, "Step 7: Setting note '${item.note}'")
            val noteEdit = findAcrossRoots(service) { findNoteEditText(it) }
            if (noteEdit != null) {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, item.note)
                }
                var ok = noteEdit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                delay(200L)
                val currentText = findAcrossRoots(service) { findNoteEditText(it) }?.text?.toString().orEmpty()
                if (!ok || currentText.isBlank()) {
                    clickNodeOrGesture(service, noteEdit)
                    delay(300L)
                    findAcrossRoots(service) { findNoteEditText(it) }?.let { refreshed ->
                        refreshed.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        refreshed.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    }
                    delay(350L)
                }
                dismissImeIfVisible(service)
            } else {
                Log.w(TAG, "Step 7 warning: note EditText not found, continuing")
            }
        }

        // 8. Click "Xong"
        Log.i(TAG, "Step 8: Clicking 'Xong'")
        dismissImeIfVisible(service)
        var doneNode = waitForNode(service, 2000L) { findNodeByDesc(it, "Xong") }
        if (doneNode == null) {
            Log.w(TAG, "Step 8 failed: 'Xong' button not found")
            return false
        }
        if (!clickNodeOrGesture(service, doneNode)) {
            Log.w(TAG, "Step 8 failed: could not tap 'Xong'")
            return false
        }
        delay(500L)

        // If still on Entry screen with 'Xong' visible, dismiss possible IME and retry tapping 'Xong' once
        if (findAcrossRoots(service) { findNodeByDesc(it, "Ghi chép") } == null) {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            delay(450L)
            findAcrossRoots(service) { findNodeByDesc(it, "Xong") }?.let { retryDone ->
                Log.i(TAG, "Step 8 retry: tapping 'Xong' again")
                clickNodeOrGesture(service, retryDone)
                delay(500L)
            }
        }

        // 9. Wait for return to Home screen
        Log.i(TAG, "Step 9: Waiting for Home screen")
        val returned = waitForHomeOrDismissAd(service, 5000L)
        if (!returned) {
            Log.w(TAG, "Step 9 failed: did not return to Home screen")
        }
        return returned
    }

    private suspend fun selectCategory(service: AccessibilityService, targetCategory: String): Boolean {
        val normTarget = CategoryCatalog.normalize(targetCategory)

        // Attempt 1: Visible right away
        findAcrossRoots(service) { findCategoryTextNode(it, normTarget) }?.let { node ->
            return clickNodeOrGesture(service, node)
        }

        // Attempt 2: Use "Tìm danh mục…" EditText
        val searchBox = findAcrossRoots(service) { findSearchEditText(it) }
        if (searchBox != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, targetCategory)
            }
            searchBox.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            delay(450L)

            findAcrossRoots(service) { findCategoryTextNode(it, normTarget) }?.let { node ->
                dismissImeIfVisible(service)
                val refreshed = findAcrossRoots(service) { findCategoryTextNode(it, normTarget) } ?: node
                return clickNodeOrGesture(service, refreshed)
            }

            // Clear search box before scrolling/fallback
            val clearArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            }
            findAcrossRoots(service) { findSearchEditText(it) }?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
            delay(350L)
            dismissImeIfVisible(service)
        }

        // Attempt 3: Scroll down looking for target
        repeat(3) {
            findAcrossRoots(service) { findCategoryTextNode(it, normTarget) }?.let { node ->
                return clickNodeOrGesture(service, node)
            }
            val scrollable = findAcrossRoots(service) { findScrollableNode(it) }
            if (scrollable != null) {
                scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                delay(400L)
            }
        }

        // Attempt 4: Fallback to "Khác", "Ăn uống", or first visible category row
        val fallback = findAcrossRoots(service) { findCategoryTextNode(it, "khac") }
            ?: findAcrossRoots(service) { findCategoryTextNode(it, "an uong") }
            ?: findAcrossRoots(service) { findFirstCategoryRow(it) }
            ?: return false
        return clickNodeOrGesture(service, fallback)
    }

    private suspend fun recoverToHome(service: AccessibilityService) {
        dismissImeIfVisible(service)
        repeat(3) {
            if (findAcrossRoots(service) { findNodeByDesc(it, "Ghi chép") } != null) return
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            delay(400L)
        }
    }

    private fun findAcrossRoots(
        service: AccessibilityService,
        finder: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): AccessibilityNodeInfo? {
        for (root in getTargetRoots(service)) {
            val found = finder(root)
            if (found != null) return found
        }
        return null
    }

    private suspend fun waitForNode(
        service: AccessibilityService,
        timeoutMs: Long,
        finder: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): AccessibilityNodeInfo? {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            findAcrossRoots(service, finder)?.let { return it }
            delay(200L)
        }
        return null
    }

    private suspend fun waitForCondition(
        service: AccessibilityService,
        timeoutMs: Long,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): Boolean {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            for (root in getTargetRoots(service)) {
                if (predicate(root)) return true
            }
            delay(200L)
        }
        return false
    }

    private fun findNodeByDesc(root: AccessibilityNodeInfo, desc: String): AccessibilityNodeInfo? {
        val target = desc.lowercase()
        return findFirstNode(root) {
            it.contentDescription?.toString()?.lowercase() == target
        }
    }

    private fun findNodeByText(root: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
        val target = text.lowercase()
        return findFirstNode(root) {
            it.text?.toString()?.trim()?.lowercase() == target
        }
    }

    private fun findKeypadDigitNode(root: AccessibilityNodeInfo, digit: String): AccessibilityNodeInfo? {
        val rect = Rect()
        return findFirstNode(root) { node ->
            if (node.text?.toString()?.trim() == digit) {
                node.getBoundsInScreen(rect)
                rect.top >= 1200
            } else {
                false
            }
        }
    }

    private fun findSearchEditText(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        return findFirstNode(root) { node ->
            node.className?.toString() == "android.widget.EditText"
        }
    }

    private fun findNoteEditText(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val rect = Rect()
        return findFirstNode(root) { node ->
            if (node.className?.toString() == "android.widget.EditText") {
                node.getBoundsInScreen(rect)
                rect.top in 450..1050
            } else {
                false
            }
        } ?: findSearchEditText(root)
    }

    private fun categoryListMinTop(root: AccessibilityNodeInfo): Int {
        val searchBox = findSearchEditText(root) ?: return 1520
        val rect = Rect()
        searchBox.getBoundsInScreen(rect)
        return if (rect.bottom > 0) rect.bottom + 4 else 1520
    }

    private fun isHeaderOrSearchLabel(normTxt: String): Boolean =
        normTxt == "chi tieu" || normTxt == "thu nhap" || normTxt.startsWith("tim danh muc")

    private fun findCategoryTextNode(root: AccessibilityNodeInfo, normTarget: String): AccessibilityNodeInfo? {
        val minTop = categoryListMinTop(root)
        val rect = Rect()
        var partialMatch: AccessibilityNodeInfo? = null
        val exact = findFirstNode(root) { node ->
            if (node.className?.toString() == "android.widget.TextView") {
                val txt = node.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty()) {
                    node.getBoundsInScreen(rect)
                    if (rect.top >= minTop) {
                        val normTxt = CategoryCatalog.normalize(txt)
                        if (!isHeaderOrSearchLabel(normTxt)) {
                            if (normTxt == normTarget) return@findFirstNode true
                            if (partialMatch == null && (normTxt.contains(normTarget) || normTarget.contains(normTxt))) {
                                partialMatch = node
                            }
                        }
                    }
                }
            }
            false
        }
        return exact ?: partialMatch
    }

    private fun findFirstCategoryRow(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val minTop = categoryListMinTop(root)
        val rect = Rect()
        return findFirstNode(root) { node ->
            if (node.className?.toString() == "android.widget.TextView" && !node.text.isNullOrBlank()) {
                node.getBoundsInScreen(rect)
                val normTxt = CategoryCatalog.normalize(node.text.toString())
                rect.top >= minTop && rect.bottom <= 2350 && !isHeaderOrSearchLabel(normTxt)
            } else {
                false
            }
        }
    }

    private fun findScrollableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        return findFirstNode(root) { it.isScrollable }
    }

    private fun findFirstNode(
        root: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (predicate(root)) return root
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            val res = findFirstNode(child, predicate)
            if (res != null) return res
        }
        return null
    }

    private fun findClickableSelfOrParent(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var cur = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return node
    }

    private suspend fun clickNodeOrGesture(service: AccessibilityService, node: AccessibilityNodeInfo): Boolean {
        val target = findClickableSelfOrParent(node) ?: node
        val rect = Rect()
        target.getBoundsInScreen(rect)
        if (rect.isEmpty) node.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            if (tapGesture(service, rect.centerX().toFloat(), rect.centerY().toFloat())) {
                return true
            }
        }
        if (target.isClickable) {
            return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        return false
    }

    private suspend fun tapGesture(service: AccessibilityService, x: Float, y: Float): Boolean =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val dispatched = service.dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }
}
