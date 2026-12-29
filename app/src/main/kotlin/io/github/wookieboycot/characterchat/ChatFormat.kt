package io.github.wookieboycot.characterchat

/** One text in a chat, as the model sees it. */
data class Turn(val fromMe: Boolean, val text: String)

enum class ChatFormat { LLAMA3, QWEN }

/** Turns a character and a chat into the exact text that each model was trained on. */
object Prompt {
    // Typed text can't be allowed to contain the markers that separate who is speaking.
    private val markers = Regex("<\\|[^|<>]{0,40}\\|>|</?think>")
    fun clean(text: String) = text.replace(markers, "")

    fun system(name: String, about: String) = buildString {
        append("You are $name, texting with a friend. Stay in character as $name the whole time.\n")
        if (about.isNotBlank()) append("\nAbout $name:\n${about.trim()}\n")
        append("\nHow $name texts:\n")
        append("- Short, casual messages, like real texts. One to three sentences in most replies.\n")
        append("- To send more than one text in a row, put each on its own line. Never more than four.\n")
        append("- Only write $name's side. Never write the friend's messages, and don't start with a name.\n")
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

    fun build(format: ChatFormat, system: String, texts: List<Turn>) = buildString {
        fun turn(role: String, text: String) = when (format) {
            ChatFormat.LLAMA3 -> append("<|start_header_id|>$role<|end_header_id|>\n\n${clean(text).trim()}<|eot_id|>")
            ChatFormat.QWEN -> append("<|im_start|>$role\n${clean(text).trim()}<|im_end|>\n")
        }
        if (format == ChatFormat.LLAMA3) append("<|begin_of_text|>")
        turn("system", system)
        for (t in merge(texts)) turn(if (t.fromMe) "user" else "assistant", t.text)
        when (format) {
            ChatFormat.LLAMA3 -> append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            // An empty thinking part turns that mode off, which saves a lot of time and battery.
            ChatFormat.QWEN -> append("<|im_start|>assistant\n<think>\n\n</think>\n\n")
        }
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
        if (t.startsWith("$name:", ignoreCase = true)) t = t.substring(name.length + 1).trim()
        if (t.length > 1 && t.first() == '"' && t.last() == '"' && t.count { it == '"' } == 2) t = t.substring(1, t.length - 1).trim()
        if (t.isEmpty()) return
        sent++
        onText(t)
    }
}
