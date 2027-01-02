package com.tapprentice.agent

/**
 * Compares names by how they sound. Speech recognition writes "Vats app" or "Butts app" for WhatsApp,
 * which is far off by spelling but close by ear, and the phone knows which names are possible.
 */
object SoundMatch {
    data class Candidate(val name: String, val distance: Double)

    private const val LIMIT = 0.36
    private const val CLEAR_LEAD = 0.05
    /** A short name is always "close" to a long one, because little of it can differ: "Sheets" was taken for "JioHotstar". */
    private const val SAME_LENGTH = 0.55
    private const val VOWELS = "aeiouy"
    private val ALIKE = listOf("bpvwf", "td", "szcxj", "kgqc", "mn", "lr")
    private val SPELLINGS = listOf("ph" to "f", "wh" to "w", "vh" to "w", "ck" to "k", "ee" to "i", "oo" to "u", "tion" to "shn")
    private val DOUBLED = Regex("(.)\\1")

    /** Plausible names, closest first. */
    fun rank(heard: String, names: Collection<String>): List<Candidate> {
        val h = key(heard)
        if (h.length < 2) return emptyList()
        return names.distinct().mapNotNull { n ->
            val k = key(n)
            if (minOf(h.length, k.length) < maxOf(h.length, k.length) * SAME_LENGTH) null else Candidate(n, distance(h, k) / maxOf(h.length, k.length, 1))
        }.filter { it.distance <= LIMIT }.sortedBy { it.distance }
    }

    /** The one name that clearly fits, or null when nothing does or two are about as close. */
    fun best(heard: String, names: Collection<String>, limit: Double = LIMIT, lead: Double = CLEAR_LEAD): String? {
        val r = rank(heard, names)
        val first = r.firstOrNull() ?: return null
        return first.name.takeIf { first.distance <= limit && (first.distance == 0.0 || r.size == 1 || r[1].distance - first.distance >= lead) }
    }

    private fun key(s: String): String {
        var k = s.lowercase().replace("&", "and").filter { it in 'a'..'z' || it in '0'..'9' }
        SPELLINGS.forEach { (from, to) -> k = k.replace(from, to) }
        return k.replace(DOUBLED, "$1")
    }

    private fun swap(a: Char, b: Char): Double = when {
        a == b -> 0.0
        a in VOWELS && b in VOWELS -> 0.3
        ALIKE.any { a in it && b in it } -> 0.35
        else -> 1.0
    }

    private fun drop(c: Char): Double = when (c) {
        in VOWELS -> 0.35
        'h' -> 0.25
        'r' -> 0.5
        else -> 0.8
    }

    private fun distance(a: String, b: String): Double {
        var prev = DoubleArray(b.length + 1)
        for (j in b.indices) prev[j + 1] = prev[j] + drop(b[j])
        for (x in a) {
            val cur = DoubleArray(b.length + 1)
            cur[0] = prev[0] + drop(x)
            for (j in b.indices) cur[j + 1] = minOf(prev[j] + swap(x, b[j]), prev[j + 1] + drop(x), cur[j] + drop(b[j]))
            prev = cur
        }
        return prev[b.length]
    }
}
