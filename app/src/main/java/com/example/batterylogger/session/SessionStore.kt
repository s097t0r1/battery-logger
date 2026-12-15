package com.example.batterylogger.session

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import java.io.File

/**
 * Хранение активной сессии в SharedPreferences.
 * Нужно потому, что в механизме B будильник может разбудить уже НОВЫЙ процесс
 * (старый убит), и приёмнику надо знать, куда писать.
 * Пишется только при старте/стопе — на каждом тике диск не трогаем.
 */
object SessionStore {
    private const val PREFS = "session"

    fun preferences(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(ctx: Context, s: Session) {
        preferences(ctx).edit()
            .putString("id", s.id)
            .putString("dir", s.dir.absolutePath)
            .putLong("t0", s.t0Elapsed)
            .putLong("interval", s.intervalMs)
            .putString("mechanism", s.mechanism.name)
            .putInt("boot", s.bootCount)
            .putBoolean("anchor_override", s.anchorOverride)
            .commit() // синхронно: старт сессии — редкое событие, потерять его нельзя
    }

    /**
     * Возвращает сессию или null. Если устройство перезагружалось, elapsedRealtime обнулился,
     * сетка сессии недействительна — такую сессию считаем завершённой.
     */
    fun load(ctx: Context): Session? {
        val p = preferences(ctx)
        val id = p.getString("id", null) ?: return null
        val boot = p.getInt("boot", -1)
        if (boot != currentBootCount(ctx)) return null
        return Session(
            id = id,
            dir = File(p.getString("dir", "")!!),
            t0Elapsed = p.getLong("t0", 0),
            intervalMs = p.getLong("interval", 60_000),
            mechanism = Mechanism.valueOf(p.getString("mechanism", Mechanism.HANDLER.name)!!),
            bootCount = boot,
            anchorOverride = p.getBoolean("anchor_override", false)
        )
    }

    fun clear(ctx: Context) {
        // clear() в Android 10 не оповещает слушателей. Удаляем ключи одной транзакцией.
        val prefs = preferences(ctx)
        val edit = prefs.edit()
        prefs.all.keys.forEach { edit.remove(it) }
        edit.commit()
    }

    /** Settings.Global.BOOT_COUNT (API 24+): номер загрузки устройства. */
    fun currentBootCount(ctx: Context): Int =
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
}
