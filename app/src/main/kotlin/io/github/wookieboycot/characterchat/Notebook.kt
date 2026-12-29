package io.github.wookieboycot.characterchat

import kotlin.math.ln

enum class Kind(val label: String) { FACT("About you"), EVENT("What happened"), STYLE("How to text you") }

/** One thing a character remembers. It is written without a subject, such as "has a dog named Biscuit". */
data class Note(val id: Long, val person: Long, val kind: Kind, val text: String, val time: Long, val pinned: Boolean = false, val fresh: Boolean = false)

/** What goes in and out of a character's notebook. Everything here works without the model, except reading its answer. */
object Notebook {
    const val LONGEST = 240

    // ---- things you ask for directly ----

    private val remember = Regex("^(?:please |hey |and )*(?:can you |could you )?(?:please )?(?:remember|don'?t forget)(?: that|:|,)? (.{3,})$", RegexOption.IGNORE_CASE)
    private val notRemember = Regex("^(?:when|how|what|the time|me\\b|if|who|where|why|last|our|to\\b)", RegexOption.IGNORE_CASE)
    private val callMe = Regex("\\b(?i:call me|my name is|my name's) ([\\p{L}][\\p{L}'-]{1,24}(?: [\\p{Lu}][\\p{L}'-]{1,24})?)")
    private val notNames = setOf("later", "back", "when", "tomorrow", "tonight", "if", "now", "maybe", "crazy", "a", "the", "an", "on", "at", "in", "after", "before", "not", "old", "soon", "sometime", "anytime")
    private val style = Regex("\\b(?:(?:please )?(?:stop|quit|don'?t|do not|never)|less|fewer|more|shorter|longer) (?:\\w+ ){0,3}?(?:talk(?:ing)?|text(?:ing|s)?|say(?:ing)?|call(?:ing)? me|using|use|writ(?:e|ing)|emojis?|slang|caps|messages|replies)\\b", RegexOption.IGNORE_CASE)
    private val aboutYou = Regex("\\b(?:i|i'm|im|my mom|my dad|he|she|they|we)\\b.{0,12}\\b(?:don'?t|never|stop|quit|more|less)", RegexOption.IGNORE_CASE)

    /** Notes for a text that plainly asks for them. */
    fun asked(text: String): List<Pair<Kind, String>> {
        val t = text.trim().replace('’', '\'')
        if (t.length > 400 || t.contains('\n')) return emptyList()
        val out = ArrayList<Pair<Kind, String>>()
        val question = t.endsWith("?")
        if (!question) remember.find(t)?.groupValues?.get(1)?.takeIf { !notRemember.containsMatchIn(it) }?.let { out += Kind.FACT to "said to remember: ${it.trimEnd('.', '!')}" }
        if (!question) callMe.find(t)?.let { m ->
            val name = m.groupValues[1].trim()
            if (name.substringBefore(' ').lowercase() !in notNames) out += Kind.FACT to "wants to be called ${name.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }}"
        }
        if (out.isEmpty() && !question && t.length <= 160 && style.containsMatchIn(t) && !aboutYou.containsMatchIn(t)) out += Kind.STYLE to "asked: \"${t.trimEnd('.', '!')}\""
        return out.map { (k, s) -> k to Prompt.clean(s).take(LONGEST) }
    }

    // ---- writing notes after a chat ----

    fun instructions(name: String) = """You keep a notebook for $name about the friend that $name texts with. Read the chat and write down only what will matter in later chats.

Write at most 6 lines. Start each line with one of these words:
FACT: something about the friend that stays true, such as a name, job, pet, like, dislike or plan
EVENT: something that happened, in one short sentence
STYLE: how the friend wants $name to text

Leave out the subject. For example:
FACT: has a sister named Dana
EVENT: missed the bus and walked home in the rain
STYLE: likes short answers

Rules:
- Only write what the friend really said. Never guess, and never write about $name.
- Skip small talk, and skip what is already in the notebook.
- If nothing is worth keeping, write only: NOTHING
"""

    fun question(name: String, known: List<Note>, chat: List<Pair<Message, String?>>) = buildString {
        if (known.isNotEmpty()) append("Already in the notebook:\n").append(known.joinToString("\n") { "- ${it.text}" }).append("\n\n")
        append("The chat:\n")
        for ((m, _) in chat) {
            append(if (m.fromMe) "Friend" else name).append(": ").append(m.text.replace('\n', ' ').take(600)).append('\n')
            if (!m.fromMe && m.reaction in LIKED) append("(The friend liked that text)\n")
            if (!m.fromMe && m.reaction in DISLIKED) append("(The friend didn't like that text)\n")
        }
        append("\nWrite the new notes now.")
    }

    val LIKED = setOf("❤️", "👍", "😂"); val DISLIKED = setOf("👎")

