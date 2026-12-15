package com.example.batterylogger.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.example.batterylogger.io.EventLog
import com.example.batterylogger.session.Session

object AlarmScheduler {
    enum class Kind(val requestCode: Int) { TICK(1), ANCHOR_1H(2), ANCHOR_END(3) }
    const val EXTRA_SLOT = "slot"
    const val EXTRA_VIA = "via"
    const val EXTRA_KIND = "kind"
    const val EXTRA_SESSION = "session_id"
    private var lastTickVia: String? = null

    fun canSchedule(ctx: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun scheduleAnchors(ctx: Context, s: Session) {
        schedule(ctx, s, Kind.ANCHOR_1H, s.anchor1Elapsed)
        schedule(ctx, s, Kind.ANCHOR_END, s.endElapsed)
    }

    fun scheduleNext(ctx: Context, s: Session) {
        val slot = s.firstSlotAfter(SystemClock.elapsedRealtime())
        schedule(ctx, s, Kind.TICK, s.planned(slot), slot)
    }

    private fun schedule(ctx: Context, s: Session, kind: Kind, at: Long, slot: Long = -1) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        fun pending(via: String) = PendingIntent.getBroadcast(
            ctx, kind.requestCode, Intent(ctx, AlarmReceiver::class.java)
                .putExtra(EXTRA_SESSION, s.id).putExtra(EXTRA_KIND, kind.name)
                .putExtra(EXTRA_SLOT, slot).putExtra(EXTRA_VIA, via),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        var via = "exact_allow_idle"
        try {
            if (!canSchedule(ctx)) throw SecurityException("canScheduleExactAlarms=false")
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(via))
        } catch (e: SecurityException) {
            via = "inexact_allow_idle"
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(via))
            if (kind != Kind.TICK || lastTickVia != via) {
                EventLog.write(s, "EXACT_ALARM_UNAVAILABLE", "${kind.name}: ${e.message}")
            }
        }
        if (kind == Kind.TICK) {
            if (lastTickVia == "inexact_allow_idle" && via == "exact_allow_idle") {
                EventLog.write(s, "EXACT_ALARM_RESTORED")
            }
            lastTickVia = via
        }
    }

    fun cancel(ctx: Context) {
        for (kind in Kind.entries) {
            val pi = PendingIntent.getBroadcast(
                ctx, kind.requestCode, Intent(ctx, AlarmReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            ) ?: continue
            ctx.getSystemService(AlarmManager::class.java).cancel(pi)
            pi.cancel()
        }
        lastTickVia = null
    }
}
