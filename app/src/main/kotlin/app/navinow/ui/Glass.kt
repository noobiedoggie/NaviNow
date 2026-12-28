package app.navinow.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow

/** Liquid glass: bends and brightens whatever is behind it, with a bright rim. */
fun Modifier.glass(
    behind: Backdrop, shape: CornerBasedShape, tint: Color = Color.White.copy(.28f), blur: Dp = 3.dp, bend: Dp = 18.dp,
    layer: (GraphicsLayerScope.() -> Unit)? = null,
) = drawBackdrop(
    backdrop = behind,
    shape = { shape },
    effects = { vibrancy(); blur(blur.toPx()); lens(bend.toPx() * .7f, bend.toPx() * 1.6f, depthEffect = true) },
    highlight = { Highlight(width = 1.dp, alpha = .95f) },
    shadow = { Shadow(radius = 22.dp, offset = DpOffset(0.dp, 8.dp), color = Color(0xFF2A6FC0).copy(.16f)) },
    innerShadow = { InnerShadow(radius = 10.dp, offset = DpOffset(0.dp, 3.dp), color = Color(0xFF6FB7F2).copy(.20f)) },
    layerBlock = layer,
    onDrawSurface = {
        drawRect(tint)
        drawRect(Brush.verticalGradient(0f to Color.White.copy(.42f), .45f to Color.Transparent, 1f to Color.White.copy(.14f)))
    },
)

/** A glass surface that swells under the finger. */
@Composable
fun GlassButton(behind: Backdrop, modifier: Modifier, shape: CornerBasedShape = CircleShape, tint: Color = Color.White.copy(.28f), label: String? = null,
                onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val press = remember { Animatable(0f) }
    var down by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val action by rememberUpdatedState(onClick)
    LaunchedEffect(down) { press.animateTo(if (down) 1f else 0f, spring(dampingRatio = .42f, stiffness = if (down) 900f else 380f)) }
    Box(
        modifier
            .semantics(mergeDescendants = true) { role = Role.Button; label?.let { contentDescription = it }; onClick { action(); true } }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = { down = true; tryAwaitRelease(); down = false },
                    onTap = { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); action() },
                )
            }
            .glass(behind, shape, tint, layer = { val k = 1f + .045f * press.value; scaleX = k; scaleY = k }),
        contentAlignment = Alignment.Center, content = content,
    )
}

/** The on/off switch: a drop of glass sliding over a sky-blue track. */
@Composable
fun GlassSwitch(on: Boolean, behind: Backdrop, onChange: (Boolean) -> Unit) {
    val p by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = .62f, stiffness = 420f), label = "switch")
    val haptic = LocalHapticFeedback.current
    val change by rememberUpdatedState(onChange)
    val state by rememberUpdatedState(on)
    Box(
        Modifier.size(92.dp, 48.dp)
            .semantics { role = Role.Switch; contentDescription = "Écoute"; toggleableState = androidx.compose.ui.state.ToggleableState(on); onClick { change(!state); true } }
            .pointerInput(Unit) { detectTapGestures { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); change(!state) } }
            .glass(behind, CircleShape, lerp(Color.White.copy(.35f), Ink.Sky.copy(.62f), p.coerceIn(0f, 1f)), bend = 12.dp),
    ) {
        Box(
            Modifier.padding(5.dp).size(48.dp, 38.dp)
                .graphicsLayer { translationX = p * 34.dp.toPx(); val stretch = 1f + .35f * p * (1 - p); scaleX = stretch }
                .glass(behind, CircleShape, Color.White.copy(.78f), blur = 1.dp, bend = 10.dp),
        )
    }
}

/** A microphone, struck through as [off] goes to 1. */
@Composable
fun MicIcon(off: Float) = Canvas(Modifier.size(20.dp)) {
    val k = off.coerceIn(0f, 1f); val c = lerp(Ink.Navy, Color.White, k); val w = 1.9.dp.toPx(); val u = size.width / 20
    drawRoundRect(c, Offset(7 * u, 1.5f * u), Size(6 * u, 10.5f * u), CornerRadius(3 * u))
    drawArc(c, 0f, 180f, false, Offset(3.8f * u, 3.2f * u), Size(12.4f * u, 12.2f * u), style = Stroke(w, cap = StrokeCap.Round))
    drawLine(c, Offset(10 * u, 15.6f * u), Offset(10 * u, 18.4f * u), w, StrokeCap.Round)
    if (k > .01f) {
        val a = Offset(2.6f * u, 2f * u); val b = a + Offset(15f * u, 16f * u) * k
        drawLine(Ink.Navy, a + Offset(1.5f * u, -1.2f * u), b + Offset(1.5f * u, -1.2f * u), w * 1.3f, StrokeCap.Round)
        drawLine(c, a, b, w, StrokeCap.Round)
    }
}
