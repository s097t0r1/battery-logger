package com.example.batterylogger.schedule

import android.os.Handler
import android.os.SystemClock
import com.example.batterylogger.session.Session

/**
 * Механизм A. Handler.postDelayed отсчитывает задержку по SystemClock.uptimeMillis(),
 * который НЕ идёт, пока CPU в глубоком сне. Поэтому при выключенном экране тик
 * сработает только тогда, когда устройство разбудит кто-то другой.
 * Это и измеряется: lateness_ms и разрывы slot_index.
 *
 * Задержку считаем от сетки в elapsedRealtime, а не «60 с от прошлого тика».
 */
class HandlerScheduler(
    private val handler: Handler,
    private val session: Session,
    private val onTick: (slot: Long, planned: Long, via: String) -> Unit
) {
    private var nextSlot = 0L
    private var running = false

    private val tick = object : Runnable {
        override fun run(): Unit = synchronized(this@HandlerScheduler) {
            if (!running) return@synchronized
            val slot = nextSlot
            onTick(slot, session.planned(slot), "handler")
            scheduleNext()
        }
    }

    @Synchronized
    fun start() {
        running = true
        scheduleNext()
    }

    // Дожидаемся записи уже начатого тика, затем снимаем следующий.
    @Synchronized
    fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }

    private fun scheduleNext() {
        val now = SystemClock.elapsedRealtime()
        nextSlot = session.firstSlotAfter(now) // пропущенные слоты не догоняем — они станут разрывом
        val delay = (session.planned(nextSlot) - now).coerceAtLeast(0)
        handler.postDelayed(tick, delay)
    }
}
