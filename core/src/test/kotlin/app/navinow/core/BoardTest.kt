package app.navinow.core

import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.*

class BoardTest {
    private fun draw(w: Int, h: Int, left: Int, top: Int, size: Int, light: Int, dark: Int, bg: Int, highlight: Boolean = true): Pixels {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color(bg); g.fillRect(0, 0, w, h)
        g.color = Color.WHITE; g.fillRect(40, 60, w / 3, 40); g.fillRect(40, h - 200, w - 80, 90)
        val c = size / 8.0
        for (r in 0 until 8) for (f in 0 until 8) {
            g.color = Color(if ((r + f) % 2 == 0) light else dark)
            if (highlight && ((r == 6 && f == 4) || (r == 4 && f == 4))) g.color = Color(0xF5F682)
            g.fillRect((left + f * c).toInt(), (top + r * c).toInt(), (c + 1).toInt(), (c + 1).toInt())
            if (r < 2 || r > 5) {
                g.color = if (r < 2) Color(0x302E2B) else Color(0xF8F8F8)
                val m = c * .22
                g.fillOval((left + f * c + m).toInt(), (top + r * c + m).toInt(), (c - 2 * m).toInt(), (c - 2 * m).toInt())
            }
        }
        return Pixels(w, h, img.getRGB(0, 0, w, h, null, 0, w))
    }

    private fun check(p: Pixels, left: Int, top: Int, size: Int) {
        val t = System.nanoTime()
        val b = assertNotNull(BoardFinder.find(p), "board not found")
        println("  ${p.width}x${p.height} found $b, expected $left,$top,${size / 8f} in ${(System.nanoTime() - t) / 1_000_000} ms")
        for (sq in listOf("a1", "h1", "a8", "h8", "e4")) {
            val (x, y) = b.square(sq, true)!!
            val ex = left + (sq[0] - 'a' + .5f) * size / 8; val ey = top + ('8' - sq[1] + .5f) * size / 8
            assertTrue(abs(x - ex) < size / 8 * .3f && abs(y - ey) < size / 8 * .3f, "$sq off: $x,$y vs $ex,$ey")
        }
    }

    @Test fun `full width board, chess com green`() = check(draw(1080, 2400, 0, 520, 1080, 0xEBECD0, 0x739552, 0x312E2B), 0, 520, 1080)
    @Test fun `board with margins, lichess brown on white`() = check(draw(1080, 2400, 60, 700, 960, 0xF0D9B5, 0xB58863, 0xFFFFFF), 60, 700, 960)
    @Test fun `smaller blue board`() = check(draw(1220, 2712, 200, 900, 800, 0xDEE3E6, 0x8CA2AD, 0x161512), 200, 900, 800)

    @Test fun `real rendering with pieces`() {
        val img = ImageIO.read(javaClass.getResource("/chess.jpg"))
        check(Pixels(img.width, img.height, img.getRGB(0, 0, img.width, img.height, null, 0, img.width)), 0, 179, 588)
    }

    @Test fun `no board on an ordinary page`() {
        val img = BufferedImage(1080, 2400, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics(); g.color = Color.WHITE; g.fillRect(0, 0, 1080, 2400)
        g.color = Color.BLACK; g.font = Font("SansSerif", Font.PLAIN, 40)
        for (i in 0 until 40) g.drawString("Une page web tout à fait ordinaire, ligne $i", 40, 100 + i * 55)
        for (i in 0 until 4) for (j in 0 until 4) if ((i + j) % 2 == 0) g.fillRect(100 + i * 200, 1200 + j * 200, 180, 180)
        assertNull(BoardFinder.find(Pixels(1080, 2400, img.getRGB(0, 0, 1080, 2400, null, 0, 1080))))
    }

    @Test fun `flipped board`() {
        val b = Board(0f, 0f, 10f)
        assertEquals(5 to 75, b.square("a1", true))
        assertEquals(75 to 5, b.square("a1", false))
        assertNull(b.square("j9", true))
    }
}
