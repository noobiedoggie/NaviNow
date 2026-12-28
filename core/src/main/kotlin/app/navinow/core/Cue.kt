package app.navinow.core

/**
 * Cuts the start of each sentence out of the microphone: that is where a name is called. The clip is handed over at
 * the first short pause, or once [most] milliseconds went by, whichever comes first.
 */
class Cue(private val chunkMs: Int, private val most: Int = 1800) {
    private val before = ArrayDeque<ShortArray>()
    private var clip: ArrayList<ShortArray>? = null
    private var quiet = QUIET
    private var said = 0
    private var given = 0

    /** What was just said, when it is worth reading. The clip ends with [pcm]. */
    fun feed(pcm: ShortArray, voiced: Boolean): List<ShortArray>? {
        val rest = quiet
        quiet = if (voiced) 0 else quiet + 1
        val c = clip
        if (c == null) {
            if (voiced && rest * chunkMs >= QUIET * chunkMs) { clip = ArrayList(before).apply { add(pcm) }; said = 1; given = 0; before.clear() }
            else { before.addLast(pcm); if (before.size > 4) before.removeFirst() }
            return null
        }
        c += pcm
        if (voiced) said++
        if (c.size * chunkMs >= most) { clip = null; return c }
        if (quiet >= QUIET) { clip = null; return null }
        // A name may have a breath in the middle: what follows gets a second chance.
        return if (quiet == 3 && said >= 2 && given++ < 2) c.toList() else null
    }

    fun reset() { clip = null; before.clear(); quiet = 0; said = 0 }

    private companion object { /** Chunks of silence between two sentences. */ const val QUIET = 6 }
}
