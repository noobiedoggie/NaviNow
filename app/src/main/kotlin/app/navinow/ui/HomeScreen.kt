package app.navinow.ui

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import app.navinow.core.Nickname
import app.navinow.core.Tank
import app.navinow.*
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sin

private val Title = TextStyle(color = Ink.Navy, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, letterSpacing = (-.2).sp)
private val Label = TextStyle(color = Ink.Navy, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
private val Small = TextStyle(color = Ink.Soft, fontSize = 14.sp, textAlign = TextAlign.Center)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    step: Step?, blocked: Boolean, vault: Vault, lesson: Lesson?,
    onLessonEnd: () -> Unit, onSkip: (Step) -> Unit, onVoice: (mine: Boolean) -> Unit, onMute: (Boolean) -> Unit,
    onNames: (List<String>) -> Unit, onAssist: () -> Unit, assistant: () -> Boolean,
    onStep: (Step) -> Unit, onUnblock: () -> Unit, onEnabled: (Boolean) -> Unit, onWake: () -> Unit, onKey: suspend (String) -> String?,
) {
    val clock = rememberClock()
    val behind = rememberLayerBackdrop()
    val phase by Navi.phase.collectAsState()
    val mute by Navi.micBlocked.collectAsState()
    val muted by Navi.muted.collectAsState()
    val level = animateFloatAsState((lesson?.level ?: Navi.level).collectAsState().value, spring(stiffness = 400f), label = "level")
    val strangers by Navi.stranger.collectAsState()
    var stranger by remember { mutableStateOf(false) }
    LaunchedEffect(strangers) { if (strangers > 0) { stranger = true; delay(2400); stranger = false } }
    var enabled by remember { mutableStateOf(vault.enabled) }
    val call by Navi.call.collectAsState()
    var settings by remember { mutableStateOf(false) }
    // The names are given during the setup, and can be changed later.
    var naming by remember { mutableStateOf(false) }
    val card = if (naming && step == null) Step.NAME else step
    val live = card == null && enabled && lesson == null
    val typing by animateFloatAsState(if (WindowInsets.isImeVisible) 1f else 0f, spring(dampingRatio = .8f, stiffness = 300f), label = "typing")
    val grey = animateFloatAsState(if (muted && live) 1f else 0f, tween(360), label = "grey")
    val haptic = LocalHapticFeedback.current
    val mic by rememberUpdatedState { if (live) onMute(!muted) }

    Box(Modifier.fillMaxSize()) {
        Sea(Modifier.fillMaxSize().layerBackdrop(behind), clock)

        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(.9f))
            val awake by animateFloatAsState(if (live || card != null) 1f else .82f, spring(dampingRatio = .6f, stiffness = 200f), label = "awake")
            var pressed by remember { mutableStateOf(false) }
            var held by remember { mutableStateOf(false) }
            val push by animateFloatAsState(if (held) .86f else if (pressed) .94f else 1f, spring(dampingRatio = .4f, stiffness = 500f), label = "push")
            // The square can be thrown around: it springs back, the water takes longer to calm down.
            val pull = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
            val tank = remember { Tank().apply { water.launch() } }
            // Each line learnt makes the boat jump.
            val at = lesson?.at?.collectAsState()?.value ?: 0
            LaunchedEffect(at) { if (at > 0) tank.water.launch() }
            val scope = rememberCoroutineScope()
            val density = LocalDensity.current.density
            Mark(
                Modifier.size(lerp(208.dp, 112.dp, typing.coerceIn(0f, 1f)))
                    .offset { pull.value.round() }
                    .graphicsLayer { val k = awake * push; scaleX = k; scaleY = k; alpha = .55f + .45f * ((awake - .82f) / .18f).coerceIn(0f, 1f) }
                    .drawBehind {
                        val r = size.width * (.78f + .06f * level.value); val c = center + Offset(0f, size.height * .06f)
                        val g = grey.value; fun fade(k: Color, a: Float) = lerp(k, Color(0xFF9AA3AD), g).copy(a * (1f - .4f * g))
                        drawCircle(Brush.radialGradient(0f to fade(Ink.Sky, .5f), .55f to fade(Ink.Cyan, .24f), 1f to Color.Transparent, center = c, radius = r), r, c)
                    }
                    .semantics { role = Role.Button; contentDescription = "Parler à Navi"; onClick { onWake(); true }; onLongClick(if (muted) "Rallumer le micro" else "Couper le micro") { mic(); true } }
                    .pointerInput(Unit) {
                        fun back() { scope.launch { pull.animateTo(Offset.Zero, spring(dampingRatio = .46f, stiffness = 130f)) } }
                        detectDragGestures(onDragEnd = ::back, onDragCancel = ::back) { e, d ->
                            e.consume()
                            // The further it goes, the harder it pulls back.
                            val far = 1f / (1f + pull.value.getDistance() / (190 * density))
                            scope.launch { pull.snapTo(pull.value + d * far) }
                        }
                    }
                    .pointerInput(live) { detectTapGestures(
                        // Held, then let go: the microphone goes off, or comes back.
                        onPress = { pressed = true; held = false; val up = tryAwaitRelease(); pressed = false; if (held && up) mic(); held = false },
                        onLongPress = { if (live) { held = true; haptic.performHapticFeedback(HapticFeedbackType.LongPress) } }, onTap = { if (live) onWake() }) },
                clock, tank, { pull.value / density }, { level.value }, grey = { grey.value },
            )
            Spacer(Modifier.height(lerp(44.dp, 22.dp, typing.coerceIn(0f, 1f))))
            if (lesson != null) Reading(lesson, at) else AnimatedContent(
                when { card == Step.NAME -> card.title; card != null -> ""; !enabled -> "En pause"; muted -> "Micro coupé"; phase == Phase.OFF || mute -> "Micro occupé"; phase == Phase.LISTENING -> "Je t'écoute"; stranger -> "Voix non reconnue"; else -> "Dis « $call »" },
                transitionSpec = { (fadeIn(tween(300, 90)) + slideInVertically { it / 3 }) togetherWith fadeOut(tween(140)) }, label = "state",
            ) { BasicText(it, Modifier.fillMaxWidth(), style = Title) }
            Spacer(Modifier.weight(1f))
            AnimatedContent(
                if (lesson != null) null to true else card to false, Modifier.fillMaxWidth(),
                transitionSpec = {
                    (fadeIn(tween(320, 100)) + slideInVertically(spring(dampingRatio = .72f, stiffness = 260f)) { it / 2 } + scaleIn(initialScale = .92f)) togetherWith
                        (fadeOut(tween(160)) + scaleOut(targetScale = .94f)) using SizeTransform(clip = false)
                }, contentAlignment = Alignment.BottomCenter, label = "step",
            ) { (s, learning) ->
                if (learning) Progress(lesson, onLessonEnd)
                else if (s == null) Box(Modifier.fillMaxWidth().padding(bottom = 46.dp), Alignment.Center) { GlassSwitch(enabled, behind) { enabled = it; onEnabled(it) } }
                else if (s == Step.NAME) NameCard(vault.names.map { it.name }, behind, setup = step != null) { naming = false; onNames(it) }
                else StepCard(s, blocked && s == Step.CONTROL, behind, onStep, onUnblock, onSkip, onKey)
            }
        }

        AnimatedVisibility(card == null && lesson == null, Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(18.dp), enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
            GlassButton(behind, Modifier.size(48.dp), label = "Réglages", onClick = { settings = true }) { Sliders() }
        }
        Sheet(settings && lesson == null, behind, vault, { settings = false }, { settings = false; onVoice(it) }, { settings = false; naming = true }, { settings = false; onAssist() }, assistant, onKey)
    }
}

