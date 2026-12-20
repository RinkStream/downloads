package com.rinkstream.pricehawk.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rinkstream.pricehawk.MainActivity
import com.rinkstream.pricehawk.R
import com.rinkstream.pricehawk.core.Alert
import com.rinkstream.pricehawk.data.Repository
import java.util.concurrent.TimeUnit

/** Periodic background check of every tracked item. */
class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = Repository.get(applicationContext)
        val alerts = repo.checkAll()
        Notifier.show(applicationContext, alerts)
        return Result.success()
    }
}

object Scheduler {
    private const val WORK = "price-check"

    fun schedule(context: Context, hours: Int, replace: Boolean = false) {
        val request = PeriodicWorkRequestBuilder<CheckWorker>(hours.coerceAtLeast(1).toLong(), TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK,
            if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}

object Notifier {
    const val CHANNEL = "price_alerts"
    const val EXTRA_ITEM_ID = "item_id"

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "Price alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Price drops, target prices and items back in stock"
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(context: Context, alerts: List<Alert>) {
        if (alerts.isEmpty() || !canNotify(context)) return
        val nm = NotificationManagerCompat.from(context)
        for (alert in alerts) {
            val open = Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_ITEM_ID, alert.itemId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, alert.itemId.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(alert.title)
                .setContentText(alert.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(alert.text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pending)
            alert.url?.let { url ->
                val buy = PendingIntent.getActivity(
                    context, url.hashCode(), Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)),
                    PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(0, "Open store", buy)
            }
            try {
                nm.notify(alert.itemId.hashCode() * 31 + alert.kind.ordinal, builder.build())
            } catch (_: SecurityException) {
                // Permission revoked between the check and now.
            }
        }
    }
}
