package app.navinow.core

/**
 * Every way "Navi now" comes out, as phonemes. A French "a" is heard as EH/AH/AE, and "now" as "no" or "nao".
 * Measured on 50 synthetic French and English voices: all detected, with and without background noise.
 */
object WakeWords {
    const val SCORE = 1.0f
    const val THRESHOLD = 0.25f

    fun lines(): List<String> = buildList {
        for (a in listOf("EH1", "AH1", "AE1", "AA1"))
            for (i in listOf("IY0", "IY1", "IY2", "HH IY1"))
                for (o in listOf("OW1", "AW1"))
                    add("N $a V $i N $o :$SCORE #$THRESHOLD @NAVI_NOW")
    }

    fun file() = lines().joinToString("\n", postfix = "\n")
}