@Composable
private fun StepCard(s: Step, blocked: Boolean, behind: Backdrop, onStep: (Step) -> Unit, onUnblock: () -> Unit, onSkip: (Step) -> Unit, onKey: suspend (String) -> String?) {
    val scope = rememberCoroutineScope()
    val paste = rememberPaste()
    var error by remember(s) { mutableStateOf<String?>(null) }
    var busy by remember(s) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(bottom = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        GlassButton(behind, Modifier.fillMaxWidth().height(66.dp), label = s.title, onClick = {
            if (s != Step.KEY) onStep(s) else if (!busy) scope.launch { busy = true; error = onKey(paste()); busy = false }
        }) {
            BasicText(if (busy) "Un instant…" else s.title, style = Label)
        }
        val hint = error ?: if (blocked) "Réglage grisé ? Touche ici, puis ⋮ › Autoriser" else s.hint
        Box(Modifier.heightIn(min = 46.dp).fillMaxWidth().pointerInput(blocked) { detectTapGestures { if (blocked) onUnblock() else if (s == Step.VOICE || s == Step.ASSIST) onSkip(s) } }, Alignment.Center) {
            BasicText(hint, style = if (blocked || error != null) Small.copy(color = Ink.Blue, fontWeight = FontWeight.Medium) else Small)
        }
        Dots(s)
    }
}

