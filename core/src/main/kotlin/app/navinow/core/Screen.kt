package app.navinow.core

/** One thing on screen the agent can read or touch. Bounds are in pixels. */
data class Node(
    val id: Int,
    val role: String,
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checked: Boolean? = null,
) {
    val cx get() = (left + right) / 2
    val cy get() = (top + bottom) / 2
}

/** [zoom]: screen pixels per pixel. */
class Pixels(val width: Int, val height: Int, val argb: IntArray, val zoom: Float = 1f)

/** What Navi sees at one instant. [jpeg] is a downscaled capture, null when the app forbids captures. */
class Screen(
    val app: String,
    val width: Int,
    val height: Int,
    val nodes: List<Node>,
    val jpeg: ByteArray?,
    val pixels: Pixels? = null,
) {
    fun node(id: Int?) = id?.let { i -> nodes.firstOrNull { it.id == i } }

    /** Compact listing, positions normalised to 0..1000 so they match the coordinates the model answers with. */
    fun describe(limit: Int = 140): String = buildString {
        for (n in nodes.take(limit)) {
            append(n.id).append(' ').append(n.role)
            if (n.text.isNotBlank()) append(" \"").append(n.text.replace('\n', ' ').take(90)).append('"')
            append(" @").append(n.cx * 1000 / width).append(',').append(n.cy * 1000 / height)
            if (n.editable) append(" editable")
            if (n.scrollable) append(" scrollable")
            n.checked?.let { append(if (it) " on" else " off") }
            append('\n')
        }
    }

    /** Cheap fingerprint used to notice that an action had no effect. */
    fun fingerprint(): Int {
        var h = app.hashCode()
        for (n in nodes) h = h * 31 + n.text.hashCode() + n.cx + n.cy * 7 + n.checked.hashCode()
        pixels?.let { p ->
            val stepX = maxOf(1, p.width / 24)
            val stepY = maxOf(1, p.height / 48)
            // Skip the status bar: the clock alone must not count as a change.
            for (y in p.height / 20 until p.height step stepY) for (x in 0 until p.width step stepX)
                h = h * 31 + (p.argb[y * p.width + x] and 0xE0E0E0)
        }
        return h
    }
}

/** The phone, reduced to what the agent needs. Coordinates are pixels. */
interface Device {
    suspend fun observe(): Screen
    /** Only the picture, faster. */
    suspend fun look(): Pixels? = observe().pixels
    suspend fun tap(x: Int, y: Int): Boolean
    suspend fun longPress(x: Int, y: Int): Boolean
    suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long): Boolean
    /** Types in the focused field, or in [target] when given. */
    suspend fun type(text: String, submit: Boolean, target: Node?): Boolean
    suspend fun press(key: String): Boolean
    suspend fun openApp(name: String): String?
    suspend fun openUrl(url: String): Boolean
    /** Searches the app store of the phone. */
    suspend fun openStore(query: String): Boolean = false
    /** The names of the installed apps. */
    suspend fun apps(): List<String> = emptyList()
    /** Returns once the interface has stopped moving. */
    suspend fun settle(maxMs: Long = 2500)
}
