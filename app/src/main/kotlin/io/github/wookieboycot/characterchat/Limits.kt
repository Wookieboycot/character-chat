package io.github.wookieboycot.characterchat

/**
 * Android 17 gives every app a memory limit that depends on the phone, and closes apps that go over it. An app that isn't on
 * the screen gets about half, even while it is finishing a reply. Memory that Android can read back from a file doesn't
 * count against an app in the same way, so a big model stays in its file there.
 */
object Limits {
    /** Megabytes for an app that isn't on the screen, or null when the phone sets no limit. These are Android's own standard values. */
    fun background(totalMb: Long): Int? = when (totalMb) {
        in 3200 until 4800 -> 1024
        in 4800 until 6800 -> 2048
        in 6800 until 9216 -> 3072
        in 9216 until 14336 -> 4096
        in 14336 until 18432 -> 5120
        else -> null
    }

    /** Whether a model can have its own copy in memory, which is faster. Android slows an app down from 90% of its limit. */
    fun ownCopyFits(modelGb: Double, totalMb: Long, android: Int): Boolean {
        val limit = if (android < 37) null else background(totalMb)
        return limit == null || modelGb * 1e9 / 1048576 + EXTRA_MB < limit * 0.9
    }

    private const val EXTRA_MB = 900 // the chat memory, the app itself and some room
}