/** How far the setup is. */
@Composable
private fun Dots(s: Step) = Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    for (e in Step.entries) {
        val on by animateFloatAsState(if (e == s) 1f else 0f, spring(dampingRatio = .7f), label = "dot")
        Canvas(Modifier.size(lerp(6.dp, 20.dp, on.coerceIn(0f, 1f)), 6.dp)) {
            drawRoundRect(if (e.ordinal <= s.ordinal) Ink.Sky else Ink.Navy.copy(.14f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height))
        }
    }
}

/** The nicknames: type one, it becomes a drop; touch a drop, it goes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NameCard(first: List<String>, behind: Backdrop, setup: Boolean, onDone: (List<String>) -> Unit) {
    var names by remember { mutableStateOf(first) }
    var text by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    fun add(): List<String> { names = Nickname.read((names + text).joinToString(",")); text = ""; return names }
    fun done() { val all = add(); focus.clearFocus(); onDone(all) }
    BackHandler(!setup) { focus.clearFocus(); onDone(first) }
    Column(Modifier.fillMaxWidth().padding(bottom = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FlowRow(Modifier.fillMaxWidth().animateContentSize(spring(dampingRatio = .8f, stiffness = 420f)), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in names) key(n) {
                Row(
                    Modifier.height(42.dp).glass(behind, CircleShape, Ink.Sky.copy(.72f), bend = 10.dp).semantics { role = Role.Button; contentDescription = "Enlever $n"; onClick { names = names - n; true } }
                        .pointerInput(n) { detectTapGestures { names = names - n } }.padding(start = 17.dp, end = 13.dp),
                    Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
                ) {
                    BasicText(n, style = Label.copy(fontSize = 15.sp, color = Color.White))
                    Canvas(Modifier.size(9.dp)) { for ((a, b) in listOf(Offset.Zero to Offset(size.width, size.height), Offset(size.width, 0f) to Offset(0f, size.height))) drawLine(Color.White.copy(.85f), a, b, 1.8.dp.toPx(), StrokeCap.Round) }
                }
            }
        }
        if (names.isNotEmpty()) Spacer(Modifier.height(12.dp))
        if (names.size < Nickname.MOST) {
            BasicTextField(
                text, { t -> if (t.lastOrNull() in listOf(',', '\n')) { text = t.dropLast(1); add() } else text = t.take(Nickname.LONGEST) }, Modifier.fillMaxWidth().semantics { contentDescription = "Pseudo" },
                textStyle = Label.copy(textAlign = TextAlign.Center), singleLine = true, cursorBrush = SolidColor(Ink.Sky),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions { if (text.isBlank()) done() else add() },
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().height(58.dp).glass(behind, CircleShape, Color.White.copy(.62f), blur = 6.dp, bend = 12.dp).padding(horizontal = 24.dp), Alignment.Center) {
                        if (text.isEmpty()) BasicText(if (names.isEmpty()) "Un pseudo" else "Un autre", style = Label.copy(color = Ink.Soft.copy(.7f), fontWeight = FontWeight.Medium))
                        field()
                    }
                },
            )
            Spacer(Modifier.height(12.dp))
        }
        val label = if (names.isEmpty() && text.isBlank()) (if (setup) "Passer" else "Aucun") else "Continuer"
        GlassButton(behind, Modifier.fillMaxWidth().height(62.dp), label = label, onClick = ::done) { BasicText(label, style = Label) }
        if (setup) { Spacer(Modifier.height(20.dp)); Dots(Step.NAME) }
    }
}

/** The line to read aloud. */
@Composable
private fun Reading(lesson: Lesson, at: Int) {
    val over by lesson.over.collectAsState()
    val again by lesson.again.collectAsState()
    var retry by remember(at) { mutableStateOf(false) }
    val before = remember(at) { again }
    LaunchedEffect(again) { if (again > before) retry = true }
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    AnimatedContent(
        at to over, Modifier.fillMaxWidth().heightIn(min = 64.dp), contentAlignment = Alignment.Center,
        transitionSpec = { (fadeIn(tween(300, 90)) + slideInVertically { it / 3 }) togetherWith fadeOut(tween(140)) }, label = "line",
    ) { (i, end) ->
        BasicText(when (end) { true -> "Je te reconnais"; false -> "Micro occupé"; null -> lesson.lines.getOrNull(i)?.let { "« ${it.text} »" } ?: "Un instant…" }, Modifier.fillMaxWidth(), style = Title)
    }
    Spacer(Modifier.height(8.dp))
    val vague by lesson.vague.collectAsState()
    BasicText(if (over == true && vague != null) "« $vague » est dur à entendre" else if (over != null || at >= lesson.lines.size) "" else if (retry) "Encore une fois" else "Lis à voix haute", style = if (retry) Small.copy(color = Ink.Blue, fontWeight = FontWeight.Medium) else Small)
}

