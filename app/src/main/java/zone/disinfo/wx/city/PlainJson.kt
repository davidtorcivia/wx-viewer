package zone.disinfo.wx.city

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * JSON that somebody else may have written. It is measured before it is read: the parser calls itself for every bracket,
 * and a file of nothing but brackets would end the app. Whoever reads from it asks for exact kinds; null is "not so".
 */
internal object PlainJson {
    private const val DEEP = 16

    fun read(text: String): JSONObject? {
        var depth = 0
        var quoted = false
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '\\' -> if (quoted) i++
                '"' -> quoted = !quoted
                '{', '[' -> if (!quoted && ++depth > DEEP) return null
                '}', ']' -> if (!quoted) depth--
            }
            i++
        }
        return try {
            JSONTokener(text).nextValue() as? JSONObject
        } catch (_: JSONException) {
            null
        }
    }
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
