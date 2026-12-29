package io.github.wookieboycot.characterchat

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

enum class When(val label: String) { NOW("Right away"), DELAY("Like a real person"), SCHEDULE("On a schedule"), OPEN("Only when I open the app") }
enum class Gaps(val label: String) { ALL("Answer everything together"), FOCUS("Focus on the newest"), NEWEST("Answer the newest only") }

/** When a character replies, and how much. Every time is the person's own number. */
data class Timing(
    val how: When = When.NOW,
    val delayFrom: Int = 2, val delayTo: Int = 20, // minutes
    val every: Int = 60, val clock: List<Int> = emptyList(), // minutes; clock times win over the repeat
    val most: Int = DECIDES,
    val combine: Int = 4, // seconds after the last text
    val gap: Int = 180, val gaps: Gaps = Gaps.ALL, // minutes
    val first: Int = 0, val firstFrom: Int = 9 * 60, val firstTo: Int = 21 * 60, val rest: Int = 180, // texting first: how often a day, between which times, and minutes after the last text
) {
    fun save() = "how=$how;from=$delayFrom;to=$delayTo;every=$every;clock=${clock.joinToString(",")};most=$most;combine=$combine;gap=$gap;gaps=$gaps;first=$first;firstFrom=$firstFrom;firstTo=$firstTo;rest=$rest"
    /** Everything but texting first, which a preset leaves alone. */
    fun withFirst(t: Timing) = copy(first = t.first, firstFrom = t.firstFrom, firstTo = t.firstTo, rest = t.rest)

    companion object {
        const val DECIDES = 0
        const val FEW = 3
        val presets = listOf(
            "Chatty" to Timing(),
            "Like a real person" to Timing(When.DELAY),
            "Quiet" to Timing(When.SCHEDULE, every = 180, most = 1),
            "Battery saver" to Timing(When.OPEN, most = 1),
        )
        val saver = Timing(When.OPEN, most = 1)

        fun load(text: String?): Timing? {
            if (text.isNullOrBlank()) return null
            val m = text.split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it) to p.substring(it + 1) } }.toMap()
            val d = Timing()
            fun n(k: String, or: Int, range: IntRange) = m[k]?.toIntOrNull()?.coerceIn(range) ?: or
            val from = n("from", d.delayFrom, 0..10080)
            return Timing(
                When.entries.firstOrNull { it.name == m["how"] } ?: d.how, from, n("to", d.delayTo, 0..10080).coerceAtLeast(from), n("every", d.every, 5..10080),
                m["clock"].orEmpty().split(',').mapNotNull { it.toIntOrNull()?.takeIf { t -> t in 0..1439 } }.distinct().sorted(),
                n("most", d.most, 0..4), n("combine", d.combine, 0..86400), n("gap", d.gap, 1..100000), Gaps.entries.firstOrNull { it.name == m["gaps"] } ?: d.gaps,
                n("first", 0, 0..12), n("firstFrom", d.firstFrom, 0..1439), n("firstTo", d.firstTo, 0..1439), n("rest", d.rest, 0..10080),
            )
        }
    }
}

/** Hours when a character doesn't text, for each day from Monday to Sunday. An end before the start means the next morning. */
data class Quiet(val days: List<Pair<Int, Int>?> = List(7) { null }) {
    val any get() = days.any { it != null }
    fun save() = days.joinToString(",") { it?.let { (a, b) -> "$a-$b" } ?: "" }

    /** The end of the quiet time that [now] is in, or null. Quiet times that touch count as one. */
    fun until(now: Long, zone: ZoneId): Long? {
        var t = now
        var found = false
        repeat(16) {
            val here = Instant.ofEpochMilli(t).atZone(zone)
            val end = (0L..1L).firstNotNullOfOrNull { back ->
                val day = here.toLocalDate().minusDays(back)
                val (a, b) = days[day.dayOfWeek.value - 1] ?: return@firstNotNullOfOrNull null
                val start = at(day, a, zone)
                val stop = at(if (b > a) day else day.plusDays(1), b, zone)
                stop.takeIf { t in start until stop }
            } ?: return if (found) t else null
            found = true
            t = end
        }
        return t
    }

    companion object {
        fun load(text: String?): Quiet? {
            val parts = text?.split(',')?.takeIf { it.size == 7 } ?: return null
            return Quiet(parts.map { p -> p.split('-').mapNotNull { it.toIntOrNull()?.takeIf { t -> t in 0..1439 } }.takeIf { it.size == 2 && it[0] != it[1] }?.let { it[0] to it[1] } })
        }
    }
}

private fun at(day: LocalDate, minutes: Int, zone: ZoneId) = day.atTime(LocalTime.ofSecondOfDay(minutes * 60L)).atZone(zone).toInstant().toEpochMilli()

