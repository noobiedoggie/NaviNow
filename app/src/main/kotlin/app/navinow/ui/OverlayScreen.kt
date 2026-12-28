package app.navinow.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.navinow.Navi
import app.navinow.Phase
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

private val Smooth = spring<Float>(dampingRatio = .74f, stiffness = 260f)

/** Navi over any app: a glow around the screen, a glass capsule, and the boat that sails to what it touches. */
@Composable
fun OverlayScreen() {
    val phase by Navi.phase.collectAsState()
    val clock = rememberClock()
    Box(Modifier.fillMaxSize()) {
        Glow(phase, clock)
        Sailor(clock)
        Capsule(phase, clock)
    }
}

@Composable
private fun Glow(phase: Phase, clock: FloatState) {
    val on = animateFloatAsState(when (phase) { Phase.LISTENING, Phase.THINKING, Phase.SPEAKING -> 1f; Phase.ACTING -> .28f; else -> 0f }, tween(520, easing = FastOutSlowInEasing), label = "glow")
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
        edge(Ink.Blue, pulse(3.1f), Offset(size.width - w, 0f), Offset(size.width - w, 0f), Size(w, size.height), Offset(size.width, 0f))
        edge(Ink.Sky, pulse(4.7f), Offset(0f, size.height - w * 1.6f), Offset(0f, size.height - w * 1.6f), Size(size.width, w * 1.6f), Offset(0f, size.height))
    }
}

/** A soft gradient that is strongest on the screen border and gone at [inner]. */
private fun DrawScope.edge(c: Color, alpha: Float, inner: Offset, at: Offset, box: Size, border: Offset = Offset.Zero) {
    val k = alpha.coerceIn(0f, 1f)
    drawRect(Brush.linearGradient(0f to c.copy(k), .35f to c.copy(k * .42f), 1f to Color.Transparent, start = border, end = inner), at, box)
}

