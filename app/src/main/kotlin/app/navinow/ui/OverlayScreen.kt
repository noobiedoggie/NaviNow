package app.navinow.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.navinow.core.Tank
import app.navinow.Dock
import app.navinow.Navi
import app.navinow.Phase
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.sin

/** Navi over any app: a glow around the screen, the glass square with its boat, and what is being said beside it. */
@Composable
fun OverlayScreen(dock: Dock) {
    val phase by Navi.phase.collectAsState()
    val clock = rememberClock()
    val pos = remember { Animatable(dock.at, Offset.VectorConverter) }
    LaunchedEffect(Unit) {
        snapshotFlow { dock.at to dock.held }.collectLatest { (to, held) ->
            if (held) pos.snapTo(to) else pos.animateTo(to, spring(dampingRatio = .68f, stiffness = 230f), dock.momentum())
        }
    }
    var born by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { born = true }
    val shown = born && phase != Phase.ASLEEP && phase != Phase.OFF
    val side by animateDpAsState((if (phase == Phase.ACTING) Dock.SMALL else Dock.BIG).dp, spring(dampingRatio = .7f, stiffness = 260f), label = "side")
    Box(Modifier.fillMaxSize().onSizeChanged(dock::resize)) {
        Glow(phase, shown, clock)
        Drop(pos::value)
        Bubble(phase, shown, side, pos::value)
        Square(phase, shown, dock, side, clock, pos::value)
    }
}

/** What was on screen when Navi woke up, seen from [at]: the glass bends it. */
@Composable
private fun rememberBehind(at: () -> IntOffset): Backdrop {
    val screen = LocalWindowInfo.current.containerSize
    val photo by Navi.behind.collectAsState()
    val image = remember(photo) { photo?.asImageBitmap() }
    return rememberCanvasBackdrop {
        val i = image
        if (i == null) drawRect(Brush.linearGradient(listOf(Color(0xFFF7FCFF), Ink.Pale))) else drawImage(i, dstOffset = -at(), dstSize = screen)
    }
}

/** The square. It goes where the finger takes it, and its water feels every move. */
@Composable
private fun Square(phase: Phase, shown: Boolean, dock: Dock, side: Dp, clock: FloatState, pos: () -> Offset) {
    val grow by animateFloatAsState(if (shown) 1f else 0f, spring(dampingRatio = if (shown) .56f else 1f, stiffness = if (shown) 280f else 700f), label = "grow")
    val lift by animateFloatAsState(if (dock.held) 1.1f else 1f, spring(dampingRatio = .5f, stiffness = 420f), label = "lift")
    val level by Navi.level.collectAsState()
    val wind = animateFloatAsState(if (phase == Phase.THINKING) .5f else level, spring(stiffness = 300f), label = "wind")
    val photo by Navi.behind.collectAsState()
    val clear = animateFloatAsState(if (photo == null) 0f else 1f, tween(400), label = "clear")
    val tank = remember { Tank().apply { water.launch() } }
    val density = LocalDensity.current.density
    val half = with(LocalDensity.current) { side.toPx() / 2 }
    val behind = rememberBehind { (pos() - Offset(half, half)).round() }
    Box(
        Modifier.offset { (pos() - Offset(half, half)).round() }.size(side)
            .graphicsLayer { alpha = (grow * 1.6f).coerceIn(0f, 1f); val k = (.4f + .6f * grow) * lift; scaleX = k; scaleY = k },
    ) {
        Box(Modifier.matchParentSize().glass(behind, RoundedCornerShape(27), Color.White.copy(.12f), blur = 2.dp, bend = 14.dp))
        Mark(Modifier.matchParentSize(), clock, tank, { pos() / density }, { wind.value }, { clear.value })
    }
}

