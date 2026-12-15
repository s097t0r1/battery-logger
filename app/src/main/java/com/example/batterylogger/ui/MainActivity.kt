package com.example.batterylogger.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.batterylogger.io.StorageDirs
import com.example.batterylogger.schedule.AlarmScheduler
import com.example.batterylogger.service.LoggerService
import com.example.batterylogger.session.MINUTE_MS
import com.example.batterylogger.session.Mechanism
import com.example.batterylogger.session.SessionStore
import com.example.batterylogger.session.intervalOptions

/**
 * Минимальный UI без AppCompat и XML-разметки. Никаких таймеров обновления:
 * статус меняется при открытии экрана и записи или удалении сессии.
 */
class MainActivity : Activity() {

    private lateinit var status: TextView
    private val sessionListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "id") refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        val group = RadioGroup(this)
        fun option(title: String) = RadioButton(this).apply {
            id = View.generateViewId()
            text = title
        }
        val mechanisms = mapOf(
            option("BASE · без периодических тиков") to Mechanism.BASE,
            option("A · Handler") to Mechanism.HANDLER,
            option("B · точный будильник") to Mechanism.ALARM,
            option("J · JobScheduler (15 мин)") to Mechanism.JOB
        )
        mechanisms.keys.forEach { group.addView(it) }
        fun mechanism() = mechanisms.getValue(group.findViewById(group.checkedRadioButtonId))
        group.check(mechanisms.keys.first { mechanisms[it] == Mechanism.HANDLER }.id)
        root.addView(group)

        val intervals = RadioGroup(this).apply { orientation = LinearLayout.HORIZONTAL }
        val choices = intervalOptions.associateBy { option("${it / MINUTE_MS} мин") }
        choices.keys.forEach { intervals.addView(it) }
        intervals.check(choices.keys.first().id)
        root.addView(intervals)
        group.setOnCheckedChangeListener { _, _ ->
            intervals.visibility = if (mechanism().usesGrid) View.VISIBLE else View.GONE
        }

        root.addView(Button(this).apply {
            text = "Старт"
            setOnClickListener {
                val interval = choices.getValue(intervals.findViewById(intervals.checkedRadioButtonId))
                start(mechanism(), interval)
            }
        })
        root.addView(Button(this).apply {
            text = "Стоп"
            setOnClickListener {
                SessionStore.load(this@MainActivity)?.let { session ->
                    LoggerService.finishSession(this@MainActivity, session, automatic = false)
                }
            }
        })
        root.addView(Button(this).apply {
            text = "Поделиться последней сессией"
            setOnClickListener {
                val intent = ShareHelper.buildIntent(this@MainActivity)
                if (intent == null) {
                    Toast.makeText(this@MainActivity, "Пока нечего отправлять", Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(intent)
                }
            }
        })
        if (Build.VERSION.SDK_INT >= 31) {
            root.addView(Button(this).apply {
                text = "Разрешение на точные будильники (для всех режимов)"
                setOnClickListener {
                    startActivity(
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))
                    )
                }
            })
        }

        status = TextView(this).apply { setTextIsSelectable(true); setPadding(0, pad, 0, 0) }
        root.addView(status)
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(root) })

        // Android 13+: без разрешения FGS работает, но уведомление видно только в Task Manager.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onStart() {
        super.onStart()
        SessionStore.preferences(this).registerOnSharedPreferenceChangeListener(sessionListener)
    }

    override fun onStop() {
        SessionStore.preferences(this).unregisterOnSharedPreferenceChangeListener(sessionListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun start(m: Mechanism, interval: Long) {
        if (!AlarmScheduler.canSchedule(this)) {
            Toast.makeText(this, "Сначала выдайте разрешение на точные будильники", Toast.LENGTH_LONG).show()
            return
        }
        startForegroundService(
            Intent(this, LoggerService::class.java)
                .setAction(LoggerService.ACTION_START)
                .putExtra(LoggerService.EXTRA_MECHANISM, m.name)
                .putExtra(LoggerService.EXTRA_INTERVAL_MS, interval)
        )
    }

    private fun refresh() {
        val s = SessionStore.load(this)
        val root = StorageDirs.root(this)
        status.text = buildString {
            if (s == null) {
                append("Сессия не активна.\n")
            } else {
                append("Сессия: ${s.id}\nКонфигурация: ${s.configCode}\n")
                append("Сервис жив в этом процессе: ${LoggerService.alive}\n")
                if (!LoggerService.alive) append("(процесс перезапускался — см. process_exits.csv)\n")
                append("\nФайлы:\n${s.dir.absolutePath}\n")
            }
            append("\nЗабрать всё:\nadb pull ${root.absolutePath}/ .\n")
            if (Build.VERSION.SDK_INT >= 31) {
                append("\ncanScheduleExactAlarms: ${AlarmScheduler.canSchedule(this@MainActivity)}\n")
            }
        }
    }
}
