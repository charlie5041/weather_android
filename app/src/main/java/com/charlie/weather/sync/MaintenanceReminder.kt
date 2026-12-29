package com.charlie.weather.sync

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.charlie.weather.MainActivity
import com.charlie.weather.R
import com.charlie.weather.data.AppSettings
import com.charlie.weather.data.Garage
import com.charlie.weather.data.Journey
import com.charlie.weather.data.JourneyStore
import com.charlie.weather.data.Maintenance
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * 保養到期通知：騎完一趟時檢查（里程），另外每幾個小時在背景檢查一次（天數，例如輪胎打氣每 7 天），
 * 沒騎車也會提醒。每一輪只通知一次，按了「剛換好」或「只重新計算」後才會再通知。
 */
object MaintenanceReminder {
    private const val ID = 5099
    private const val PERIODIC = "maintenance_reminder"

    /** 背景檢查只在這段時間發通知，半夜不吵人（沒發的下一次檢查再發） */
    private val QUIET_END = LocalTime.of(8, 0)
    private val QUIET_START = LocalTime.of(21, 0)

    suspend fun check(app: Context, journeys: List<Journey>) {
        val settings = AppSettings(app)
        val garage = settings.garage
        val items = garage.items.takeIf { it.isNotEmpty() } ?: return
        // 用手填里程算出的平均每天里程補上沒記錄足跡的那幾天，沒開足跡也會準時提醒
        val odometer = Garage.odometerKm(garage, journeys)
        val due = Maintenance.toNotify(Maintenance.statuses(items, journeys, odometer))
        if (due.isEmpty()) return
        settings.maintenanceJson = Maintenance.toJson(Maintenance.markNotified(items, due.map { it.item }))
        val names = due.joinToString("、") { it.item.name }
        notify(app, "${names}到期了", "做好後到足跡 → 愛車記一筆保養，或按「只重新計算」")
    }

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<Worker>(6, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private fun notify(app: Context, title: String, text: String) {
        try {
            NotificationManagerCompat.from(app).notify(
                ID,
                NotificationCompat.Builder(app, WeatherNotifier.CHANNEL_RIDE)
                    .setSmallIcon(R.drawable.ic_stat_weather)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setContentIntent(
                        PendingIntent.getActivity(
                            app, 4,
                            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        ),
                    )
                    .setAutoCancel(true)
                    .build(),
            )
        } catch (e: SecurityException) {
            // 沒有通知權限
        }
    }

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val now = LocalTime.now()
            if (now.isBefore(QUIET_END) || !now.isBefore(QUIET_START)) return Result.success()
            check(applicationContext, JourneyStore(applicationContext).list())
            return Result.success()
        }
    }
}
