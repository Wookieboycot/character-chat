package io.github.wookieboycot.characterchat

import android.content.Context
import android.content.SharedPreferences

enum class Unload { AFTER_REPLY, AFTER_LEAVING, WHILE_OPEN }

class Prefs(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var model: String? by text("model")
    var offline: Boolean by flag("offline", false)
    var autoUpdate: Boolean by flag("autoUpdate", false)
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

    var lock: Boolean by flag("lock", false)
    var lockAfter: Int by minutes("lockAfter", 1, 0..240)
    /** 0 is the same as the phone, 1 is always on, 2 is always off. */
    var dark: Int by minutes("dark", 0, 0..2)
    var black: Boolean by flag("black", false)
    fun applyDark(c: Context) {
        val m = c.getSystemService(android.app.UiModeManager::class.java)
        m.setApplicationNightMode(when (dark) { 1 -> android.app.UiModeManager.MODE_NIGHT_YES; 2 -> android.app.UiModeManager.MODE_NIGHT_NO; else -> android.app.UiModeManager.MODE_NIGHT_AUTO })
    }
    /** Background work stops when the phone is only warm, instead of when it is hot. */
    var coolOnly: Boolean by flag("coolOnly", false)
    /** No background replies while one of these is on the screen. */
    var games: Set<String>
        get() = p.getStringSet("games", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("games", v).apply()

    var weatherFrom: WeatherFrom
        get() = WeatherFrom.entries.firstOrNull { it.name == p.getString("weatherFrom", null) } ?: WeatherFrom.TYPED
        set(v) = p.edit().putString("weatherFrom", v.name).apply()
    var weather: String by words("weather")
    var weatherTime: Long
        get() = p.getLong("weatherTime", 0)
        set(v) = p.edit().putLong("weatherTime", v).apply()
    var weatherApp: String by words("weatherApp")
    /** The city that was typed in, and where it is. */
    var city: String by words("city")
    var cityAt: String by words("cityAt")
    var birthday: String by words("birthday")
    var steps: String? by text("steps")
    var forgetNotices: Int by minutes("forgetNotices", 360, 5..1440)
    var forgetWeather: Int by minutes("forgetWeather", 180, 10..10080)
    var queueMost: Int by minutes("queueMost", 10, 1..30)

    /** Below this battery level, the power saver settings apply too. 0 is off. */
    var saverBelow: Int
        get() = p.getInt("saverBelow", 0)
        set(v) = p.edit().putInt("saverBelow", v.coerceIn(0, 99)).apply()
    /** The background for characters that don't have their own. */
    var background: Background
        get() = Background.load(p.getString("background", null))
        set(v) = p.edit().putString("background", v.save()).apply()

    fun forBackup(): Map<String, String> = listOf("timing", "saverTiming", "quiet", "background").mapNotNull { k -> p.getString(k, null)?.let { k to it } }.toMap() + ("saverBelow" to "$saverBelow") +
        p.all.filterKeys { it in KEPT }.mapNotNull { (k, v) -> kept(v)?.let { "more.$k" to it } }
    fun fromBackup(m: Map<String, String>) {
        Timing.load(m["timing"])?.let { timing = it }; Timing.load(m["saverTiming"])?.let { saverTiming = it }; Quiet.load(m["quiet"])?.let { quiet = it }
        m["background"]?.let { background = Background.load(it) }; m["saverBelow"]?.toIntOrNull()?.let { saverBelow = it }
        val e = p.edit()
        for ((name, type) in KEPT) when (val v = unpack(m["more.$name"], type)) { is Boolean -> e.putBoolean(name, v); is Int -> e.putInt(name, v); is String -> e.putString(name, v); is Set<*> -> e.putStringSet(name, v.map { it.toString() }.toSet()) }
        e.commit()
        // Setting them once more keeps every number inside its limits.
        unloadMinutes = unloadMinutes; lockAfter = lockAfter; dark = dark; forgetNotices = forgetNotices; forgetWeather = forgetWeather; queueMost = queueMost
    }

    /** 0 until a speed test picks one. */
    fun threads(model: Model) = p.getInt("threads-${model.id}", 0)
    fun readThreads(model: Model) = p.getInt("read-threads-${model.id}", 0)
    fun setThreads(model: Model, write: Int, read: Int) = p.edit().putInt("threads-${model.id}", write).putInt("read-threads-${model.id}", read).apply()

    private fun words(key: String) = object : kotlin.properties.ReadWriteProperty<Prefs, String> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = p.getString(key, null) ?: ""
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: String) = p.edit().putString(key, value).apply()
    }
    private fun minutes(key: String, default: Int, range: IntRange) = object : kotlin.properties.ReadWriteProperty<Prefs, Int> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = p.getInt(key, default)
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: Int) = p.edit().putInt(key, value.coerceIn(range)).apply()
    }
    private fun flag(key: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = p.getBoolean(key, default)
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: Boolean) = p.edit().putBoolean(key, value).apply()
    }
    private fun text(key: String) = object : kotlin.properties.ReadWriteProperty<Prefs, String?> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = p.getString(key, null)
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: String?) = p.edit().putString(key, value).apply()
    }

    companion object {
        /** The other settings that go into a backup, and what kind they are. What only makes sense on one phone stays out. */
        val KEPT = mapOf("model" to 's', "offline" to 'b', "autoUpdate" to 'b', "unload" to 's', "unloadMinutes" to 'i', "lightWhenClosed" to 'b', "lock" to 'b', "lockAfter" to 'i', "dark" to 'i', "black" to 'b',
            "coolOnly" to 'b', "games" to 'l', "weatherFrom" to 's', "weatherApp" to 's', "city" to 's', "cityAt" to 's', "birthday" to 's', "forgetNotices" to 'i', "forgetWeather" to 'i', "queueMost" to 'i')

        fun kept(v: Any?): String? = when (v) { is Boolean, is Int, is String -> v.toString(); is Set<*> -> v.joinToString("\n"); else -> null }
        /** Null for anything that isn't what it should be. */
        fun unpack(t: String?, type: Char): Any? = when {
            t == null || t.length > 20_000 -> null
            type == 'b' -> t.toBooleanStrictOrNull()
            type == 'i' -> t.toIntOrNull()
            type == 'l' -> t.split('\n').filter { Regex("[\\w.]+").matches(it) }.toSet()
            else -> t.take(200)
        }
    }
}
