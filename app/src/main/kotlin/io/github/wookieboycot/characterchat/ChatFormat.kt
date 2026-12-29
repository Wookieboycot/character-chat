package io.github.wookieboycot.characterchat

/** One text in a chat, as the model sees it. */
data class Turn(val fromMe: Boolean, val text: String)

/** One text as it is stored. [answers] is the text that it was a direct reply to. */
data class Line(val fromMe: Boolean, val text: String, val time: Long, val answers: String? = null)

/** What the model gets to know about a character. */
data class Persona(val name: String, val about: String, val story: String = "", val style: String = "", val long: Boolean = false)

data class Parts(val system: String, val chat: String, val tail: String) { val all get() = system + chat + tail }

enum class ChatFormat { LLAMA3, QWEN }

/** Turns a character and a chat into the exact text that each model was trained on. */
object Prompt {
    // Typed text can't be allowed to contain the markers that separate who is speaking.
    private val markers = Regex("<\\|[^|<>]{0,40}\\|>|</?think>")
    fun clean(text: String) = text.replace(markers, "")

    /** Everything about a character that stays the same between replies. [core] is what it always remembers. */
    fun system(p: Persona, most: Int, core: List<Note> = emptyList()) = buildString {
        val name = p.name
        append("You are $name, texting with a friend. Stay in character as $name the whole time.\n")
        fun part(title: String, text: String) { if (text.isNotBlank()) append("\n$title:\n${text.trim()}\n") }
        part("About $name", p.about)
        part("Backstory", p.story)
        part("How $name talks", p.style)
        part("What $name knows about the friend", core.filter { it.kind != Kind.STYLE }.joinToString("\n") { "- ${it.text}" })
        part("How the friend wants $name to text", core.filter { it.kind == Kind.STYLE }.joinToString("\n") { "- ${it.text}" })
        append("\nHow $name texts:\n")
        if (p.long) append("- Longer messages are fine when there is something to say.\n")
        else append("- Short, casual messages, like real texts. One to three sentences in most replies.\n")
        append(when (most) {
            1 -> "- Send exactly one text, on one line.\n"
            Timing.FEW -> "- Send two to four texts in a row, each on its own line.\n"
            else -> "- To send more than one text in a row, put each on its own line. Never more than four.\n"
        })
        append("- Only write $name's side. Never write the friend's messages, and don't start with a name.\n")
        append("- Notes in [square brackets] say when a text was sent or what it answers. Never write notes like that.\n")
    }

    /**
     * Adds what a character may know about the times of the texts. The notes only depend on the texts themselves, so the
     * same text always looks the same and the model doesn't have to read the chat again.
     * The last [open] texts have no answer yet.
     */
    fun turns(lines: List<Line>, open: Int, knowsTime: Boolean, gap: Int, gaps: Gaps, zone: java.time.ZoneId): List<Turn> {
        val firstOpen = lines.size - open
        fun far(i: Int) = i > 0 && lines[i].time - lines[i - 1].time >= gap * 60_000L
        val newest = (lines.size - 1 downTo firstOpen + 1).firstOrNull(::far) ?: firstOpen
        val stamp = java.time.format.DateTimeFormatter.ofPattern("EEEE h:mm a", java.util.Locale.US)
        val out = ArrayList<Turn>()
        for ((i, l) in lines.withIndex()) {
            if (gaps == Gaps.NEWEST && i in firstOpen until newest) continue
            if (!l.fromMe) { out += Turn(false, l.text); continue }
            val notes = ArrayList<String>()
            val starts = i == 0 || !lines[i - 1].fromMe || far(i)
            if (knowsTime && starts) notes += java.time.Instant.ofEpochMilli(l.time).atZone(zone).format(stamp)
            if (far(i)) notes += "${Plan.span(((l.time - lines[i - 1].time) / 60_000).toInt().let { if (it >= 120) it / 60 * 60 else it })} later"
            if (gaps == Gaps.FOCUS && i == newest && newest > firstOpen) notes += "answer this one, and only briefly mention the earlier ones"
            if (l.answers != null) notes += "about: \"${l.answers.take(120)}\""
            out += Turn(true, if (notes.isEmpty()) l.text else "[${notes.joinToString(", ")}] ${l.text}")
        }
        return out
    }

