package app.navinow.core

/**
 * What the user is saying, written while they speak. Two readers follow the same voice half a beat apart: the first
 * one leads, the second one only adds the words the first has not reached yet. So words come twice as fast, and those already
 * on screen stay put.
 */
class Draft {
    private var lead = ""
    private var tail = ""

    /** The text so far, without the call itself. */
    val text: String get() {
        val a = lead.words(); val b = tail.words()
        val all = when {
            a.isEmpty() -> b
            // The last word of either may still be cut short.
            else -> after(a, b)?.takeIf { it.isNotEmpty() }?.let { a.dropLast(1) + it } ?: a
        }
        return all.joinToString(" ").replace(CALL, "").trim().replaceFirstChar { it.uppercase() }
    }

    fun lead(s: String) { lead = s.trim() }
    fun tail(s: String) { tail = s.trim() }
    fun clear() { lead = ""; tail = "" }

    /** What [b] has from the last word of [a] on, when it got further. */
    private fun after(a: List<String>, b: List<String>): List<String>? {
        if (a.size == 1) return b.takeIf { it.size > 1 && plain(it[0]).startsWith(plain(a[0])) }
        val anchor = plain(a[a.size - 2])
        // The same word may come up several times: the closest place is the right one.
        val at = b.indices.filter { plain(b[it]) == anchor }.minByOrNull { kotlin.math.abs(it - (a.size - 2)) } ?: return null
        val rest = b.drop(at + 1)
        return rest.takeIf { it.size > 1 || it.size == 1 && it[0].length > a.last().length }
    }

    private fun String.words() = split(' ').filter { it.isNotBlank() }
    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private companion object { val CALL = Regex("^(?:hé |hey |ok |dis )?na[vb]i[ -]?n\\p{L}{1,3}\\b[ ,.!?]*", RegexOption.IGNORE_CASE) }
}