/** One drop per line, which fills while Navi hears it. */
@Composable
private fun Progress(lesson: Lesson?, stop: () -> Unit) {
    BackHandler { stop() }
    var last by remember { mutableStateOf(lesson) }
    if (lesson != null) last = lesson
    val at = last?.at?.collectAsState()?.value ?: return
    val part by animateFloatAsState(last!!.part.collectAsState().value, spring(stiffness = 300f), label = "part")
    Column(Modifier.fillMaxWidth().padding(bottom = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (last!!.lines.size > 12) 4.dp else 6.dp)) {
            for (i in last!!.lines.indices) {
                val wide by animateFloatAsState(if (i == at) 2.4f else 1f, spring(dampingRatio = .7f), label = "wide")
                Canvas(Modifier.weight(wide.coerceAtLeast(.5f)).height(8.dp)) {
                    val r = androidx.compose.ui.geometry.CornerRadius(size.height)
                    drawRoundRect(Ink.Navy.copy(.12f), cornerRadius = r)
                    val k = if (i < at) 1f else if (i == at) part else 0f
                    if (k > .01f) drawRoundRect(Ink.Sky, size = androidx.compose.ui.geometry.Size((size.width * k).coerceAtLeast(size.height), size.height), cornerRadius = r)
                }
            }
        }
        Box(Modifier.heightIn(min = 60.dp).fillMaxWidth().semantics { role = Role.Button; onClick { stop(); true } }.pointerInput(Unit) { detectTapGestures { stop() } }, Alignment.Center) {
            BasicText("Plus tard", style = Small)
        }
    }
}

@Composable
private fun BoxScope.Sheet(open: Boolean, behind: Backdrop, vault: Vault, close: () -> Unit, onVoice: (mine: Boolean) -> Unit, onNames: () -> Unit, onAssist: () -> Unit, assistant: () -> Boolean, onKey: suspend (String) -> String?) {
    val scope = rememberCoroutineScope()
    val paste = rememberPaste()
    var voice by remember { mutableStateOf(vault.voice) }
    var note by remember(open) { mutableStateOf("Remplacer la clé") }
    BackHandler(open, close)
    AnimatedVisibility(open, Modifier.matchParentSize(), enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } })
    }
    AnimatedVisibility(
        open, Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically(spring(dampingRatio = .78f, stiffness = 300f)) { it } + fadeIn(), exit = slideOutVertically(spring(stiffness = 420f)) { it } + fadeOut(),
    ) {
        Column(
            Modifier.navigationBarsPadding().padding(16.dp).fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures {} }
                .glass(behind, RoundedCornerShape(38.dp), Color.White.copy(.5f), blur = 12.dp, bend = 26.dp)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, name) in Vault.VOICES) Chip(name, id == voice, Modifier.weight(1f).semantics { contentDescription = "Voix $name" }) { voice = id; vault.voice = id }
            }
            val mine = remember(open) { vault.print != null }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Ma voix", mine, Modifier.weight(1f)) { onVoice(true) }
                Chip("Tout le monde", !mine, Modifier.weight(1f)) { if (mine) onVoice(false) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Pseudos", remember(open) { vault.names.isNotEmpty() }, Modifier.weight(1f), onNames)
                Chip("Bouton on/off", remember(open) { assistant() }, Modifier.weight(1f), onAssist)
            }
            Chip(note, false, Modifier.fillMaxWidth()) { scope.launch { note = "Un instant…"; note = onKey(paste()) ?: "Clé enregistrée" } }
        }
    }
}