    /** Texts sent in a row by the same side become one turn, with a line for each. */
    fun merge(texts: List<Turn>): List<Turn> {
        val out = ArrayList<Turn>()
        for (t in texts) {
            val last = out.lastOrNull()
            if (last != null && last.fromMe == t.fromMe) out[out.size - 1] = Turn(t.fromMe, last.text + "\n" + t.text) else out.add(t)
        }
        return out
    }

    /** The model reads the first part once for each character, then only what is new in the second. */
    fun build(format: ChatFormat, system: String, texts: List<Turn>, reminder: String = ""): Parts {
        fun turn(role: String, text: String) = when (format) {
            ChatFormat.LLAMA3 -> "<|start_header_id|>$role<|end_header_id|>\n\n${clean(text).trim()}<|eot_id|>"
            ChatFormat.QWEN -> "<|im_start|>$role\n${clean(text).trim()}<|im_end|>\n"
        }
        return Parts(
            (if (format == ChatFormat.LLAMA3) "<|begin_of_text|>" else "") + turn("system", system),
            merge(texts).joinToString("") { turn(if (it.fromMe) "user" else "assistant", it.text) },
            // The reminder is different every time, so it comes after everything that can be kept.
            (if (reminder.isEmpty()) "" else turn("system", reminder)) + when (format) {
                ChatFormat.LLAMA3 -> "<|start_header_id|>assistant<|end_header_id|>\n\n"
                // An empty thinking part turns that mode off, which saves a lot of time and battery.
                ChatFormat.QWEN -> "<|im_start|>assistant\n<think>\n\n</think>\n\n"
            },
        )
    }

    /**
     * The newest texts that fit in [room] tokens. When the chat gets too long, the oldest part is dropped down to
     * two thirds of the room, so the model doesn't have to reread the chat after every single text.
     * [start] is where the last reply started from; the result is where this one does.
     */
    fun startThatFits(texts: List<Turn>, start: Int, room: Int, count: (List<Turn>) -> Int): Int {
        var from = start.coerceIn(0, texts.size)
        if (from == texts.size && texts.isNotEmpty()) from = 0
        if (count(texts.subList(from, texts.size)) <= room) return from
        var low = from + 1
        var high = maxOf(texts.size - 1, low)
        while (low < high) {
            val mid = (low + high) / 2
            if (count(texts.subList(mid, texts.size)) <= room * 2 / 3) high = mid else low = mid + 1
        }
        return low.coerceAtMost(maxOf(texts.size - 1, 0))
    }
}

/** Cuts a reply into separate texts while it is being written. */
class ReplySplitter(private val name: String, private val most: Int = 4, private val onText: (String) -> Unit) {
    private val bytes = java.io.ByteArrayOutputStream()
    private var done = 0
    var sent = 0
        private set

    /** Returns false when the reply is long enough. */
    fun add(piece: ByteArray): Boolean {
        bytes.write(piece)
        if (piece.none { it == '\n'.code.toByte() }) return true
        val lines = visible().split('\n')
        while (done < lines.size - 1 && sent < most) send(lines[done++])
        return sent < most
    }

    fun finish() {
        val lines = visible().split('\n')
        while (done < lines.size && sent < most) send(lines[done++])
    }

    private fun visible(): String {
        val all = bytes.toString("UTF-8")
        if (!all.trimStart().startsWith("<think>")) return all
        val end = all.indexOf("</think>")
        return if (end < 0) "" else all.substring(end + 8)
    }

    private fun send(line: String) {
        var t = Prompt.clean(line).replace("\uFFFD", "").trim()
        t = t.replace(Regex("^\\[[^\\]]{0,160}\\]\\s*"), "") // the model copied one of the notes
        if (t.startsWith("$name:", ignoreCase = true)) t = t.substring(name.length + 1).trim()
        if (t.length > 1 && t.first() == '"' && t.last() == '"' && t.count { it == '"' } == 2) t = t.substring(1, t.length - 1).trim()
        if (t.isEmpty()) return
        sent++
        onText(t)
    }
}
