package com.example.batterylogger.ui

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import com.example.batterylogger.schedule.AlarmScheduler
import com.example.batterylogger.service.LoggerService
import com.example.batterylogger.session.MINUTE_MS
import com.example.batterylogger.session.Mechanism

/** Закрытый разрешением DUMP вход для adb. У сервиса остаётся exported=false. */
class QuickRunActivity : Activity() {
    override fun onResume() {
        super.onResume()
        val mechanism = Mechanism.entries.find { it.name == intent.getStringExtra(LoggerService.EXTRA_MECHANISM) }
        val interval = intent.getLongExtra(LoggerService.EXTRA_INTERVAL_MS, MINUTE_MS)
        if (!AlarmScheduler.canSchedule(this)) {
            Toast.makeText(this, "Требуется разрешение на точные будильники", Toast.LENGTH_LONG).show()
        } else if (mechanism != null && runCatching { mechanism.interval(interval) }.isSuccess) {
            startForegroundService(Intent(this, LoggerService::class.java)
                .setAction(LoggerService.ACTION_START)
                .putExtra(LoggerService.EXTRA_MECHANISM, mechanism.name)
                .putExtra(LoggerService.EXTRA_INTERVAL_MS, interval)
                .putExtra(LoggerService.EXTRA_ANCHOR_OVERRIDE, true))
        } else {
            Toast.makeText(this, "Проверьте mechanism и interval_ms", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
