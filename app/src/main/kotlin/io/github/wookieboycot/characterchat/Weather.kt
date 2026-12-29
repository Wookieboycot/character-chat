package io.github.wookieboycot.characterchat

import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class WeatherFrom(val label: String) { TYPED("I type it in"), APP("My weather app's notifications"), CITY("Look it up for a city") }

/** The weather, from wherever the person wants it. Only the lookup for a city uses the internet. */
class Weather(private val app: App) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "weather") }

    /** The weather in words, or null when it is too old to be true. */
    fun words(): String? = app.prefs.weather.takeIf { it.isNotEmpty() && System.currentTimeMillis() - app.prefs.weatherTime < app.prefs.forgetWeather * 60_000L }

    fun set(text: String) { app.prefs.weather = Prompt.clean(text).replace(Regex("\\s+"), " ").trim().take(160); app.prefs.weatherTime = System.currentTimeMillis(); app.changed() }
    fun fromApp(parts: List<String>) { parts.filter { it.isNotBlank() }.distinct().joinToString(", ").takeIf { it.isNotEmpty() }?.let(::set) }

    /** Looks for the weather again if it is getting old. Waits at most a few seconds, and never fails out loud. */
    fun refresh() {
        if (app.prefs.weatherFrom != WeatherFrom.CITY || app.prefs.cityAt.isEmpty() || app.prefs.offline || System.currentTimeMillis() - app.prefs.weatherTime < 45 * 60_000L) return
        runCatching { worker.submit { runCatching { look() } }.get(8, TimeUnit.SECONDS) }
    }

    /** Finds [name] and its weather. Calls [done] on the main thread with what went wrong, or null. */
    fun choose(name: String, done: (String?) -> Unit) = worker.execute {
        val e = runCatching {
            val j = get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=" + URLEncoder.encode(name.trim(), "UTF-8"))
            val c = j.optJSONArray("results")?.optJSONObject(0) ?: throw IllegalArgumentException("No city with that name was found")
            app.prefs.city = listOf(c.getString("name"), c.optString("admin1"), c.optString("country_code")).filter { it.isNotEmpty() }.joinToString(", ").take(80)
            app.prefs.cityAt = "%.2f,%.2f".format(Locale.US, c.getDouble("latitude"), c.getDouble("longitude"))
            look()
        }.exceptionOrNull()
        app.main.post { app.changed(); done(when (e) { null -> null; is OfflineException, is IllegalArgumentException -> e.message + "."; else -> "The weather couldn't be looked up. Check your connection and try again." }) }
    }

    private fun look() {
        val (lat, lon) = app.prefs.cityAt.split(',')
        val f = Locale.getDefault().country == "US"
        val j = get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min,weather_code&forecast_days=1&timezone=auto&temperature_unit=" + if (f) "fahrenheit" else "celsius")
        val now = j.getJSONObject("current"); val day = j.getJSONObject("daily")
        fun deg(d: Double) = "${Math.round(d)}°${if (f) "F" else "C"}"
        val sky = Around.sky(now.getInt("weather_code")); val later = Around.sky(day.getJSONArray("weather_code").getInt(0))
        set(listOf(deg(now.getDouble("temperature_2m")), sky).filter { it.isNotEmpty() }.joinToString(" and ") +
            ", high ${deg(day.getJSONArray("temperature_2m_max").getDouble(0))}, low ${deg(day.getJSONArray("temperature_2m_min").getDouble(0))}" + if (later.isNotEmpty() && later != sky) ", with $later at some point today" else "")
    }

    private fun get(address: String): JSONObject {
        val c = app.net.open(address, "Weather for the city you typed", Sites.WEATHER)
        try {
            if (c.responseCode != 200) throw IOException("The weather site answered with error ${c.responseCode}")
            return JSONObject(String(c.inputStream.use { it.readNBytes(200_000) }))
        } finally { c.disconnect() }
    }
}
