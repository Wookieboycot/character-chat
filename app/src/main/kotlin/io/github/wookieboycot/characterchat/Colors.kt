package io.github.wookieboycot.characterchat

import kotlin.math.pow

/** Bubble colors. White text has to be easy to read on every one of them. */
object Colors {
    val basic = intArrayOf(0x146B5E, 0x1F5FBF, 0x5B45B0, 0x97368A, 0xB3324B, 0xA8481C, 0x7A5B00, 0x3E6B1F, 0x44545C, 0x1C2429).map { it or (0xFF shl 24) }

    private fun light(c: Int): Double {
        fun part(shift: Int): Double { val v = (c shr shift and 255) / 255.0; return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * part(16) + 0.7152 * part(8) + 0.0722 * part(0)
    }
    fun contrastWithWhite(c: Int) = 1.05 / (light(c) + 0.05)

    /** Darkens a color until white text on it is readable. */
    fun readable(color: Int): Int {
        var c = color or (0xFF shl 24)
        while (contrastWithWhite(c) < 4.6) c = (0xFF shl 24) or ((c shr 16 and 255) * 94 / 100 shl 16) or ((c shr 8 and 255) * 94 / 100 shl 8) or ((c and 255) * 94 / 100)
        return c
    }

    /** Up to three colors that stand out in a picture, given a small copy of its pixels. */
    fun from(pixels: IntArray): List<Int> {
        class Group(var weight: Double = 0.0, var r: Double = 0.0, var g: Double = 0.0, var b: Double = 0.0)
        val groups = Array(12) { Group() }
        for (p in pixels) {
            val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
            if (max < 40 || d < 24) continue
            val hue = when (max) { r -> ((g - b).toDouble() / d + 6) % 6; g -> (b - r).toDouble() / d + 2; else -> (r - g).toDouble() / d + 4 }
            val w = d.toDouble() * d / 255
            groups[(hue * 2).toInt() % 12].apply { weight += w; this.r += r * w; this.g += g * w; this.b += b * w }
        }
        val all = groups.sumOf { it.weight }
        return groups.filter { it.weight > 0 && it.weight >= all * 0.06 }.sortedByDescending { it.weight }.take(3)
            .map { readable((it.r / it.weight).toInt() shl 16 or ((it.g / it.weight).toInt() shl 8) or (it.b / it.weight).toInt()) }.distinct()
    }
}
