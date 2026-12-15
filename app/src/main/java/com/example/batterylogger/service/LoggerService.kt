package com.example.batterylogger.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import com.example.batterylogger.io.DevicePassport
import com.example.batterylogger.io.EventLog
import com.example.batterylogger.io.StorageDirs
import com.example.batterylogger.probe.Sampler
import com.example.batterylogger.schedule.AlarmScheduler
import com.example.batterylogger.schedule.HandlerScheduler
import com.example.batterylogger.schedule.TickJobService
import com.example.batterylogger.session.MINUTE_MS
import com.example.batterylogger.session.Mechanism
import com.example.batterylogger.session.Session
import com.example.batterylogger.session.SessionStore
import com.example.batterylogger.ui.MainActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Foreground service типа connectedDevice.
 *
 * FGS держится во всех конфигурациях — так у процесса одинаковый приоритет
 * (не попадает в cached/freezer), и между конфигурациями различается только таймер.
 *
 * START_NOT_STICKY: если система убьёт процесс, мы НЕ просим её перезапустить сервис —
 * гибель должна остаться видимой в данных (process_exits.csv, разрыв в samples.csv).
 * Если хотите измерять «с перезапуском», это отдельное условие эксперимента: START_STICKY.
 */
class LoggerService : Service() {

    companion object {
        const val ACTION_START = "com.example.batterylogger.START"
        const val EXTRA_MECHANISM = "mechanism"
        const val EXTRA_INTERVAL_MS = "interval_ms"
        const val EXTRA_ANCHOR_OVERRIDE = "anchor_override"

        const val CHANNEL_ID = "logger"
        private const val NOTIF_ID = 1

        /** Жив ли экземпляр сервиса в текущем процессе (пишется в каждую строку). */
        @Volatile private var instance: LoggerService? = null
        val alive: Boolean get() = instance != null

        // Вызывается на главном потоке из Activity или AlarmReceiver даже в новом процессе.
        fun finishSession(ctx: Context, s: Session, automatic: Boolean) {
            val service = instance
            service?.stopHandler()
            if (automatic) {
                Sampler.writeSample(ctx, s, -1, s.endElapsed, "anchor_end")
            } else {
                Sampler.writeSample(ctx, s, -1, -1, "stop")
            }
            AlarmScheduler.cancel(ctx)
            TickJobService.cancel(ctx)
            if (automatic) EventLog.write(s, "AUTO_STOP") else EventLog.write(s, "SESSION_STOP", "user")
            SessionStore.clear(ctx)
            service?.closeForeground()
        }

        fun createChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            // IMPORTANCE_LOW: без звука и всплывания. Уведомление НИКОГДА не обновляется —
            // каждое обновление = лишняя работа системы.
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Логгер", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private var session: Session? = null
    private var thread: HandlerThread? = null
    private var handlerScheduler: HandlerScheduler? = null
    private var stopRequested = false

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                // startForeground — первым делом, до любой работы (требование startForegroundService).
                goForeground()
                val m = Mechanism.valueOf(intent.getStringExtra(EXTRA_MECHANISM) ?: Mechanism.HANDLER.name)
                val interval = m.interval(intent.getLongExtra(EXTRA_INTERVAL_MS, MINUTE_MS))
                startSession(m, interval, intent.getBooleanExtra(EXTRA_ANCHOR_OVERRIDE, false))
            }
            else -> stopSelf() // неожиданный запуск без действия
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("Логгер батареи работает")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        // На Android 14+ без FOREGROUND_SERVICE_CONNECTED_DEVICE и предусловия (CHANGE_WIFI_STATE)
        // здесь будет SecurityException.
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    }

    private fun startSession(m: Mechanism, interval: Long, anchorOverride: Boolean) {
        if (session != null) return // уже идёт в этом процессе

        if (!AlarmScheduler.canSchedule(this)) {
            closeForeground()
            return
        }
        stopRequested = false

        // Сессия могла «осиротеть»: процесс убит, а prefs и будильник остались.
        SessionStore.load(this)?.let { old ->
            AlarmScheduler.cancel(this)
            TickJobService.cancel(this)
            EventLog.write(old, "SESSION_SUPERSEDED", "new session started")
        }

        val now = SystemClock.elapsedRealtime()
        val id = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + "_" + m.name.lowercase()
        val dir = File(StorageDirs.root(this), "sessions/$id").apply { mkdirs() }
        val s = Session(id, dir, now, interval, m, SessionStore.currentBootCount(this), anchorOverride)
        session = s
        SessionStore.save(this, s)

        DevicePassport.write(this, s)
        EventLog.write(s, "SESSION_START", m.name)

        Sampler.writeSample(this, s, 0, s.t0Elapsed, "start")
        AlarmScheduler.scheduleAnchors(this, s)
        when (m) {
            Mechanism.BASE -> Unit
            Mechanism.ALARM -> AlarmScheduler.scheduleNext(this, s)
            Mechanism.JOB -> if (!TickJobService.schedule(this, s)) {
                EventLog.write(s, "JOB_SCHEDULE_FAILED")
                AlarmScheduler.cancel(this)
                SessionStore.clear(this)
                closeForeground()
            }
            Mechanism.HANDLER -> {
                val t = HandlerThread("logger").apply { start() }
                thread = t
                handlerScheduler = HandlerScheduler(Handler(t.looper), s) { slot, planned, via ->
                    Sampler.writeSample(this, s, slot, planned, via)
                }.also { it.start() }
            }
        }
    }

    private fun stopHandler() {
        handlerScheduler?.stop()
        thread?.quitSafely()
        handlerScheduler = null
        thread = null
    }

    private fun closeForeground() {
        stopRequested = true
        session = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // Уничтожение без запроса пользователя (например, кнопка Stop в Task Manager).
        // Убийство процесса сюда НЕ попадает — оно видно в process_exits.csv.
        if (!stopRequested) {
            stopHandler()
            session?.let { EventLog.write(it, "FGS_DESTROYED_UNEXPECTEDLY") }
        }
        if (instance === this) instance = null
        super.onDestroy()
    }
}
