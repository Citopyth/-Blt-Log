package com.citopyth.btguard.guard

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.citopyth.btguard.R
import com.citopyth.btguard.bt.Bt
import com.citopyth.btguard.core.AlertLevel
import com.citopyth.btguard.data.Prefs
import com.citopyth.btguard.service.ActionReceiver
import com.citopyth.btguard.ui.MainActivity

object Alarm {
    // Channel settings (sound, importance) are fixed once created; bump the
    // suffix whenever they change.
    private const val CH_SIREN = "siren_v2"
    private const val CH_INFO = "info_v2"
    const val CH_WATCH = "watch_v2"

    const val WATCH_NOTIFICATION_ID = 1
    private const val STOPPED_NOTIFICATION_ID = 2

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val siren = NotificationChannel(CH_SIREN, "Erwischt-Alarm (Sirene)", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Lauter Alarm bei blockierten Geräten, fremden Eingabegeräten und Treffern in der Falle"
            setSound(alarmSound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 900)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val info = NotificationChannel(CH_INFO, "Hinweise", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Neue Geräte, Kopplungen und Kurzkontakte ohne Sirene"
        }
        val watch = NotificationChannel(CH_WATCH, "Wächter aktiv", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Dauerhafte Anzeige, solange der Wächter im Hintergrund läuft"
            setShowBadge(false)
        }
        nm.createNotificationChannels(listOf(siren, info, watch))
    }

    /**
     * Posts an alert. [address] adds "Vertrauen"/"Blockieren" actions and makes
     * repeated alerts for the same device replace each other.
     */
    @SuppressLint("MissingPermission")
    fun alert(ctx: Context, level: AlertLevel, title: String, text: String, address: String? = null, tag: String = "conn") {
        if (level == AlertLevel.NONE || !Bt.canNotify(ctx)) return
        ensureChannels(ctx)
        val loud = level == AlertLevel.SIREN && Prefs.sirenEnabled(ctx)
        val builder = NotificationCompat.Builder(ctx, if (loud) CH_SIREN else CH_INFO)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(if (loud) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_STATUS)
            .setPriority(if (loud) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
        if (address != null) {
            builder.addAction(0, "Vertrauen", ActionReceiver.pending(ctx, ActionReceiver.ACTION_TRUST, address))
            builder.addAction(0, "Blockieren", ActionReceiver.pending(ctx, ActionReceiver.ACTION_BLOCK, address))
        }
        val id = (tag + (address ?: System.nanoTime().toString())).hashCode()
        runCatching { NotificationManagerCompat.from(ctx).notify(id, builder.build()) }
    }

    fun cancel(ctx: Context, address: String, tag: String = "conn") {
        runCatching { NotificationManagerCompat.from(ctx).cancel((tag + address).hashCode()) }
    }

    fun watchNotification(ctx: Context, text: String): Notification {
        ensureChannels(ctx)
        return NotificationCompat.Builder(ctx, CH_WATCH)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle("Blt-Logger · Wächter aktiv")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp(ctx))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** Shown when Android refused to restart the watcher in the background. */
    @SuppressLint("MissingPermission")
    fun watchStopped(ctx: Context) {
        if (!Bt.canNotify(ctx)) return
        ensureChannels(ctx)
        val n = NotificationCompat.Builder(ctx, CH_INFO)
            .setSmallIcon(R.drawable.ic_stat_guard)
            .setContentTitle("Wächter wurde vom System beendet")
            .setContentText("Tippen, um ihn wieder zu starten. Tipp: Akku-Optimierung für die App ausschalten.")
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(STOPPED_NOTIFICATION_ID, n) }
    }

    fun clearWatchStopped(ctx: Context) {
        runCatching { NotificationManagerCompat.from(ctx).cancel(STOPPED_NOTIFICATION_ID) }
    }

    fun test(ctx: Context) {
        alert(ctx, AlertLevel.SIREN, "🚨 Erwischt! (Test)", "So klingt der Alarm, wenn sich ein fremdes Gerät verbindet.", tag = "test")
    }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx,
        0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