/** What Navi hears, says or does, on a drop of glass next to the square. */
@Composable
private fun Bubble(phase: Phase, shown: Boolean, side: Dp, pos: () -> Offset) {
    val heard by Navi.heard.collectAsState()
    val said by Navi.said.collectAsState()
    val action by Navi.action.collectAsState()
    val text = when (phase) { Phase.LISTENING, Phase.THINKING -> heard; Phase.ACTING -> action; else -> said }.trim()
    // While it works, each action shows up for a moment, then leaves the screen alone.
    var fresh by remember { mutableStateOf(true) }
    LaunchedEffect(text, phase) { fresh = true; if (phase == Phase.ACTING) { delay(1600); fresh = false } }
    val on = shown && fresh && text.isNotEmpty()
    val seen by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = if (on) .7f else 1f, stiffness = 420f), label = "seen")
    val kept = remember { mutableStateOf("") }
    if (on && kept.value != text) kept.value = text
    if (!on && seen < .02f) return

    var at by remember { mutableStateOf(IntOffset.Zero) }
    val behind = rememberBehind { at }
    val photo by Navi.behind.collectAsState()
    val small = phase == Phase.ACTING
    Box(
        Modifier.layout { m, c ->
            val p = m.measure(Constraints(maxWidth = minOf(c.maxWidth - 32.dp.roundToPx(), 300.dp.roundToPx())))
            layout(c.maxWidth, c.maxHeight) {
                val o = pos(); val gap = side.toPx() / 2 + 10.dp.toPx()
                val below = o.y < c.maxHeight * .55f
                at = IntOffset((o.x - p.width / 2).toInt().coerceIn(12.dp.roundToPx(), maxOf(12.dp.roundToPx(), c.maxWidth - p.width - 12.dp.roundToPx())), (if (below) o.y + gap else o.y - gap - p.height).toInt())
                val origin = TransformOrigin(((o.x - at.x) / p.width).coerceIn(0f, 1f), if (below) 0f else 1f)
                p.placeWithLayer(at) { alpha = seen.coerceIn(0f, 1f); val k = .72f + .28f * seen; scaleX = k; scaleY = k; transformOrigin = origin }
            }
        }
            .glass(behind, RoundedCornerShape(if (small) 16.dp else 22.dp), Color.White.copy(if (photo == null) .72f else .5f), blur = 8.dp, bend = 14.dp)
            .animateContentSize(spring(dampingRatio = .8f, stiffness = 420f))
            .padding(horizontal = if (small) 13.dp else 17.dp, vertical = if (small) 7.dp else 12.dp),
    ) {
        val s = kept.value
        BasicText(
            if (s.length > 110) "…" + s.takeLast(108) else s,
            style = TextStyle(color = Ink.Navy, fontSize = if (small) 13.sp else 16.sp, lineHeight = if (small) 16.sp else 21.sp, fontWeight = FontWeight.Medium),
            maxLines = if (small) 1 else 4, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Glow(phase: Phase, shown: Boolean, clock: FloatState) {
    val on = animateFloatAsState(if (!shown) 0f else when (phase) { Phase.LISTENING, Phase.THINKING, Phase.SPEAKING -> 1f; Phase.ACTING -> .28f; else -> 0f }, tween(520, easing = FastOutSlowInEasing), label = "glow")
    val level = animateFloatAsState(Navi.level.collectAsState().value, spring(stiffness = 300f), label = "level")
    Canvas(Modifier.fillMaxSize()) {
        val a = on.value
        if (a < .01f) return@Canvas
        val t = clock.floatValue
        val v = level.value
        fun pulse(k: Float) = a * (.42f + .16f * sin(t * 1.6f + k) + .42f * v)
        val w = 26.dp.toPx() * (1f + 1.1f * v)
        edge(Ink.Sky, pulse(0f), Offset(0f, w * 1.3f), Offset.Zero, Size(size.width, w * 1.3f))
        edge(Ink.Cyan, pulse(1.6f), Offset(w, 0f), Offset.Zero, Size(w, size.height))
        edge(Ink.Cyan, pulse(3.1f), Offset(size.width - w, 0f), Offset(size.width - w, 0f), Size(w, size.height), Offset(size.width, 0f))
        edge(Ink.Sky, pulse(4.7f), Offset(0f, size.height - w * 1.6f), Offset(0f, size.height - w * 1.6f), Size(size.width, w * 1.6f), Offset(0f, size.height))
    }
}

/** A soft gradient that is strongest on the screen border and gone at [inner]. */
private fun DrawScope.edge(c: Color, alpha: Float, inner: Offset, at: Offset, box: Size, border: Offset = Offset.Zero) {
    val k = alpha.coerceIn(0f, 1f)
    drawRect(Brush.linearGradient(0f to c.copy(k), .35f to c.copy(k * .42f), 1f to Color.Transparent, start = border, end = inner), at, box)
}

/** A drop leaves the square for each target; a ripple marks the touch. */
@Composable
private fun Drop(pos: () -> Offset) {
    val target by Navi.target.collectAsState()
    val at = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val ripple = remember { Animatable(1f) }
    val seen = remember { Animatable(0f) }
    LaunchedEffect(target?.n) {
        val g = target
        if (g == null) { seen.animateTo(0f, tween(160)); return@LaunchedEffect }
        if (seen.value < .05f) at.snapTo(pos())
        launch { seen.animateTo(1f, tween(70)) }
        launch { at.animateTo(Offset(g.x.toFloat(), g.y.toFloat()), spring(dampingRatio = .9f, stiffness = 1100f)) }
        delay(120)
        launch { ripple.snapTo(0f); ripple.animateTo(1f, tween(460, easing = LinearOutSlowInEasing)) }
        delay(160)
        seen.animateTo(0f, tween(180))
    }
    Canvas(Modifier.fillMaxSize()) {
        val r = ripple.value
        if (r < 1f) {
            drawCircle(Ink.Sky.copy(.6f * (1 - r)), 38.dp.toPx() * (.2f + .8f * r), at.value, style = Stroke(3.dp.toPx() * (1 - r) + 1f))
            drawCircle(Ink.Cyan.copy(.4f * (1 - r)), 24.dp.toPx() * r, at.value)
        }
        val s = seen.value
        if (s > .01f) {
            val d = 9.dp.toPx() * (.5f + .5f * s)
            drawCircle(Color.White.copy(.95f * s), d + 3.dp.toPx(), at.value)
            drawCircle(Brush.linearGradient(listOf(Ink.Cyan, Ink.Sky, Ink.Blue), at.value - Offset(d, d), at.value + Offset(d, d)), d, at.value, alpha = s)
        }
    }
}
