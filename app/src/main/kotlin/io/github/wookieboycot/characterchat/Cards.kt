package io.github.wookieboycot.characterchat

import org.json.JSONObject
import java.util.zip.CRC32

/** A character that somebody saved as a card: a JSON file, or a PNG picture with the same text inside. Cards are only ever read as text. */
data class Card(val name: String, val about: String, val story: String, val style: String, val opening: String, val isPicture: Boolean)

object Cards {
    const val MOST_BYTES = 12_000_000
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun read(file: ByteArray): Card {
        require(file.size <= MOST_BYTES) { "That file is too big to be a character card" }
        val picture = file.size > 8 && file.copyOf(8).contentEquals(png)
        val text = if (picture) textInside(file) ?: throw IllegalArgumentException("That picture has no character inside") else String(file, Charsets.UTF_8)
        val j = runCatching { JSONObject(text.trimStart('\uFEFF')) }.getOrElse { throw IllegalArgumentException("That isn't a character card") }
        val d = j.optJSONObject("data") ?: j
        val name = d.optString("name").trim().take(40)
        require(name.isNotEmpty()) { "That card has no character name" }
        fun field(key: String, most: Int) = tidy(d.optString(key), name).take(most)
        return Card(
            name, listOf(field("description", 4000), field("personality", 1500)).filter { it.isNotBlank() }.joinToString("\n\n"),
            field("scenario", 1500), field("mes_example", 1500).let { if (it.isBlank()) "" else "Examples:\n$it" }, field("first_mes", 1000), picture,
        )
    }

    fun tidy(text: String, name: String) = Prompt.clean(text).replace("\r\n", "\n").replace(Regex("\\{\\{char\\}\\}|<BOT>", RegexOption.IGNORE_CASE), name)
        .replace(Regex("\\{\\{user\\}\\}|<USER>", RegexOption.IGNORE_CASE), "you").replace(Regex("<START>\\n?", RegexOption.IGNORE_CASE), "").trim()

    /** Walks through the parts of a PNG. Newer cards use the key ccv3, older ones use chara. */
    fun textInside(b: ByteArray): String? {
        val found = HashMap<String, String>()
        var at = 8
        while (at + 12 <= b.size) {
            fun int(i: Int) = (b[i].toInt() and 255 shl 24) or (b[i + 1].toInt() and 255 shl 16) or (b[i + 2].toInt() and 255 shl 8) or (b[i + 3].toInt() and 255)
            val size = int(at)
            if (size < 0 || size > b.size - at - 12) break
            if (String(b, at + 4, 4, Charsets.ISO_8859_1) == "tEXt" && CRC32().apply { update(b, at + 4, size + 4) }.value.toInt() == int(at + 8 + size)) {
                val zero = (at + 8 until at + 8 + size).firstOrNull { b[it] == 0.toByte() }
                if (zero != null) runCatching {
                    found[String(b, at + 8, zero - at - 8, Charsets.ISO_8859_1).lowercase()] =
                        String(java.util.Base64.getMimeDecoder().decode(b.copyOfRange(zero + 1, at + 8 + size)), Charsets.UTF_8)
                }
            }
            at += size + 12
        }
        return found["ccv3"] ?: found["chara"]
    }
}
