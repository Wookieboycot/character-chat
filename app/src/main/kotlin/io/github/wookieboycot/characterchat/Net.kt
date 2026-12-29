package io.github.wookieboycot.characterchat

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Which sites a connection may go to. */
object Sites {
    val MODELS = listOf("huggingface.co", "hf.co")
    val UPDATES = listOf("github.com", "githubusercontent.com")
    /** Only used when the person picks the weather lookup for a city. */
    val WEATHER = listOf("api.open-meteo.com", "geocoding-api.open-meteo.com")
    fun allowed(url: URL, sites: List<String>) = url.protocol == "https" && url.port in listOf(-1, 443) && url.userInfo == null &&
        sites.any { url.host.lowercase() == it || url.host.lowercase().endsWith(".$it") }
}

class OfflineException : IOException("Offline is on, so the app didn't connect")

/** The only place in the app that opens a connection. checks/check_source.py makes sure it stays that way. */
class Net(private val store: Store, private val prefs: Prefs) {
    fun checkOnline() { if (prefs.offline) throw OfflineException() }

    fun open(address: String, why: String, sites: List<String>, from: Long = 0): HttpURLConnection {
        var url = URL(address)
        repeat(6) {
            checkOnline()
            if (!Sites.allowed(url, sites)) {
                store.logNet(url.host, why, "Blocked, not an allowed site")
                throw IOException("The download pointed to a site that isn't allowed: ${url.host}")
            }
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "character-chat")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
            val code = try { c.responseCode } catch (e: IOException) { store.logNet(url.host, why, "Couldn't connect"); throw e }
            store.logNet(url.host, why, if (code in 200..399) "Connected" else "Answered with error $code")
            if (code !in listOf(301, 302, 303, 307, 308)) return c
            val next = c.getHeaderField("Location") ?: throw IOException("The site sent an empty redirect")
            c.disconnect()
            url = URL(url, next)
        }
        throw IOException("The site redirected too many times")
    }
}
