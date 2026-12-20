package com.twinkletrim.app.data

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.twinkletrim.app.MainActivity
import com.twinkletrim.app.R
import com.twinkletrim.app.domain.Holidays
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId

/**
 * "Your house is ready for Halloween": one notification when each decorating season opens, for the house the
 * person last looked at. No account and nothing leaves the phone: the address is in local settings and the
 * alarm is an inexact AlarmManager alarm (no exact-alarm permission), re-armed at boot and on every launch.
 * Nothing is scheduled until the person has looked at a house of their own.
 */
object SeasonReminder {
    const val ACTION = "com.twinkletrim.app.SEASON_REMINDER"
    const val EXTRA_HOLIDAY = "season"
    private const val CHANNEL = "seasons"
    /** Local hour the reminder goes out on the season's first day. */
    private const val HOUR = 10

    /** Arm the alarm for the next season to open, or clear it when there's no house to remind about. */
    fun schedule(ctx: Context, holidays: List<HolidaySpec>? = null) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val house = Settings(ctx).recent.firstOrNull()
        val next = Holidays.nextStart(LocalDate.now(), holidays ?: CatalogRepository(ctx).catalog().holidays)
        if (house == null || next == null) { am.cancel(alarm(ctx, null)); return }
        val (spec, day) = next
        val at = day.atTime(HOUR, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        am.set(AlarmManager.RTC_WAKEUP, at, alarm(ctx, spec.id))
    }

    /** Post the reminder for [holidayId] if its season has opened, it wasn't announced this year, and notifications are allowed. */
    fun notify(ctx: Context, holidayId: String, today: LocalDate = LocalDate.now()) {
        val settings = Settings(ctx)
        val house = settings.recent.firstOrNull() ?: return
        val spec = CatalogRepository(ctx).catalog().holidays.firstOrNull { it.id == holidayId } ?: return
        if (!Holidays.contains(spec, MonthDay.from(today))) return
        val tag = "$holidayId-${today.year}"
        if (settings.remindedSeason == tag) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Holiday seasons", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "When a decorating season opens for your house" })
        val open = Intent(ctx, MainActivity::class.java).setAction(ACTION).putExtra(EXTRA_HOLIDAY, holidayId)
        val street = house.substringBefore(',').trim()
        nm.notify(1, NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_star)
            .setContentTitle("$street is ready for ${spec.name}")
            .setContentText(spec.tagline.ifBlank { "See it decorated" })
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build())
        settings.remindedSeason = tag
    }

    private fun alarm(ctx: Context, holidayId: String?): PendingIntent {
        val i = Intent(ctx, SeasonReminderReceiver::class.java).setAction(ACTION)
        holidayId?.let { i.putExtra(EXTRA_HOLIDAY, it) }
        return PendingIntent.getBroadcast(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** The reminder alarm firing, or the phone restarting / the app updating (alarms don't survive either). */
class SeasonReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == SeasonReminder.ACTION) intent.getStringExtra(SeasonReminder.EXTRA_HOLIDAY)?.let { SeasonReminder.notify(ctx, it) }
        SeasonReminder.schedule(ctx)
    }
}