@Composable
private fun Chip(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val k by animateFloatAsState(if (on) 1f else 0f, tween(240), label = "chip")
    val click by rememberUpdatedState(onClick)
    Box(modifier.height(48.dp).semantics { role = Role.Button; selected = on; onClick { click(); true } }.pointerInput(Unit) { detectTapGestures { click() } }, Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            drawRoundRect(lerp(Color.White.copy(.55f), Ink.Sky, k), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
        }
        BasicText(text, style = Label.copy(fontSize = 15.sp, color = lerp(Ink.Navy, Color.White, k)))
    }
}

@Composable
private fun rememberPaste(): () -> String {
    val c = LocalContext.current
    return remember { { c.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(c)?.toString().orEmpty() } }
}

@Composable
private fun Sliders() = Canvas(Modifier.size(20.dp)) {
    val w = 2.dp.toPx()
    for ((y, x) in listOf(.28f to .68f, .72f to .32f)) {
        drawLine(Ink.Navy, Offset(0f, size.height * y), Offset(size.width, size.height * y), w, StrokeCap.Round)
        drawCircle(Color.White, 3.6.dp.toPx(), Offset(size.width * x, size.height * y))
        drawCircle(Ink.Navy, 3.6.dp.toPx(), Offset(size.width * x, size.height * y), style = Stroke(w))
    }
}

/** Sky and sea, slowly drifting. It gives the glass something to bend. */
@Composable
private fun Sea(modifier: Modifier, clock: FloatState) {
    val wave = remember { Path() }
    Canvas(modifier) {
        val t = clock.floatValue
        drawRect(Brush.verticalGradient(0f to Color.White, .55f to Ink.Ice, 1f to Color(0xFFCDE9FF)))
        fun glow(x: Float, y: Float, r: Float, c: Color) = drawCircle(Brush.radialGradient(listOf(c, Color.Transparent), Offset(x, y), r), r, Offset(x, y))
        val w = size.width; val h = size.height
        glow(w * (.18f + .06f * sin(t * .23f)), h * (.20f + .03f * sin(t * .31f)), w * .62f, Ink.Cyan.copy(.34f))
        glow(w * (.92f + .05f * sin(t * .19f + 1f)), h * (.42f + .04f * sin(t * .27f)), w * .58f, Ink.Blue.copy(.15f))
        for (k in 0..3) {
            wave.rewind()
            val y = h * (.76f + .062f * k)
            val a = 13.dp.toPx() * (1f - k * .12f)
            wave.moveTo(0f, h); var x = 0f
            while (x <= w + 12f) { wave.lineTo(x, y + a * sin(x / w * 6.4f + t * (.55f - .09f * k) * (if (k % 2 == 0) 1 else -1) + k * 1.7f) + a * .4f * sin(x / w * 11f - t * .4f + k)); x += 12f }
            wave.lineTo(w, h); wave.close()
            drawPath(wave, Brush.verticalGradient(listOf(listOf(Ink.Cyan, Ink.Sky, Ink.Cyan, Ink.Sky)[k].copy(.26f), Ink.Sky.copy(.10f)), y - a, h))
            drawPath(wave, Color.White.copy(.55f), style = Stroke(1.2.dp.toPx()))
        }
    }
}
