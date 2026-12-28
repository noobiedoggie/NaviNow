package app.navinow.core

/**
 * Only lets the owner's voice into the conversation. Speech is held for a second, the time to know who speaks, then
 * goes out at once: the end of a sentence is never late. Everyone else becomes silence.
 *
 * [mine] tells whether a stretch of speech is the owner's, null when nobody was learnt. [out] gets every chunk back, and
 * whether the owner is speaking in it.
 */
class Gate(private val chunkMs: Int, private val mine: (List<ShortArray>) -> Boolean?, private val out: (ShortArray, Boolean) -> Unit) {
    private enum class State { QUIET, HOLD, MINE, OTHER }
    private var state = State.QUIET
    private val held = ArrayList<Pair<ShortArray, Boolean>>()
    private var said = 0
    private var still = 0
    /** Someone else is speaking. */
    val foreign get() = state == State.OTHER

    /** The owner was just recognised: what follows is theirs until they pause. */
    fun trust() { reset(); state = State.MINE }
    fun reset() { held.clear(); said = 0; still = 0; state = State.QUIET }

    fun feed(pcm: ShortArray, voiced: Boolean) {
        still = if (voiced) 0 else still + chunkMs
        when (state) {
            State.QUIET -> if (!voiced) out(pcm, false) else { state = State.HOLD; said = 0; hold(pcm, true) }
            State.HOLD -> hold(pcm, voiced)
            State.MINE -> { out(pcm, voiced); if (still >= 700) reset() }
            State.OTHER -> {
                out(ShortArray(pcm.size), false)
                held += pcm to voiced
                if (held.size * chunkMs > 1500) held.removeAt(0)
                if (voiced) said += chunkMs
                if (still >= 500) reset()
                // The owner may have taken over without a pause.
                else if (said >= 1000) { said = 0; if (mine(held.map { it.first }) != false) { held.clear(); state = State.MINE } }
            }
        }
    }

    private fun hold(pcm: ShortArray, voiced: Boolean) {
        held += pcm to voiced
        if (voiced) said += chunkMs
        val over = still >= 320
        if (said < 900 && !over) { if (said > chunkMs || mine(emptyList()) != null) return }
        // A mere "oui" is too short to tell, and harmless.
        val ok = said < 380 || mine(held.map { it.first }) != false
        val all = held.toList(); held.clear()
        all.forEach { (p, v) -> if (ok) out(p, v) else out(ShortArray(p.size), false) }
        said = 0
        state = if (over) State.QUIET else if (ok) State.MINE else State.OTHER
    }
}

/** Cuts one spoken line out of the microphone while the owner's voice is learnt. */
class Take(private val chunkMs: Int, private val least: Int) {
    private val clip = ArrayList<ShortArray>()
    private var said = 0
    private var still = 0

    /** How much of the line was heard, from 0 to 1. */
    val part get() = (said.toFloat() / least).coerceAtMost(1f)
    val length get() = said

    /** True once the line is over. */
    fun feed(pcm: ShortArray, voiced: Boolean): Boolean {
        clip += pcm
        if (voiced) { said += chunkMs; still = 0 } else still += chunkMs
        if (said == 0 && clip.size * chunkMs > 300) clip.removeAt(0)
        return said > 0 && still >= (if (said >= least) 550 else 900) || said > 9000
    }

    fun sound(): ShortArray { val a = ShortArray(clip.sumOf { it.size }); var i = 0; for (c in clip) { c.copyInto(a, i); i += c.size }; return a }
    fun clear() { clip.clear(); said = 0; still = 0 }
}
