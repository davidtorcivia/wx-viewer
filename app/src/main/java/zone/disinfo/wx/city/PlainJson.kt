package zone.disinfo.wx.city

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * JSON that somebody else may have written. It is walked through before it is read: the parser calls itself for every
 * bracket, and a file of nothing but brackets would end the app. The parser also takes much that is no JSON (words in
 * single quotes or in none, comments), and there a bracket can hide from whoever only counts. So whatever is not written
 * exactly as RFC 8259 says is refused here. Whoever reads from it asks for exact kinds; null is "not so".
 */
internal object PlainJson {
    const val DEEP = 16

    fun read(text: String): JSONObject? {
        if (!isStrict(text)) return null
        return try {
            JSONTokener(text).nextValue() as? JSONObject
        } catch (_: JSONException) {
            null
        }
    }

    /** Whether [text] is one value and nothing else, with at most [DEEP] brackets open at a time. */
    fun isStrict(text: String): Boolean = Walk(text).all()

    private class Walk(private val text: String) {
        private var at = 0

        fun all(): Boolean {
            blanks()
            if (!value(0)) return false
            blanks()
            return at == text.length
        }

        private fun here(): Char = if (at < text.length) text[at] else END

        private fun take(c: Char): Boolean = (at < text.length && text[at] == c).also { if (it) at++ }

        private fun blanks() {
            while (here() == ' ' || here() == '\n' || here() == '\r' || here() == '\t') at++
        }

        /** It calls itself too, but never more than [DEEP] times. */
        private fun value(deep: Int): Boolean = when (here()) {
            '{' -> list(deep, '}') { words() && colon() && value(deep + 1) }
            '[' -> list(deep, ']') { value(deep + 1) }
            '"' -> words()
            't' -> name("true")
            'f' -> name("false")
            'n' -> name("null")
            else -> number()
        }

        private inline fun list(deep: Int, end: Char, member: () -> Boolean): Boolean {
            if (deep >= DEEP) return false
            at++
            blanks()
            if (take(end)) return true
            while (member()) {
                blanks()
                if (take(end)) return true
                if (!take(',')) return false
                blanks()
            }
            return false
        }

        private fun colon(): Boolean {
            blanks()
            if (!take(':')) return false
            blanks()
            return true
        }

        private fun name(word: String): Boolean = text.startsWith(word, at).also { if (it) at += word.length }

        private fun words(): Boolean {
            if (!take('"')) return false
            while (at < text.length) {
                val c = text[at++]
                if (c == '"') return true
                if (c < ' ') return false
                if (c != '\\') continue
                val sign = here()
                at++
                if (sign == 'u') repeat(4) { if (here() !in '0'..'9' && here() !in 'a'..'f' && here() !in 'A'..'F') return false else at++ }
                else if (sign !in "\"\\/bfnrt") return false
            }
            return false
        }

        private fun number(): Boolean {
            take('-')
            if (!take('0') && !digits()) return false
            if (take('.') && !digits()) return false
            if (take('e') || take('E')) {
                if (!take('+')) take('-')
                return digits()
            }
            return true
        }

        private fun digits(): Boolean {
            val from = at
            while (here() in '0'..'9') at++
            return at > from
        }
    }

    /** Stands for "no more", and is allowed nowhere outside words. */
    private const val END = '\u0000'
}

/** A whole number in [range]; no text that looks like one. */
internal fun JSONObject.whole(name: String, range: LongRange): Long? = wholeNumber(opt(name), range)

internal fun JSONArray.whole(at: Int, range: LongRange): Long? = wholeNumber(opt(at), range)

private fun wholeNumber(value: Any?, range: LongRange): Long? {
    val number = (value as? Number)?.toDouble() ?: return null
    // Everything we count is far below 2^53, so a double holds it exactly.
    return number.toLong().takeIf { it.toDouble() == number && it in range }
}

internal fun JSONObject.real(name: String, from: Double, to: Double): Double? = (opt(name) as? Number)?.toDouble()?.takeIf { it in from..to }

internal fun JSONObject.word(name: String): String? = opt(name) as? String

/** Its members if all of them are [T]; null also when there is no list. */
internal inline fun <reified T> JSONArray.all(): List<T>? = List(length()) { opt(it) }.filterIsInstance<T>().takeIf { it.size == length() }
