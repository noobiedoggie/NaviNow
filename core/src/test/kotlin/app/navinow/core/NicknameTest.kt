package app.navinow.core

import kotlin.test.*

class NicknameTest {
    @Test fun namesAreReadFromOneLine() {
        assertEquals(listOf("Jarvis", "Mon pote"), Nickname.read(" jarvis,  mon   pote ,, JARVIS "))
        assertEquals(emptyList(), Nickname.read("  , 12 ! "))
        assertEquals(Nickname.MOST, Nickname.read("Bob, Zoé, Hugo, Nova, Chef, Alfred, Minou").size)
        assertTrue(Nickname.read("a".repeat(8) + "bcdefghijklmnopqrstuvwxyz".repeat(3)).all { it.length <= Nickname.LONGEST })
    }

    @Test fun aNameIsHeardAtTheStartOnly() {
        val c = Calls(listOf(Nickname("Jarvis"), Nickname("Mon pote")))
        assertEquals(1, c.find("Jarvis"))
        assertEquals(1, c.find("Jarvis, quel temps fait-il demain ?"))
        assertEquals(2, c.find("Hé Jarvis mets de la musique"))
        assertEquals(2, c.find("Mon pote quelle heure est-il"))
        assertEquals(1, c.find("Jarvi"))
        assertEquals(0, c.find("J'ai demandé à Jarvis hier"))
        assertEquals(0, c.find("Mets de la musique"))
        assertEquals(0, c.find(""))
        assertEquals(0, Calls(emptyList()).find("Jarvis"))
    }

    @Test fun everydayTalkIsNotACall() {
        val c = Calls(listOf("Jarvis", "Capitaine", "Zoé", "Moussaillon", "Skipper", "Alfred").map { Nickname(it) })
        for (s in listOf("Je pense qu'on devrait partir vers huit heures", "Tu as vu le match hier soir", "Il faut acheter du pain", "Est-ce que tu sais où j'ai mis mes clés",
            "Maman tu es là", "Non mais attends", "Par contre demain je ne peux pas", "On va chez mes grands-parents", "Bonjour tout le monde", "Alors on y va")) assertEquals(0, c.find(s), s)
    }

    @Test fun theWayItIsHeardIsLearnt() {
        // Said twice the same way, or close to the spelling: kept. A cough or a sentence: not.
        val n = Nickname.learn("Moussaillon", listOf(listOf("Nous sayons", "Nous saillons"), listOf("Nous sayons"), listOf("Merci")))
        assertTrue("nous sayons" in n.heard, n.heard.toString()); assertFalse(n.heard.any { "merci" in it })
        assertEquals(2, Calls(listOf(n)).find("Nous sayons mets de la musique"))
        // A foreign name the engine always writes its own way.
        val w = Nickname.learn("Wade", listOf(listOf("Ouest de"), listOf("Ouest de"), listOf("Ouest de")))
        assertEquals(2, Calls(listOf(w)).find("Ouest de quelle heure est-il"))
        assertEquals(n, Nickname.decode(n.encode())); assertEquals(Nickname("Zoé"), Nickname.decode(Nickname("Zoé").encode()))
    }

    @Test fun theEndOfTheNameIsFoundInTheTokens() {
        val t = listOf("▁Je", "an", "-", "M", "i", "che", "l", "▁me", "t", "▁de")
        assertEquals("Jean-Michel", t.take(Calls.end(t, 2) + 1).joinToString("").replace("▁", ""))
        assertEquals(1, Calls.end(listOf(" Bo", "b", "."), 1))
        assertEquals(-1, Calls.end(emptyList(), 1))
    }

    @Test fun theStartOfEachSentenceIsCutOut() {
        val cue = Cue(64); var t = 0
        fun say(voiced: Boolean, chunks: Int) = List(chunks) { cue.feed(shortArrayOf((t++).toShort()), voiced) }.filterNotNull()
        assertTrue(say(false, 20).isEmpty())
        // A name alone: handed over a fifth of a second after it ends, with a little air before it.
        assertTrue(say(true, 8).isEmpty())
        val a = say(false, 10); assertEquals(1, a.size); assertEquals(4 + 8 + 3, a[0].size); assertEquals(16, a[0][0][0].toInt())
        // A long sentence: only its start.
        val b = say(true, 80); assertEquals(1, b.size); assertEquals(29, b[0].size)
        // Going on without a real pause is not a new sentence.
        assertTrue(say(false, 3).isEmpty() && say(true, 20).isEmpty())
        // A click is nothing.
        say(false, 10); assertTrue((say(true, 1) + say(false, 10)).isEmpty())
    }
}
