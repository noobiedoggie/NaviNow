package app.navinow.core

import kotlin.test.*

class ChessTest {
    private fun Chess.best(name: String, ms: Long = 300) = assertEquals(name, best(ms).let { Chess.name(Chess.orig(it)) + Chess.name(Chess.dest(it)) })

    // Known counts: https://www.chessprogramming.org/Perft_Results
    @Test fun `rules from the start`() = assertEquals(197_281, Chess().perft(4))
    @Test fun `rules with castling, pins and en passant`() = assertEquals(97_862, Chess("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1").perft(3))
    @Test fun `rules in an ending`() = assertEquals(43_238, Chess("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1").perft(4))
    @Test fun `rules with promotions`() = assertEquals(9_467, Chess("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1").perft(3))

    @Test fun `finds mates`() {
        Chess("6k1/5ppp/8/8/8/8/5PPP/3R2K1 w - - 0 1").best("d1d8")
        Chess("r1bqkb1r/pppp1ppp/2n2n2/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR w KQkq - 0 1").best("h5f7")
        Chess("7k/8/8/8/8/1r6/r7/7K b - - 0 1").best("b3b1")
    }

    @Test fun `wins a won ending`() {
        val c = Chess("8/8/8/4k3/8/8/8/Q3K3 w - - 0 1")
        var n = 0
        while (c.result() == null && n++ < 80) c.play(c.best(40))
        assertEquals("white wins by checkmate", c.result(), c.fen())
    }

    @Test fun `ends of game`() {
        assertEquals("draw by stalemate", Chess("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1").result())
        assertEquals("draw, only kings are left", Chess("7k/8/6K1/8/8/8/8/8 b - - 0 1").result())
        assertNull(Chess().result())
        assertFails { Chess("not a position") }
    }
}
