package app.navinow.core

import kotlinx.serialization.json.*

data class Call(val name: String, val args: JsonObject, val id: String? = null) {
    fun str(k: String) = (args[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    fun int(k: String) = (args[k] as? JsonPrimitive)?.doubleOrNull?.toInt()
    fun bool(k: String) = (args[k] as? JsonPrimitive)?.booleanOrNull
}

private class P(val name: String, val type: String, val desc: String, val required: Boolean = false, val enum: List<String>? = null)

private fun fn(name: String, desc: String, vararg ps: P): JsonObject = buildJsonObject {
    put("name", name)
    put("description", desc)
    if (ps.isNotEmpty()) putJsonObject("parameters") {
        put("type", "OBJECT")
        putJsonObject("properties") {
            for (p in ps) putJsonObject(p.name) {
                put("type", p.type)
                put("description", p.desc)
                p.enum?.let { e -> putJsonArray("enum") { e.forEach { add(it) } } }
            }
        }
        val req = ps.filter { it.required }
        if (req.isNotEmpty()) putJsonArray("required") { req.forEach { add(it.name) } }
    }
}

object Tools {
    private val label = P("label", "STRING", "What this does, 2 to 4 words, in the user's language")
    private val note = P("note", "STRING", "Fact worth remembering for later steps, if any")
    private val id = P("id", "INTEGER", "Element number from the list. Preferred over x,y")
    private val x = P("x", "INTEGER", "0-1000 from left, when the target is not in the list")
    private val y = P("y", "INTEGER", "0-1000 from top")

    /** What the screen agent can do. */
    val agent = listOf(
        fn("tap", "Tap an element or a point.", id, x, y, label, note),
        fn("long_press", "Long-press an element or a point.", id, x, y, label, note),
        fn("type_text", "Replace the content of a field with text. Focuses it first.",
            P("text", "STRING", "Exact text", true), id, x, y, P("submit", "BOOLEAN", "Press Enter/Search afterwards"), label, note),
        fn("scroll", "Scroll to reveal content further in a direction.",
            P("direction", "STRING", "Where the hidden content is", true, listOf("down", "up", "left", "right")), id, label, note),
        fn("drag", "Drag from one point to another, 0-1000.",
            P("x1", "INTEGER", "start x", true), P("y1", "INTEGER", "start y", true), P("x2", "INTEGER", "end x", true), P("y2", "INTEGER", "end y", true), label, note),
        fn("press", "Press a system key.",
            P("key", "STRING", "Key", true, listOf("back", "home", "recents", "enter", "notifications")), label, note),
        fn("open_app", "Open an installed app by name.", P("name", "STRING", "App name", true), label, note),
        fn("open_url", "Open a web page in the browser.", P("url", "STRING", "Full URL", true), label, note),
        fn("chess_move", "Play one move on the chessboard visible on screen, then wait for the reply. Always use this for chess instead of tap or drag.",
            P("from", "STRING", "Square, like e2", true), P("to", "STRING", "Square, like e4", true),
            P("bottom", "STRING", "Colour at the bottom of the board", true, listOf("white", "black")), label, note),
        fn("wait", "Wait for something to load.", P("seconds", "INTEGER", "1 to 5", true), label, note),
        fn("ask_user", "Ask the user when a choice is truly theirs, or before an irreversible action they did not explicitly request.",
            P("question", "STRING", "Short spoken question", true)),
        fn("done", "Finish. Call it as soon as the goal is reached or proves impossible.",
            P("summary", "STRING", "Result for the user, one short spoken sentence, in their language", true),
            P("success", "BOOLEAN", "Whether the goal was reached", true)),
    )

    /** What the voice can do directly, without waking the screen agent. */
    val voice = listOf(
        fn("run_task", "Do anything on the phone that takes several steps, inside any app or website: search, play, write, fill in, configure, book.",
            P("goal", "STRING", "Complete goal with every detail the user gave, in their words", true)),
        fn("open_app", "Only open an app, nothing else to do in it.", P("name", "STRING", "App name", true)),
        fn("open_url", "Only open a web page, nothing else to do on it.", P("url", "STRING", "Full URL", true)),
        fn("control", "Instant phone control.",
            P("action", "STRING", "Action", true, listOf("home", "back", "recents", "notifications", "quick_settings", "lock", "screenshot",
                "volume_up", "volume_down", "mute", "play_pause", "next_track", "previous_track", "flashlight_on", "flashlight_off"))),
        fn("set_timer", "Start a countdown timer.", P("seconds", "INTEGER", "Duration in seconds", true), P("title", "STRING", "Name")),
        fn("set_alarm", "Set an alarm.", P("hour", "INTEGER", "0-23", true), P("minute", "INTEGER", "0-59", true), P("title", "STRING", "Name")),
        fn("see_screen", "Look at the current screen to answer a question about it."),
        fn("answer_task", "Pass the user's answer or correction to the running task.", P("text", "STRING", "What they said", true)),
        fn("stop_task", "Stop the running task."),
        fn("goodbye", "End the conversation when the user is finished, says thanks or goodbye."),
    )
}
