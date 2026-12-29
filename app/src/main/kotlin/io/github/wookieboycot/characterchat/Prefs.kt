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

    /** What every character does, unless it has its own settings. */
    var timing: Timing
        get() = Timing.load(p.getString("timing", null)) ?: Timing()
        set(v) = p.edit().putString("timing", v.save()).apply()
    var saverTiming: Timing
        get() = Timing.load(p.getString("saverTiming", null)) ?: Timing.saver
        set(v) = p.edit().putString("saverTiming", v.save()).apply()
    var quiet: Quiet
        get() = Quiet.load(p.getString("quiet", null)) ?: Quiet()
        set(v) = p.edit().putString("quiet", v.save()).apply()
    /** Use the smaller model for replies that are written while the app is closed. */
    var lightWhenClosed: Boolean by flag("lightWhenClosed", false)
    /** When the last unusual end of the app was that has been looked at. */
    var lastEnd: Long
        get() = p.getLong("lastEnd", 0)
        set(v) = p.edit().putLong("lastEnd", v).apply()
    /** Models that Android closed the app for. They don't get their own copy in memory any more. */
    var tooBig: Set<String>
        get() = p.getStringSet("tooBig", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("tooBig", v).apply()
    /** The model that is in memory right now, to know which one it was after Android closed the app. */
    var inMemory: String? by text("inMemory")

    /** Below this battery level, the power saver settings apply too. 0 is off. */
    var saverBelow: Int
        get() = p.getInt("saverBelow", 0)
        set(v) = p.edit().putInt("saverBelow", v.coerceIn(0, 99)).apply()
    /** The background for characters that don't have their own. */
    var background: Background
        get() = Background.load(p.getString("background", null))
        set(v) = p.edit().putString("background", v.save()).apply()

    fun forBackup(): Map<String, String> = listOf("timing", "saverTiming", "quiet", "background").mapNotNull { k -> p.getString(k, null)?.let { k to it } }.toMap() + ("saverBelow" to "$saverBelow")
    fun fromBackup(m: Map<String, String>) {
        Timing.load(m["timing"])?.let { timing = it }; Timing.load(m["saverTiming"])?.let { saverTiming = it }; Quiet.load(m["quiet"])?.let { quiet = it }
        m["background"]?.let { background = Background.load(it) }; m["saverBelow"]?.toIntOrNull()?.let { saverBelow = it }
    }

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
