package com.example.batterylogger.session

import java.io.File

object SessionChecks {
    @JvmStatic
    fun main(args: Array<String>) {
        val t0 = 1_234_567L
        for (m in Mechanism.entries) {
            for (minutes in listOf(1, 5, 15)) {
                val interval = m.interval(minutes * MINUTE_MS)
                val s = Session("test", File("."), t0, interval, m, 1)
                val expectedCode = when (m) {
                    Mechanism.HANDLER -> "A-$minutes"
                    Mechanism.ALARM -> "B-$minutes"
                    Mechanism.BASE -> "BASE"
                    Mechanism.JOB -> "J-15"
                }
                check(s.configCode == expectedCode)
                check(s.anchor1Elapsed == t0 + 3_600_000)
                check(s.endElapsed == t0 + 28_800_000)
                val quick = s.copy(anchorOverride = true)
                check(quick.anchor1Elapsed == t0 + 120_000)
                check(quick.endElapsed == t0 + 1_200_000)
                when (m) {
                    Mechanism.HANDLER, Mechanism.ALARM -> {
                        check(interval == minutes * MINUTE_MS)
                        check(s.planned(0) == t0)
                        check(s.planned(10) == t0 + 10 * interval)
                        check(s.firstSlotAfter(t0) == 1L)
                        check(s.firstSlotAfter(t0 + 10 * interval - 1) == 10L)
                        check(s.firstSlotAfter(t0 + 10 * interval) == 11L)
                        check(s.firstSlotAfter(t0 + 10 * interval + 1) == 11L)
                    }
                    Mechanism.BASE, Mechanism.JOB -> {
                        check(interval == if (m == Mechanism.BASE) 0L else 900_000L)
                        check(runCatching { s.firstSlotAfter(t0) }.exceptionOrNull() is IllegalStateException)
                        check(runCatching { s.planned(1) }.exceptionOrNull() is IllegalStateException)
                    }
                }
            }
        }
        println("Session checks passed")
    }
}