@Composable
private fun Capsule(phase: Phase, clock: FloatState) {
    val d = LocalDensity.current
    val view = androidx.compose.ui.platform.LocalView.current
    val screen = LocalWindowInfo.current.containerSize
    val bar = remember(view) { (ViewCompat.getRootWindowInsets(view)?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())?.top ?: 0) }
    val top = with(d) { maxOf(bar.toDp(), 28.dp) }
    val wide = with(d) { screen.width.toDp() }

    var born by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { born = true }
    val shown = born && phase != Phase.ASLEEP && phase != Phase.OFF
    val acting = phase == Phase.ACTING

    // Acting, it folds into the corner of the status bar, where it hides nothing.
    val fold by animateFloatAsState(if (acting) 1f else 0f, Smooth, label = "fold")
    val grow by animateFloatAsState(if (shown) 1f else 0f, spring(dampingRatio = if (shown) .66f else 1f, stiffness = 320f), label = "grow")
    val heard by Navi.heard.collectAsState()
    val said by Navi.said.collectAsState()
    val action by Navi.action.collectAsState()
    val text = when (phase) { Phase.LISTENING, Phase.THINKING -> heard; Phase.SPEAKING -> said; Phase.ACTING -> action; else -> said }.trim()

    val roomy by animateDpAsState(if (text.isEmpty()) 156.dp else minOf(wide - 32.dp, 340.dp), spring(dampingRatio = .8f, stiffness = 300f), label = "width")
    val width = lerp(roomy, if (action.isEmpty()) 34.dp else 148.dp, fold)
    val height = lerp(60.dp, 28.dp, fold)
    val x = lerp((wide - roomy) / 2, 10.dp, fold)
    val y = lerp(top + 8.dp, maxOf(6.dp, (top - 28.dp) / 2), fold)

    val photo by Navi.behind.collectAsState()
    val px = with(d) { x.toPx() }; val py = with(d) { y.toPx() }
    val image = remember(photo) { photo?.asImageBitmap() }
    val behind = rememberCanvasBackdrop {
        val i = image
        if (i == null) drawRect(Brush.linearGradient(listOf(Color(0xFFF7FCFF), Ink.Pale)))
        else drawImage(i, dstOffset = IntOffset(-px.toInt(), -py.toInt()), dstSize = IntSize(screen.width, screen.height))
    }

    Row(
        Modifier.offset(x, y).size(width, height)
            .graphicsLayer { alpha = grow.coerceIn(0f, 1f); val k = .6f + .4f * grow; scaleX = k; scaleY = k; translationY = (1 - grow) * -26.dp.toPx(); transformOrigin = TransformOrigin(.5f, 0f) }
            .glass(behind, RoundedCornerShape(50), if (photo == null) Color.White.copy(.72f) else Color.White.copy(.46f), blur = 7.dp, bend = 16.dp)
            .padding(horizontal = lerp(10.dp, 4.dp, fold)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val level = animateFloatAsState(Navi.level.collectAsState().value, spring(stiffness = 500f), label = "voice")
        Mark(Modifier.size(lerp(42.dp, 21.dp, fold)), clock, { level.value })
        Spacer(Modifier.width(lerp(10.dp, 6.dp, fold)))
        AnimatedContent(
            text.isEmpty() to acting, Modifier.weight(1f),
            transitionSpec = { fadeIn(tween(200, 60)) togetherWith fadeOut(tween(120)) }, contentAlignment = Alignment.CenterStart, label = "content",
        ) { (empty, small) ->
            if (empty && !small) Wave(Modifier.fillMaxWidth().height(30.dp).padding(end = 8.dp), clock, phase == Phase.THINKING) { level.value }
            else BasicText(
                if (text.length > 90) "…" + text.takeLast(88) else text,
                style = TextStyle(color = Ink.Navy, fontSize = if (small) 12.sp else 15.sp, lineHeight = if (small) 14.sp else 19.sp, fontWeight = FontWeight.Medium),
                maxLines = if (small) 1 else 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Two crossing swells that rise with the voice. */
@Composable
private fun Wave(modifier: Modifier, clock: FloatState, calm: Boolean, level: () -> Float) {
    val a = remember { Path() }
    Canvas(modifier) {
        val t = clock.floatValue
        val v = if (calm) .12f + .1f * sin(t * 5f) else level()
        for (k in 0..2) {
            a.rewind()
            var x = 0f
            while (x <= size.width) {
                val u = x / size.width
                val y = size.height / 2 + sin(u * PI.toFloat() * (2.4f + k * .7f) + t * (4.2f - k * 1.1f) + k) * sin(u * PI.toFloat()) * size.height * (.07f + .43f * v) * (1f - k * .24f)
                if (x == 0f) a.moveTo(x, y) else a.lineTo(x, y)
                x += 3f
            }
            drawPath(a, listOf(Ink.Blue, Ink.Sky, Ink.Cyan)[k], 1f - k * .2f, Stroke(2.4.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

/** The boat glides to each target; a ripple marks the touch. */
@Composable
private fun Sailor(clock: FloatState) {
    val target by Navi.target.collectAsState()
    val screen = LocalWindowInfo.current.containerSize
    val at = remember { Animatable(Offset(screen.width / 2f, screen.height * .8f), Offset.VectorConverter) }
    val ripple = remember { Animatable(1f) }
    val seen = remember { Animatable(0f) }
    LaunchedEffect(target?.n) {
        val g = target
        if (g == null) { seen.animateTo(0f, tween(200)); return@LaunchedEffect }
        launch { seen.animateTo(1f, tween(90)) }
        launch { at.animateTo(Offset(g.x.toFloat(), g.y.toFloat()), spring(dampingRatio = .86f, stiffness = 900f)) }
        delay(120)
        launch { ripple.snapTo(0f); ripple.animateTo(1f, tween(420, easing = LinearOutSlowInEasing)) }
        // Gone before the next look at the screen.
        delay(220)
        seen.animateTo(0f, tween(160))
    }
    Canvas(Modifier.fillMaxSize()) {
        val r = ripple.value
        if (r < 1f) {
            drawCircle(Ink.Sky.copy(.55f * (1 - r)), 34.dp.toPx() * (.25f + .75f * r), at.value, style = Stroke(3.dp.toPx() * (1 - r) + 1f))
            drawCircle(Color.White.copy(.35f * (1 - r)), 22.dp.toPx() * r, at.value)
        }
    }
    val half = with(LocalDensity.current) { 21.dp.toPx() }
    Mark(Modifier.offset { IntOffset((at.value.x - half).toInt(), (at.value.y - half).toInt()) }.size(42.dp).graphicsLayer { alpha = seen.value; val k = .7f + .3f * seen.value; scaleX = k; scaleY = k }, clock)
}