    private val line = Regex("^[\\s\\-*•\\d.)]*\\**(FACT|EVENT|STYLE)S?\\**\\s*:\\**\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val examples = setOf("has a sister named dana", "missed the bus and walked home in the rain", "likes short answers")

    /** Takes the notes out of the model's answer. A note has to be about something that was really in [chat]. */
    fun read(answer: String, chat: String): List<Pair<Kind, String>> {
        val said = words(chat).toSet()
        return Prompt.clean(answer).lines().mapNotNull { line.find(it.trim()) }.mapNotNull { m ->
            val text = tidy(m.groupValues[2])
            val kind = Kind.valueOf(m.groupValues[1].uppercase())
            val w = words(text)
            val real = w.count { x -> x in said }.toDouble() / w.size.coerceAtLeast(1)
            if (w.isEmpty() || text.length < 4 || text.length > LONGEST || text.lowercase().trimEnd('.') in examples || text.contains("nothing", true) && w.size < 3) null
            else if (real < (if (kind == Kind.STYLE) 0.25 else 0.5)) null else kind to text
        }.distinctBy { it.second.lowercase() }.take(6)
    }

    fun tidy(text: String) = text.trim().trim('"', '*').replace(Regex("^(?:the friend|friend|the user|user|they)'s ", RegexOption.IGNORE_CASE), "their ")
        .replace(Regex("^(?:the friend|friend|the user|user|they|he|she) ", RegexOption.IGNORE_CASE), "").trim().trimEnd('.').trim()

    /** Whether two notes say the same thing. */
    fun same(a: String, b: String): Boolean {
        val x = words(a).toSet(); val y = words(b).toSet()
        if (x.isEmpty() || y.isEmpty()) return a.trim().equals(b.trim(), true)
        val both = x.count { it in y }
        return both.toDouble() / (x.size + y.size - both) >= 0.7
    }

    // ---- looking things up ----

    private val common = ("a about after all also am an and any are as at be because been before but by can could did do does doing dont for from get go going gonna got had has have having he her here him his how i if im in into is it its " +
        "just know like lol me more my no not now of off oh ok on one or our out really said say she so some still than that thats the their them then there they think this to too u up us was we well went were what when where which who why will with would yeah yes you your").split(' ').toSet()

    /** The words that carry meaning, cut down so that "dogs" finds "dog" and "working" finds "works". */
    fun words(text: String): List<String> = Regex("[\\p{L}\\p{N}]+").findAll(text.lowercase().replace(Regex("['’]"), "")).map { it.value }.filter { it !in common && (it.length > 1 || it[0].isDigit()) }.map(::stem).toList()

    private fun stem(w: String): String {
        if (w.length < 4 || w.any { it.isDigit() }) return w
        fun cut(end: String, least: Int = 3) = if (w.endsWith(end) && w.length - end.length >= least) w.dropLast(end.length) else null
        val s = cut("ies", 2)?.plus("i") ?: cut("ing") ?: cut("ed") ?: (if (w.endsWith("ss")) w else cut("es", 4) ?: cut("s")) ?: w
        val single = if (s.length > 3 && s[s.length - 1] == s[s.length - 2] && s.last() !in "ls") s.dropLast(1) else s
        return if (single.length > 3 && single.endsWith("e")) single.dropLast(1) else if (single.endsWith("y")) single.dropLast(1) + "i" else single
    }

    /** The notes that fit what is being talked about, best first. Rare words count for more. */
    fun find(now: String, before: String, notes: List<Note>, most: Int): List<Note> {
        if (notes.isEmpty()) return emptyList()
        val all = notes.map { it to words(it.text).toSet() }
        val asked = words(now).toSet(); val around = words(before).toSet() - asked
        fun weight(w: String): Double { val n = all.count { w in it.second }; return if (n == 0) 0.0 else ln(1 + (notes.size - n + 0.5) / (n + 0.5)) + 0.2 }
        return all.map { (n, w) -> n to w.sumOf { x -> when (x) { in asked -> weight(x); in around -> weight(x) * 0.4; else -> 0.0 } } }
            .filter { it.second > 0.15 }.sortedWith(compareByDescending<Pair<Note, Double>> { it.second }.thenByDescending { it.first.time }).take(most).map { it.first }
    }

    /** What a character always has in mind: pinned notes first, then the newest. It only changes when the notebook does. */
    fun core(notes: List<Note>): List<Note> {
        var room = 1100
        fun take(from: List<Note>, most: Int) = from.sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.time }).take(most).filter { room -= it.text.length + 4; room >= 0 }
        val style = take(notes.filter { it.kind == Kind.STYLE }, 6)
        val facts = take(notes.filter { it.kind == Kind.FACT || (it.pinned && it.kind == Kind.EVENT) }, 14)
        return (style + facts).sortedBy { it.id }
    }

    /** The part of the prompt with everything that was looked up for this one reply. */
    fun reminder(name: String, found: List<Note>, liked: List<String>, disliked: List<String>, now: Long, zone: java.time.ZoneId): String {
        val parts = ArrayList<String>()
        if (found.isNotEmpty()) parts += "From $name's memory of the friend, only if it fits:\n" + found.joinToString("\n") { "- ${it.text}" + if (it.kind == Kind.EVENT) " (${ago(it.time, now, zone)})" else "" }
        fun list(t: List<String>) = t.joinToString("\n") { "- \"${it.replace('\n', ' ').take(110)}\"" }
        if (liked.isNotEmpty()) parts += "Texts from $name that the friend liked:\n" + list(liked)
        if (disliked.isNotEmpty()) parts += "Texts that the friend didn't like, so don't write like this:\n" + list(disliked)
        return if (parts.isEmpty()) "" else parts.joinToString("\n") + "\nDon't list these. Just answer as $name."
    }

    fun ago(then: Long, now: Long, zone: java.time.ZoneId): String {
        fun day(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
        val d = java.time.temporal.ChronoUnit.DAYS.between(day(then), day(now))
        return when { d <= 0 -> "today"; d == 1L -> "yesterday"; d < 14 -> "$d days ago"; d < 60 -> "${d / 7} weeks ago"; d < 730 -> "${d / 30} months ago"; else -> "${d / 365} years ago" }
    }
}
