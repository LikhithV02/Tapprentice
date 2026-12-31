package com.tapprentice.agent

/** Checks a corrected transcript in code, since the model that wrote it can be wrong. */
object TranscriptGuard {
    private val NEGATION = Regex("\\b(?:not|don't|do not|never|no|cancel|stop)\\b")
    private val NUMBER_WORDS = Regex("\\b(?:one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty|thirty|forty|fifty|sixty|half|hundred)\\b")
    private val DIGITS = Regex("\\d+")
    private const val MAX_EXTRA = 25

    /** False when the correction changes what would be done instead of how it was spelled. */
    fun keepsMeaning(heard: String, fixed: String): Boolean {
        val a = heard.lowercase().replace('\u2019', '\'')
        val b = fixed.lowercase().replace('\u2019', '\'')
        if (b.isBlank() || b.length > a.length + MAX_EXTRA) return false
        if (NEGATION.containsMatchIn(a) != NEGATION.containsMatchIn(b)) return false
        for ((one, other) in listOf("on" to "off", "off" to "on")) if (word(one, a) && !word(one, b) && word(other, b)) return false
        val said = DIGITS.findAll(a).map { it.value }.toList()
        val now = DIGITS.findAll(b).map { it.value }.toList()
        return if (said.isEmpty()) now.isEmpty() || NUMBER_WORDS.containsMatchIn(a) else said == now
    }

    private fun word(w: String, text: String) = Regex("\\b$w\\b").containsMatchIn(text)
}
