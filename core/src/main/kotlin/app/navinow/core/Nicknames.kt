package app.navinow.core

import java.text.Normalizer

/**
 * A name the user gave Navi. [heard] is how the engine on the phone writes it when they say it, learnt with their voice: a
 * nickname is seldom a word it knows.
 */
data class Nickname(val name: String, val heard: List<String> = emptyList()) {
    /** What it sounds like, and how far from it a call may be. */
    internal val sounds = (listOf(name) + heard).map(Sounds::of).filter { it.isNotEmpty() }.distinct().map { s -> s to if (s.length < 4) .2f else .3f }

    fun encode() = (listOf(name) + heard).joinToString("\t")

    companion object {
        /** How many names Navi can have, and how long. */
        const val MOST = 5
        const val LONGEST = 24

        fun decode(s: String) = s.split('\t').filter { it.isNotBlank() }.let { Nickname(it.first(), it.drop(1)) }

        /** "Jarvis, mon pote": two names. Null when nothing can be said aloud. */
        fun read(text: String): List<String> = text.split(',', ';', '\n').map { it.filter { c -> c.isLetter() || c in " '’-" }.trim().replace(Regex("\\s+"), " ").take(LONGEST).trim() }
            .filter { Sounds.of(it).length >= 2 }.distinctBy { Sounds.of(it) }.map { it.replaceFirstChar { c -> c.uppercase() } }.take(MOST)

        /** What to keep of the [takes], all the ways one name was heard: those close to its spelling, or that came up twice. */
        fun learn(name: String, takes: List<List<String>>): Nickname {
            val count = Sounds.words(name).size
            // The name was said alone: anything longer is noise.
            val all = takes.map { t -> t.map { Sounds.words(it).take(count + 1).joinToString(" ") }.filter { Sounds.of(it).length >= 2 } }
            val spelt = listOf(Sounds.of(name))
            val kept = all.flatMapIndexed { i, t -> t.filter { h ->
                Sounds.far(spelt, h) <= .5f || all.filterIndexed { j, _ -> j != i }.any { o -> o.any { Sounds.far(listOf(Sounds.of(it)), h) <= .2f } }
            } }
            // Two or three sounds are too common to stand for a name.
            return Nickname(name, kept.distinctBy(Sounds::of).filter { h -> Sounds.of(h).let { it != spelt[0] && it.length >= 4 } })
        }
    }
}

/** Recognises a nickname at the start of what someone says. Measured on 16 names said by five voices, against ordinary talk. */
class Calls(private val names: List<Nickname>) {
    /** How many words of [said] the call takes, 0 when it is not one. "Hé Jarvis, quelle heure est-il" gives 2. */
    fun find(said: String): Int {
        val w = Sounds.words(said)
        for (skip in 0..1) {
            if (skip == 1 && (w.size < 2 || w[0] !in HAIL)) break
            val s = w.drop(skip).take(5).map(Sounds::word)
            for (n in names) {
                val (over, words) = n.sounds.map { (it, near) -> Sounds.best(it, s).let { (far, words) -> far - near to words } }.minBy { it.first }
                if (words > 0 && over <= 0 && (w[skip] !in TALK || w[skip] in Sounds.words(n.name))) return skip + words
            }
        }
        return 0
    }

    companion object {
        /** Which of the [tokens] ends the word number [words]. A token that starts a word begins with "▁". */
        fun end(tokens: List<String>, words: Int): Int {
            val text = StringBuilder(); var last = -1
            tokens.forEachIndexed { i, t -> text.append(t.replace('▁', ' ')); if (Sounds.words(text.toString()).size in 1..words && t.any { it.isLetterOrDigit() }) last = i }
            return last
        }

        /** Everyday words that open a sentence and sound like a name: "alors" for Alfred, "par" for Jarvis. */
        private val TALK = ("alors après avant avec parce par pour pourquoi comment combien toujours jamais bonjour bonsoir merci super était étais être avoir aller allez allons faire " +
            "voilà voici encore aussi ensuite maintenant aujourd demain hier personne quelqu quelque chaque toute cette notre votre papa maman parle parler regarde attends arrête " +
            "écoute vraiment enfin sinon donc puis depuis pendant normalement parfait pris parti mauvais désolé quitter côté").split(' ').toSet()
        private val HAIL = setOf("hé", "eh", "he", "hey", "ok", "okay", "dis", "salut", "bonjour", "allô", "allo", "coucou", "et", "bon", "ah", "oh")
    }
}

