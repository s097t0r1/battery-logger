package com.example.batterylogger.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.batterylogger.probe.Sampler
import com.example.batterylogger.service.LoggerService
import com.example.batterylogger.session.Mechanism
import com.example.batterylogger.session.SessionStore

/**
 * Тик B или общий контрольный замер.
 *
 * Система держит wake lock только на время onReceive(), поэтому вся работа
 * (несколько binder-вызовов + одна строка в файл, единицы миллисекунд) делается
 * СИНХРОННО здесь. Никаких потоков и goAsync — иначе CPU может уснуть до записи.
 *
 * Сервис намеренно НЕ перезапускаем, если процесс был убит: это изменило бы условия.
 * Такие строки видны по fgs_alive=false и смене pid.
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val s = SessionStore.load(app) ?: return // сессия остановлена или была перезагрузка
        val id = intent.getStringExtra(AlarmScheduler.EXTRA_SESSION)
        if (id != null && id != s.id) return
        when (intent.getStringExtra(AlarmScheduler.EXTRA_KIND)) {
            AlarmScheduler.Kind.ANCHOR_1H.name ->
                Sampler.writeSample(app, s, -1, s.anchor1Elapsed, "anchor_1h")
            AlarmScheduler.Kind.ANCHOR_END.name -> LoggerService.finishSession(app, s, automatic = true)
            AlarmScheduler.Kind.TICK.name, null -> {
                // До версии 1.1 тиковый будильник не содержал kind и session_id.
                if (s.mechanism != Mechanism.ALARM) return
                val slot = intent.getLongExtra(AlarmScheduler.EXTRA_SLOT, -1)
                if (slot < 1) return
                val via = intent.getStringExtra(AlarmScheduler.EXTRA_VIA) ?: return
                Sampler.writeSample(app, s, slot, s.planned(slot), via)
                AlarmScheduler.scheduleNext(app, s)
            }
        }
    }
}
