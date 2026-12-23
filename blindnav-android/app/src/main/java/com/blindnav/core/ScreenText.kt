package com.blindnav.core

/**
 * Decides what to speak as the screen changes. A new screen is read from the top; on the same screen only lines
 * that were not there before are read. Counters and clocks (same line, different digits) are not repeated every second.
 */
class ScreenDiff {
    private var key = ""
    private var seen = emptySet<String>()

    private fun mask(s: String) = if (s.any { it.isLetter() || it == ':' || it == '%' }) s.replace(Regex("\\d+"), "#") else s

    fun isNew(key: String) = key != this.key

    fun update(key: String, lines: List<String>): List<String> {
        val fresh = key != this.key
        val old = if (fresh) emptySet() else seen
        this.key = key
        val masked = lines.map(::mask)
        seen = masked.toSet()
        return lines.filterIndexed { i, _ -> masked[i] !in old }.distinct()
    }

    fun reset() { key = ""; seen = emptySet() }
}

/** Long pages are spoken a part at a time, because the microphone cannot hear "stop" while the phone is talking. */
class Pager(private val maxChars: Int = 500) {
    private var rest: List<String> = emptyList()
    val hasMore get() = rest.isNotEmpty()

    fun start(lines: List<String>): List<String> { rest = lines; return next() }

    fun next(): List<String> {
        var n = 0
        var chars = 0
        while (n < rest.size && (n == 0 || chars + rest[n].length <= maxChars)) { chars += rest[n].length; n++ }
        val out = rest.take(n)
        rest = rest.drop(n)
        return out
    }
}

object NotificationText {
    /** With the phone locked only the app and sender are spoken: anybody nearby may be listening. */
    fun phrase(app: String, sender: String?, text: String?, locked: Boolean): String {
        val who = sender?.trim().orEmpty()
        val from = if (who.isEmpty() || who.equals(app, true)) app else "$app, from $who"
        val body = text?.trim().orEmpty()
        return if (locked || body.isEmpty()) "Notification: $from." else "Notification: $from. ${body.take(300)}"
    }
}

object Phone {
    private val words = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")

    /** Speech recognition sometimes writes digits as words, and people say "double five". */
    internal fun digits(s: String): String {
        // Kannada, Hindi and Telugu digits count too
        var t = s.lowercase().map { if (it.isDigit()) '0' + Character.getNumericValue(it) else it }.joinToString("")
        words.forEachIndexed { i, w -> t = t.replace(Regex("\\b$w\\b"), "$i") }
        t = t.replace(Regex("\\b(?:oh|o)\\b"), "0")
        t = t.replace(Regex("\\bdouble (\\d)")) { it.groupValues[1].repeat(2) }
        return t.replace(Regex("\\btriple (\\d)")) { it.groupValues[1].repeat(3) }
    }

    /** Turns a spoken or typed number into +<country><number>; ten-digit Indian mobiles get +91. Null if it cannot be a phone number. */
    fun normalise(spoken: String): String? {
        val raw = digits(spoken)
        val d = raw.filter { it in '0'..'9' }
        val s = when {
            raw.trim().startsWith("+") -> "+$d"
            d.length == 10 && d[0] in '6'..'9' -> "+91$d"
            d.length == 11 && d[0] == '0' && d[1] in '6'..'9' -> "+91${d.drop(1)}"
            d.length == 12 && d.startsWith("91") -> "+$d"
            else -> return null
        }
        return s.takeIf { Regex("^\\+[1-9]\\d{7,14}$").matches(it) }
    }
}

/** Reads the value printed on an Indian banknote from OCR text. */
object Rupee {
    val VALUES = listOf(10, 20, 50, 100, 200, 500, 2000)
    private val words = listOf("two thousand" to 2000, "five hundred" to 500, "two hundred" to 200, "one hundred" to 100,
        "hundred" to 100, "fifty" to 50, "twenty" to 20, "ten" to 10)

    fun fromText(text: String): Int? {
        val t = text.lowercase().replace(Regex("\\s+"), " ")
        // "FIVE HUNDRED RUPEES" is printed on every note. A shop sign would rarely say it.
        words.firstOrNull { (w, _) -> Regex("\\b$w rupees\\b").containsMatchIn(t) }?.let { return it.second }
        if (!Regex("reserve bank|भारतीय रिज|gandhi").containsMatchIn(t)) return null // a bare number could be a price
        val found = Regex("(?<!\\d)(\\d{2,4})(?!\\d)").findAll(t).mapNotNull { it.value.toInt().takeIf { v -> v in VALUES } }.toSet()
        return found.singleOrNull()
    }

    private const val MIN_SCORE = 0.80f

    /** Printed text beats the picture model; if they contradict each other, admit it. Never claims certainty. */
    private fun sure(model: Pair<String, Float>?) = model?.first?.toIntOrNull()?.takeIf { model.second >= MIN_SCORE }

    /** The value to add when counting, or null if unknown or contradictory. */
    fun value(text: Int?, model: Pair<String, Float>?): Int? {
        val m = sure(model)
        return if (text != null && m != null && text != m) null else text ?: m
    }

    fun phrase(text: Int?, model: Pair<String, Float>?): String? {
        val m = sure(model)
        return when {
            text != null && m != null && m != text -> "I am not sure. It could be $text or $m rupees. Turn the note over and try again."
            text != null -> "$text rupees. Please confirm by feel."
            m != null -> "Probably $m rupees. Please confirm by feel."
            else -> null
        }
    }
}