/** French spelling turned into rough sounds, one letter each, so that what is said alike is written alike. */
internal object Sounds {
    private val RULES = listOf(
        "eaux?|aux?|ô" to "o", "œu|oeu|eu" to "2", "oi" to "wa", "ou|oo" to "u", "ien(?![aeiouyé])" to "y1",
        "(?:ain|ein|aim|in|im|yn|un|um)(?![aeiouyéèêhnm])" to "1", "(?:an|am|en|em)(?![aeiouyéèêhnm])" to "@", "(?:on|om)(?![aeiouyéèêhnm])" to "0",
        "aill(?:es?)?|aï|ay" to "ay", "eill?(?:es?)?" to "ey", "ill" to "iy", "ai|ei|è|ê|ë|é|(?:er|ez|et)$|e(?=[^aeiouyéèê]{2})" to "e",
        "ph" to "f", "sch|ch|sh" to "S", "th" to "t", "gn" to "n", "gu(?=[eéèiy])" to "g", "g(?=[eéèiy])|j" to "j", "qu|ck|q|k" to "k",
        "ç|ss|sc(?=[eéèiy])|c(?=[eéèiy])" to "s", "cc|c" to "k", "(?<=[aeiouyéè])s(?=[aeiouyéè])" to "z",
        "(?<=.)(?:[tdpzx]|s)$|(?<=.)(?:ts|ds|ps)$" to "", "(?<=.)es?$" to "", "(?<=.)ent$" to "", "e" to "",
        "x" to "ks", "w" to "v", "h" to "", "[iyîï](?=[aeouéè])" to "y", "[iyîï]" to "i", "[uûüù]" to "U", "[oö]" to "o", "[aàâä]" to "a",
    ).map { Regex(it.first) to it.second }
    private val NEAR = listOf("bp", "dt", "gk", "fv", "sz", "Sj", "mn", "lr", "ly", "iy", "iUe", "2oe", "2U", "o0u", "a@", "e1", "@0", "wu", "Ss", "jz", "td", "2@", "1@", "uU", "bv", "pf", "kt")
    private val seen = HashMap<String, String>()

    fun words(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    fun of(s: String) = words(s).joinToString("", transform = ::word)

    fun word(w: String): String = synchronized(seen) {
        if (seen.size > 500) seen.clear()
        seen.getOrPut(w) {
            val o = StringBuilder(); var i = 0
            while (i < w.length) {
                // Anchors must see the whole word, hence no substring.
                val m = RULES.firstNotNullOfOrNull { (r, to) -> r.matchAt(w, i)?.takeIf { it.value.isNotEmpty() }?.let { it.value.length to to } }
                if (m == null) { if (w[i].isLetter()) o.append(w[i]); i++ } else { o.append(m.second); i += m.first }
            }
            o.replace(Regex("(.)\\1+"), "$1")
        }
    }

    private fun swap(a: Char, b: Char) = if (a == b) 0f else if (NEAR.any { a in it && b in it }) .45f else 1f

    /** How far [name] is from the start of [words], relative to its length, and how many whole words that takes. */
    fun best(name: String, words: List<String>): Pair<Float, Int> {
        val all = words.joinToString("")
        var row = FloatArray(all.length + 1) { it * GAP }
        for (i in 1..name.length) {
            val next = FloatArray(all.length + 1); next[0] = i * GAP
            for (j in 1..all.length) next[j] = minOf(row[j - 1] + swap(name[i - 1], all[j - 1]), row[j] + GAP, next[j - 1] + GAP)
            row = next
        }
        var end = 0; var best = Float.MAX_VALUE; var count = 0
        words.forEachIndexed { i, w -> end += w.length; if (w.isNotEmpty() && row[end] < best) { best = row[end]; count = i + 1 } }
        return best / maxOf(name.length, 3) to count
    }

    fun far(names: List<String>, said: String) = words(said).map(::word).let { w -> names.minOf { best(it, w).first } }

    private const val GAP = .9f
}
