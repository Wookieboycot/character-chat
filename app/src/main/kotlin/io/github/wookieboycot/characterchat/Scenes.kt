package io.github.wookieboycot.characterchat

/** When a different background shows. The first one that fits wins. */
enum class Scene(val label: String) { SNOW("When it snows"), RAIN("When it rains"), LOVE("When they're loving"), HAPPY("When they're happy"), SAD("When they're sad"), ANGRY("When they're angry"), NIGHT("At night") }

object Scenes {
    fun save(m: Map<Scene, Background>) = m.entries.joinToString("|") { "${it.key}=${it.value.save()}" }
    fun load(t: String?): Map<Scene, Background> = t.orEmpty().split('|').mapNotNull { p ->
        val s = Scene.entries.firstOrNull { it.name == p.substringBefore('=') } ?: return@mapNotNull null
        Background.load(p.substringAfter('=')).takeIf { it.file.isNotEmpty() }?.let { s to it }
    }.toMap()
    fun loadList(t: String?): List<Background> = t.orEmpty().split('|').map { Background.load(it) }.filter { it.file.isNotEmpty() }

    private val snow = Regex("(?i)\\b(snow\\w*|flurr\\w*|blizzard|sleet)\\b")
    private val rain = Regex("(?i)\\b(rain\\w*|drizzl\\w*|shower\\w*|thunder\\w*|storm\\w*|pouring)\\b")

    /** The background for this moment. [extra] pictures take turns with the main one, one for each [day]. */
    fun pick(main: Background, scenes: Map<Scene, Background>, extra: List<Background>, hour: Int, day: Long, weather: String?, mood: Mood? = null): Background {
        // "40°F and cloudy, with rain later" isn't rain yet, so only the start counts.
        val now = weather.orEmpty().substringBefore(',')
        for (s in Scene.entries) {
            val fits = when (s) { Scene.SNOW -> snow.containsMatchIn(now); Scene.RAIN -> rain.containsMatchIn(now); Scene.NIGHT -> hour >= 20 || hour < 6; else -> s.name == mood?.name }
            if (fits) scenes[s]?.let { return it.copy(dim = main.dim, blur = main.blur) }
        }
        val all = (listOf(main) + extra).filter { it.file.isNotEmpty() }
        return if (all.isEmpty()) main else all[(day % all.size).toInt()].copy(dim = main.dim, blur = main.blur)
    }

    fun now(app: App, p: Person, mood: Mood? = null): Background {
        val t = java.time.LocalDateTime.now()
        return pick(p.background, p.scenes, p.extra, t.hour, t.toLocalDate().toEpochDay(), app.weather.words(), mood).takeIf { it.file.isNotEmpty() } ?: app.prefs.background
    }
}

/** A guess at how a character feels from its last texts, for the glow around the picture. */
enum class Mood(val label: String, val color: Int, words: String) {
    LOVE("loving", 0xFFE85D8A.toInt(), "love loved miss hug hugs kiss cute sweet darling babe honey ❤ 😘 😍 🥰 💕"),
    HAPPY("happy", 0xFFF2B01E.toInt(), "haha hahaha lol lmao yay awesome amazing great fun excited congrats glad happy perfect 😂 🤣 😄 😊 🎉 😁"),
    SAD("sad", 0xFF4A86E8.toInt(), "sad sorry cry crying hurt lonely tired ugh worried rough awful sucks 😢 😭 😞 💔"),
    ANGRY("angry", 0xFFE0533D.toInt(), "angry mad hate annoying annoyed furious pissed stupid seriously shut 😠 😡 🤬");
    private val words = words.split(' ')

    companion object {
        /** [texts] are oldest first. The newest one counts most. Null is an ordinary mood. */
        fun of(texts: List<String>): Mood? {
            val last = texts.takeLast(4)
            fun score(m: Mood) = last.withIndex().sumOf { (i, t) ->
                val low = t.lowercase(); val said = Regex("\\p{L}+").findAll(low).map { it.value }.toList()
                m.words.count { w -> if (w[0].isLetter()) w in said else w in low } * (i + 1.0) / last.size
            }
            return entries.map { it to score(it) }.maxBy { it.second }.takeIf { it.second >= 0.9 }?.first
        }
    }
}