object Plan {
    /**
     * When to answer texts that arrived between [first] and [last]. Null means: only once the app is open.
     * [seed] keeps a random delay the same each time it is worked out.
     */
    fun due(first: Long, last: Long, now: Long, t: Timing, quiet: Quiet, open: Boolean, seed: Long, zone: ZoneId): Long? {
        val settled = last + t.combine * 1000L
        val due = when (t.how) {
            When.NOW -> settled
            When.OPEN -> if (open) settled else return null
            When.DELAY -> maxOf(settled, first + (t.delayFrom * 60_000L) + (java.util.Random(seed * 7919).nextDouble() * (t.delayTo - t.delayFrom) * 60_000L).toLong())
            When.SCHEDULE -> next(first, t, zone).let { if (it >= settled) it else next(settled, t, zone) }
        }
        // With the app open, somebody is there to read it.
        return if (open) due else quiet.until(maxOf(due, now), zone) ?: due
    }

    /**
     * When a character that wasn't texted may text first, or null for not at all. It gets [Timing.first] moments a day, each at a
     * random time in its own part of the day. [today] counts the ones it already used, and [lastFirst] is the time of the newest.
     * [urgent] is when something came in that it should text about right away.
     * After two texts without an answer it waits for the friend.
     */
    fun first(t: Timing, quiet: Quiet, now: Long, today: Int, lastFirst: Long, lastText: Long, unanswered: Int, urgent: Long?, open: Boolean, seed: Long, zone: ZoneId): Long? {
        if (t.first == 0 || unanswered >= 2 || (t.how == When.OPEN && !open)) return null
        val here = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun loud(at: Long) = quiet.until(at, zone)
        if (urgent != null && today < t.first) loud(maxOf(urgent + 60_000L, lastText + 2 * 60_000L, now))?.let { return it } ?: return maxOf(urgent + 60_000L, lastText + 2 * 60_000L)
        for (back in 0L..2L) {
            val day = here.plusDays(back)
            if (back == 0L && today >= t.first) continue
            val start = at(day, t.firstFrom, zone)
            val end = if (t.firstTo > t.firstFrom) at(day, t.firstTo, zone) else at(day.plusDays(1), t.firstTo, zone)
            val random = java.util.Random(seed * 31 + day.toEpochDay())
            for (i in 0 until t.first) {
                val slot = start + ((i + 0.1 + random.nextDouble() * 0.8) / t.first * (end - start)).toLong()
                // A moment that was missed long ago is over, unless the character waits for the app to open.
                if (slot <= lastFirst || (t.how != When.OPEN && slot + 2 * 3600_000L < now)) continue
                val at = maxOf(slot, lastText + t.rest * 60_000L)
                val then = loud(maxOf(at, now)) ?: at
                if (then <= end) return then
            }
        }
        return null
    }

    private fun next(after: Long, t: Timing, zone: ZoneId): Long {
        val day = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
        if (t.clock.isNotEmpty()) return (0L..1L).flatMap { d -> t.clock.map { at(day.plusDays(d), it, zone) } }.first { it > after }
        val start = at(day, 0, zone)
        val step = t.every * 60_000L
        return start + ((after - start) / step + 1) * step
    }

    fun time(minutes: Int): String = LocalTime.ofSecondOfDay(minutes * 60L).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
    fun span(minutes: Int): String = when {
        minutes >= 1440 && minutes % 1440 == 0 -> (minutes / 1440).let { if (it == 1) "1 day" else "$it days" }
        minutes >= 60 && minutes % 60 == 0 -> (minutes / 60).let { if (it == 1) "1 hour" else "$it hours" }
        else -> if (minutes == 1) "1 minute" else "$minutes minutes"
    }

    fun words(t: Timing) = when (t.how) {
        When.NOW -> "replies right away"
        When.DELAY -> "replies in ${t.delayFrom} to ${t.delayTo} minutes"
        When.SCHEDULE -> if (t.clock.isEmpty()) "checks texts every ${span(t.every)}" else "replies at " + list(t.clock.map(::time))
        When.OPEN -> "replies when you open the app"
    }

    /** One plain sentence about a character. */
    fun summary(name: String, t: Timing, quiet: Quiet, knowsTime: Boolean): String {
        val parts = mutableListOf(words(t))
        if (t.most == 1) parts += "sends one text at a time"
        if (t.first > 0) parts += "may text you first " + when (t.first) { 1 -> "once a day"; 2 -> "twice a day"; else -> "${t.first} times a day" }
        if (knowsTime) parts += "knows the time"
        if (quiet.any) {
            val same = quiet.days.distinct()
            parts += if (same.size == 1) "is quiet from ${time(same[0]!!.first)} to ${time(same[0]!!.second)}" else "has quiet hours on " + quiet.days.withIndex().filter { it.value != null }.let { q ->
                if (q.size == 7) "every day" else list(q.map { java.time.DayOfWeek.of(it.index + 1).getDisplayName(TextStyle.SHORT, Locale.US) })
            }
        }
        return "$name ${list(parts)}."
    }

    private fun list(p: List<String>) = when (p.size) { 1 -> p[0]; 2 -> "${p[0]} and ${p[1]}"; else -> p.dropLast(1).joinToString(", ") + " and " + p.last() }
}
