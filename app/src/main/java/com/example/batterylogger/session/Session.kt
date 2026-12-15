package com.example.batterylogger.session

import java.io.File

const val MINUTE_MS = 60_000L
val intervalOptions = listOf(MINUTE_MS, 5 * MINUTE_MS, 15 * MINUTE_MS)

/** Механизм пробуждения. Пишется в каждую строку и в паспорт. */
enum class Mechanism(val code: String) {
    /** A: Handler.postDelayed. Отсчёт идёт по uptimeMillis, который стоит в глубоком сне. */
    HANDLER("A"),

    /** B: AlarmManager.setExactAndAllowWhileIdle(ELAPSED_REALTIME_WAKEUP). */
    ALARM("B"),
    BASE("BASE"),
    JOB("J");

    val usesGrid: Boolean get() = this == HANDLER || this == ALARM

    fun interval(selectedMs: Long): Long = when (this) {
        BASE -> 0
        JOB -> 15 * MINUTE_MS
        HANDLER, ALARM -> selectedMs.also { require(it in intervalOptions) }
    }
}

/**
 * Параметры одной сессии измерений
 *
 * Плановое время слота считается по фиксированной сетке t0 + n * interval,
 * а НЕ от фактического времени предыдущего срабатывания — иначе дрейф накапливался бы
 * и терялся. Пропущенные слоты видны как разрывы в slot_index (считаются при анализе).
 */
data class Session(
    val id: String,
    val dir: File,
    val t0Elapsed: Long,
    val intervalMs: Long,
    val mechanism: Mechanism,
    val bootCount: Int,
    val anchorOverride: Boolean = false
) {
    val samplesFile: File get() = File(dir, "samples.csv")
    val eventsFile: File get() = File(dir, "events.csv")
    val passportFile: File get() = File(dir, "passport.csv")

    val configCode: String get() =
        if (mechanism == Mechanism.BASE) mechanism.code else "${mechanism.code}-${intervalMs / MINUTE_MS}"

    val anchor1OffsetMs: Long get() = (if (anchorOverride) 2 else 60) * MINUTE_MS
    val endOffsetMs: Long get() = (if (anchorOverride) 20 else 480) * MINUTE_MS
    val anchor1Elapsed: Long get() = t0Elapsed + anchor1OffsetMs
    val endElapsed: Long get() = t0Elapsed + endOffsetMs

    fun planned(slot: Long): Long {
        check(mechanism.usesGrid && intervalMs > 0)
        return t0Elapsed + slot * intervalMs
    }

    /** Первый слот сетки, плановое время которого строго позже now. */
    fun firstSlotAfter(nowElapsed: Long): Long {
        check(mechanism.usesGrid && intervalMs > 0)
        return ((nowElapsed - t0Elapsed).coerceAtLeast(0) / intervalMs) + 1
    }
}
