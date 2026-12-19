package com.butthan.sothuchi

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class ButThanApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Bút Thần - Lắng nghe & Nút nổi",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Giữ Bút Thần sẵn sàng nghe lệnh \"Hey Bút Thần\" và hiện nút nổi"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "but_than_service_channel"
    }
}
