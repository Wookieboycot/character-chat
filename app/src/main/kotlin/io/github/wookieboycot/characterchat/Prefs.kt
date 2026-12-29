package io.github.wookieboycot.characterchat

import android.content.Context
import android.content.SharedPreferences

enum class Unload { AFTER_REPLY, AFTER_LEAVING, WHILE_OPEN }

class Prefs(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var model: String? by text("model")
    var offline: Boolean by flag("offline", false)
    var autoUpdate: Boolean by flag("autoUpdate", true)
    var lastUpdateCheck: Long
        get() = p.getLong("lastUpdateCheck", 0)
        set(v) = p.edit().putLong("lastUpdateCheck", v).apply()
    var unload: Unload
        get() = runCatching { Unload.valueOf(p.getString("unload", null)!!) }.getOrDefault(Unload.AFTER_LEAVING)
        set(v) = p.edit().putString("unload", v.name).apply()
    var unloadMinutes: Int
        get() = p.getInt("unloadMinutes", 2)
        set(v) = p.edit().putInt("unloadMinutes", v.coerceIn(1, 240)).apply()

    /** 0 until a speed test picks one. */
    fun threads(model: Model) = p.getInt("threads-${model.id}", 0)
    fun setThreads(model: Model, n: Int) = p.edit().putInt("threads-${model.id}", n).apply()

    private fun flag(key: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = p.getBoolean(key, default)
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: Boolean) = p.edit().putBoolean(key, value).apply()
    }
    private fun text(key: String) = object : kotlin.properties.ReadWriteProperty<Prefs, String?> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = p.getString(key, null)
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: String?) = p.edit().putString(key, value).apply()
    }
}
