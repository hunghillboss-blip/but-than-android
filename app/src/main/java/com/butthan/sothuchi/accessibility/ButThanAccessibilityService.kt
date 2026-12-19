package com.butthan.sothuchi.accessibility

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.butthan.sothuchi.model.ExpenseItem

class ButThanAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Active automation runs on demand via fillTransactions()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        scope.cancel()
        super.onDestroy()
    }

    fun runAutomation(
        items: List<ExpenseItem>,
        onProgress: (String) -> Unit,
        onComplete: (Int, String) -> Unit
    ) {
        scope.launch {
            val result = SoThuChiAutomator.fillTransactions(this@ButThanAccessibilityService, items, onProgress)
            onComplete(result.first, result.second)
        }
    }

    companion object {
        @Volatile
        var instance: ButThanAccessibilityService? = null
            private set

        fun isReady(): Boolean = instance != null
    }
}
