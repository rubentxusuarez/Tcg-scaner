package com.tcgscanner.app

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.drawscope.scale
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

// ===================================================================== Datos

/** Un cuadrado contador: vida, lore, puntos, chakra… Se personaliza tocando su nombre. */
data class Sq(
    val label: String, val value: Int, val start: Int, val color: Int,
    val goal: Int = 0, val poison: Int = 0, val cmd: List<Int> = emptyList(), val perRound: Boolean = false,
) {
    fun json(): JSONObject = JSONObject().put("l", label).put("v", value).put("s", start).put("c", color).put("g", goal)
        .put("p", poison).put("cmd", JSONArray().also { a -> cmd.forEach { a.put(it) } }).put("r", perRound)

    companion object {
        fun from(o: JSONObject): Sq {
            val a = o.optJSONArray("cmd")
            return Sq(
                o.optString("l"), o.optInt("v"), o.optInt("s"), o.optInt("c"), o.optInt("g"), o.optInt("p"),
                if (a == null) emptyList() else (0 until a.length()).map { a.optInt(it) }, o.optBoolean("r"),
            )
        }
    }
}

data class LifeHist(val time: Long, val game: String, val winner: String, val result: String)

class LifePreset(
    val key: String, val name: String, val magic: Boolean, val counts: IntRange, val defaultCount: Int,
    val make: (Int) -> List<Sq>,
)

val LIFE_COLORS: List<Int> = listOf(
    0xFFB9D3F5, 0xFFF5C9A8, 0xFFB8DCC4, 0xFFF3C0C8, 0xFFF1E2A6, 0xFFD6C6F2, 0xFFC9CBD3, 0xFF9FD8E0,
).map { it.toInt() }

private fun col(i: Int) = LIFE_COLORS[i % LIFE_COLORS.size]

/** Naruto Mythos: chakra en azul y puntos de misión en otros colores. */
private val CHAKRA = 0xFF8FC1F0.toInt()
private val NARUTO_PTS = listOf(0xFFF5C9A8.toInt(), 0xFFB8DCC4.toInt())
private val EDGE_COLOR = Color(0xFFFF8F00)

val LIFE_PRESETS: List<LifePreset> = listOf(
    LifePreset("commander", "Commander", true, 2..6, 4) { n ->
        (0 until n).map { Sq("Jugador ${it + 1}", 40, 40, col(it), cmd = List(n) { 0 }) }
    },
    LifePreset("magic", "Magic 1 vs 1", true, 2..6, 2) { n ->
        (0 until n).map { Sq("Jugador ${it + 1}", 20, 20, col(it), cmd = List(n) { 0 }) }
    },
    LifePreset("lorcana", "Lorcana", false, 2..4, 2) { n ->
        (0 until n).map { Sq("Jugador ${it + 1} · Lore", 0, 0, col(it), goal = 20) }
    },
    LifePreset("riftbound", "Riftbound", false, 2..4, 2) { n ->
        (0 until n).map { Sq("Jugador ${it + 1} · Puntos", 0, 0, col(it), goal = 8) }
    },
    LifePreset("naruto", "Naruto Mythos", false, 4..4, 4) { _ ->
        listOf(
            Sq("J1 · Puntos", 0, 0, NARUTO_PTS[0]), Sq("J2 · Puntos", 0, 0, NARUTO_PTS[1]),
            Sq("J1 · Chakra", 5, 5, CHAKRA, perRound = true), Sq("J2 · Chakra", 5, 5, CHAKRA, perRound = true),
        )
    },
    LifePreset("libre", "Libre", false, 1..6, 2) { n ->
        (0 until n).map { Sq("Contador ${it + 1}", 0, 0, col(it)) }
    },
)

/** Estado del contador de partida (se guarda en el móvil y sobrevive a cerrar la app). */
object LifeStore {
    private var prefs: android.content.SharedPreferences? = null

    var preset by mutableStateOf("commander")
    val squares = mutableStateListOf<Sq>()
    var round by mutableIntStateOf(1)
    var edge by mutableIntStateOf(0)
    var cmdLoss by mutableStateOf(true)
    var keepOn by mutableStateOf(true)
    var vibrate by mutableStateOf(true)
    var hideBars by mutableStateOf(false)
    /** Pantalla en horizontal (Naruto Mythos: el móvil se pone de lado en la mesa). */
    var landscape by mutableStateOf(false)
    val mana = mutableStateListOf(0, 0, 0, 0, 0, 0, 0)   // W U B R G C y tormenta
    // Naruto Mythos: cronómetro del enfrentamiento, quién ha pasado en la misión y mejor de 3
    var clockMin by mutableIntStateOf(45)         // 0 = cuenta hacia arriba
    var clockAcc by mutableLongStateOf(0L)        // ms acumulados con el reloj parado
    var clockStart by mutableLongStateOf(0L)      // momento en que se puso en marcha (0 = parado)
    val passed = mutableStateListOf(false, false)
    val wins = mutableStateListOf(0, 0)
    var gameEnd by mutableStateOf<Int?>(null)     // (ya no se usa)
    var lastResult by mutableStateOf<String?>(null)  // aviso del resultado de la partida que acaba de terminar
    val history = mutableStateListOf<LifeHist>()

    val p: LifePreset get() = LIFE_PRESETS.firstOrNull { it.key == preset } ?: LIFE_PRESETS[0]

    fun init(ctx: Context) {
        val pr = ctx.getSharedPreferences("life", Context.MODE_PRIVATE)
        prefs = pr
        runCatching {
            val o = JSONObject(pr.getString("state", null) ?: error("vacío"))
            preset = o.optString("preset", "commander")
            o.optJSONArray("sq")?.let { a -> squares.clear(); for (i in 0 until a.length()) squares += Sq.from(a.getJSONObject(i)) }
            round = o.optInt("round", 1); edge = o.optInt("edge", 0)
            cmdLoss = o.optBoolean("cmdLoss", true); keepOn = o.optBoolean("keepOn", true)
            vibrate = o.optBoolean("vibrate", true); hideBars = o.optBoolean("hideBars", false)
            landscape = o.optBoolean("landscape2", false)
            clockMin = o.optInt("clockMin", 45); clockAcc = o.optLong("clockAcc", 0L); clockStart = o.optLong("clockStart", 0L)
            o.optJSONArray("passed")?.let { a -> for (i in 0 until minOf(2, a.length())) passed[i] = a.optBoolean(i) }
            o.optJSONArray("wins")?.let { a -> for (i in 0 until minOf(2, a.length())) wins[i] = a.optInt(i) }
            o.optJSONArray("mana")?.let { a -> for (i in 0 until minOf(a.length(), mana.size)) mana[i] = a.optInt(i) }
            o.optJSONArray("hist")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { h ->
                    history += LifeHist(h.optLong("t"), h.optString("g"), h.optString("w"), h.optString("r"))
                }
            }
        }
        if (squares.isEmpty()) squares.addAll(p.make(p.defaultCount))
        for (k in squares.indices) if (squares[k].label.endsWith(" · Puntos de misión")) squares[k] = squares[k].copy(label = squares[k].label.replace(" · Puntos de misión", " · Puntos"))
        if (preset == "naruto" && squares.size == 4 && squares[2].color == col(0) && squares[3].color == col(1)) {
            val d = p.make(4)
            for (i in 0 until 4) squares[i] = squares[i].copy(color = d[i].color)
        }
    }

    fun save() {
        val o = JSONObject().put("preset", preset).put("round", round).put("edge", edge)
            .put("cmdLoss", cmdLoss).put("keepOn", keepOn).put("vibrate", vibrate).put("hideBars", hideBars).put("landscape2", landscape)
            .put("clockMin", clockMin).put("clockAcc", clockAcc).put("clockStart", clockStart)
            .put("passed", JSONArray().also { a -> passed.forEach { a.put(it) } })
            .put("wins", JSONArray().also { a -> wins.forEach { a.put(it) } })
            .put("sq", JSONArray().also { a -> squares.forEach { a.put(it.json()) } })
            .put("mana", JSONArray().also { a -> mana.forEach { a.put(it) } })
            .put("hist", JSONArray().also { a ->
                history.take(200).forEach { h -> a.put(JSONObject().put("t", h.time).put("g", h.game).put("w", h.winner).put("r", h.result)) }
            })
        prefs?.edit()?.putString("state", o.toString())?.apply()
    }

    fun choosePreset(key: String) {
        preset = key
        squares.clear(); squares.addAll(p.make(p.defaultCount))
        clearExtras(); save()
    }

    /** Cambia el número de cuadrados conservando lo personalizado de los que ya estaban. */
    fun setCount(n: Int) {
        val base = p.make(n)
        val list = (0 until n).map { i ->
            squares.getOrNull(i)?.let { s -> if (p.magic) s.copy(cmd = List(n) { j -> s.cmd.getOrElse(j) { 0 } }) else s } ?: base[i]
        }
        squares.clear(); squares.addAll(list); save()
    }

    fun setStartAll(v: Int) {
        for (i in squares.indices) squares[i] = squares[i].copy(start = v, value = v)
        save()
    }

    fun change(i: Int, d: Int) {
        val s = squares.getOrNull(i) ?: return
        val v = s.value + d
        squares[i] = s.copy(value = if (p.magic) v else maxOf(0, v))
        save()
    }

    fun poison(i: Int, d: Int) {
        val s = squares.getOrNull(i) ?: return
        squares[i] = s.copy(poison = maxOf(0, s.poison + d)); save()
    }

    /** Daño de comandante que recibe [i] del comandante de [from]. */
    fun cmd(i: Int, from: Int, d: Int) {
        val s = squares.getOrNull(i) ?: return
        val list = List(squares.size) { j -> s.cmd.getOrElse(j) { 0 } }.toMutableList()
        val old = list[from]
        val new = maxOf(0, old + d)
        list[from] = new
        squares[i] = s.copy(cmd = list, value = if (cmdLoss) s.value - (new - old) else s.value)
        save()
    }

    fun edit(i: Int, s: Sq) { if (i in squares.indices) { squares[i] = s; save() } }

    fun nextRound(d: Int) {
        val r = (round + d).coerceIn(1, 4)
        if (r == round) return
        round = r
        if (d > 0) for (i in squares.indices) if (squares[i].perRound) squares[i] = squares[i].copy(value = squares[i].start)
        save()
    }

    fun toggleEdge() { edge = if (edge == 0) 1 else 0; save() }

    // ---------------------------------------------------------- Naruto: crono, pasar y mejor de 3
    const val MISSIONS = 4
    val clockOn get() = clockStart > 0
    fun clockMs(now: Long = System.currentTimeMillis()) = clockAcc + if (clockStart > 0) now - clockStart else 0L
    fun toggleClock() {
        val now = System.currentTimeMillis()
        if (clockStart > 0) { clockAcc += now - clockStart; clockStart = 0 } else clockStart = now
        save()
    }
    fun resetClock() { clockAcc = 0; clockStart = 0; save() }
    fun changeClockMin(m: Int) { clockMin = m.coerceIn(0, 300); save() }

    /** Un jugador pasa (o se arrepiente). Cuando pasan los dos se acaba la misión; tras la última, la partida. */
    fun pass(pl: Int) {
        passed[pl] = !passed[pl]
        if (passed[0] && passed[1]) {
            passed[0] = false; passed[1] = false
            if (round < MISSIONS) nextRound(1)
            else finishGame()
        }
        save()
    }

    /** En la misión 4 los dos han pulsado «Terminar»: gana quien tenga más puntos (empate: quien tenga el Edge). */
    private fun finishGame() {
        val a = squares.getOrNull(0)?.value ?: 0
        val b = squares.getOrNull(1)?.value ?: 0
        val winner = if (a > b) 0 else if (b > a) 1 else edge
        nextGame(winner)
        resetClock()
        val tie = if (a == b) " (empate a puntos: gana por el Edge)" else ""
        lastResult = if (wins[winner] >= 2) {
            val r = "🏆 J${winner + 1} gana el mejor de 3 (${wins[0]}–${wins[1]}). Partida: $a–$b$tie"
            wins[0] = 0; wins[1] = 0
            r
        } else "J${winner + 1} gana la partida $a–$b$tie · Mejor de 3: ${wins[0]}–${wins[1]}"
        save()
    }

    /** Apunta la partida en el mejor de 3 y prepara la siguiente. */
    fun nextGame(winner: Int) {
        if (winner in 0..1) wins[winner] = wins[winner] + 1
        val w = if (winner in 0..1) squares.getOrNull(winner)?.label.orEmpty() else "Empate"
        history.add(0, LifeHist(System.currentTimeMillis(), p.name, w,
            squares.joinToString(" · ") { "${it.label} ${it.value}" } + " · Mejor de 3: ${wins[0]}–${wins[1]}"))
        for (i in squares.indices) squares[i] = squares[i].copy(value = squares[i].start)
        round = 1; passed[0] = false; passed[1] = false; gameEnd = null
        save()
    }

    /** Empieza un mejor de 3 nuevo: marcador y crono a cero. */
    fun newMatch() {
        wins[0] = 0; wins[1] = 0; passed[0] = false; passed[1] = false; gameEnd = null
        for (i in squares.indices) squares[i] = squares[i].copy(value = squares[i].start)
        round = 1; clockAcc = 0; clockStart = 0
        save()
    }

    private fun clearExtras() {
        round = 1
        // Reiniciar también pone a cero el crono, los pases y el mejor de 3
        clockAcc = 0; clockStart = 0; passed[0] = false; passed[1] = false; wins[0] = 0; wins[1] = 0; gameEnd = null
        edge = Random.nextInt(2)
        for (i in mana.indices) mana[i] = 0
    }

    /** Apunta la partida en el historial (ganador: índice, -1 empate, null sin ganador) y la empieza de nuevo. */
    fun reset(winner: Int?) {
        val w = when (winner) {
            null -> ""
            -1 -> "Empate"
            else -> squares.getOrNull(winner)?.label.orEmpty()
        }
        history.add(0, LifeHist(System.currentTimeMillis(), p.name, w, squares.joinToString(" · ") { "${it.label} ${it.value}" }))
        while (history.size > 200) history.removeAt(history.size - 1)
        for (i in squares.indices) squares[i] = squares[i].copy(value = squares[i].start, poison = 0, cmd = squares[i].cmd.map { 0 })
        clearExtras()
        save()
    }

    fun clearHistory() { history.clear(); save() }
}

// ===================================================================== Pantalla

/** Gira el contenido 90/180/270° ocupando el hueco correcto (para que cada jugador lo lea desde su lado). */
private fun Modifier.rotated(deg: Int): Modifier = when (deg % 360) {
    0 -> this
    180 -> this.graphicsLayer { rotationZ = 180f }
    else -> this.layout { m, c ->
        val pl = m.measure(Constraints(c.minHeight, c.maxHeight, c.minWidth, c.maxWidth))
        layout(pl.height, pl.width) {
            pl.placeWithLayer((pl.height - pl.width) / 2, (pl.width - pl.height) / 2) { rotationZ = deg.toFloat() }
        }
    }
}

/** Filas de cuadrados: (índice, giro). */
private fun lifeRows(n: Int): List<List<Pair<Int, Int>>> = when {
    n <= 1 -> listOf(listOf(0 to 0))
    n == 2 -> listOf(listOf(0 to 180), listOf(1 to 0))
    else -> (0 until n step 2).map { k -> if (k + 1 < n) listOf(k to 90, k + 1 to 270) else listOf(k to 0) }
}

private val Ink = Color(0xFF15161A)

/** Toque: [onTap]. Dejando pulsado: [onHold] cada medio segundo hasta soltar. */
private fun Modifier.holdRepeat(key: Any, onTap: () -> Unit, onHold: () -> Unit): Modifier = this.pointerInput(key) {
    coroutineScope {
        awaitEachGesture {
            awaitFirstDown()
            var fired = false
            val job = launch {
                delay(500)
                while (true) { fired = true; onHold(); delay(500) }
            }
            waitForUpOrCancellation()
            job.cancel()
            if (!fired) onTap()
        }
    }
}

@Composable
fun LifeScreen(vm: AppViewModel) {
    val view = LocalView.current
    val ctx = LocalContext.current
    DisposableEffect(LifeStore.keepOn) {
        view.keepScreenOn = LifeStore.keepOn
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(LifeStore.hideBars) {
        val win = (ctx as? android.app.Activity)?.window
        val ctl = win?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView) }
        if (LifeStore.hideBars && ctl != null) {
            ctl.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onDispose { ctl?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(LifeStore.landscape) {
        val act = ctx as? android.app.Activity
        act?.requestedOrientation = if (LifeStore.landscape) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose {
            if (act != null && !act.isChangingConfigurations) act.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
    var dialog by remember { mutableStateOf("") }
    var editing by remember { mutableIntStateOf(-1) }
    // Naruto Mythos: el móvil va a un lado y los dos jugadores lo ven desde el mismo sitio
    // Naruto Mythos: los cuatro girados hacia el mismo lado. Con el móvil de lado en la mesa,
    // arriba quedan los puntos (J1 y J2) y abajo el chakra.
    val rows = if (LifeStore.preset == "naruto" && LifeStore.squares.size == 4)
        listOf(listOf(2 to 90, 0 to 90), listOf(3 to 90, 1 to 90)) else lifeRows(LifeStore.squares.size)
    val toolbarAt = if (rows.size <= 1) -1 else rows.size / 2
    Column(Modifier.fillMaxSize().background(Color.Black).padding(4.dp)) {
        rows.forEachIndexed { ri, row ->
            if (ri == toolbarAt) {
                if (LifeStore.preset == "naruto") NarutoBar { dialog = "clock" }
                LifeToolbar(vm) { dialog = it }
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                row.forEach { (i, rot) ->
                    Box(Modifier.weight(1f).fillMaxHeight().padding(3.dp).rotated(rot)) { SquarePanel(i) { editing = i } }
                }
            }
        }
        if (toolbarAt < 0) LifeToolbar(vm) { dialog = it }
    }
    if (editing >= 0) EditSquareDialog(editing) { editing = -1 }
    when (dialog) {
        "reset" -> ResetDialog { dialog = "" }
        "hist" -> LifeHistoryDialog { dialog = "" }
        "dice" -> DiceDialog { dialog = "" }
        "mana" -> ManaDialog { dialog = "" }
        "settings" -> LifeSettingsDialog { dialog = "" }
        "clock" -> ClockDialog { dialog = "" }
    }
    LifeStore.lastResult?.let { msg ->
        LaunchedEffect(msg) { delay(8000); if (LifeStore.lastResult == msg) LifeStore.lastResult = null }
        AlertDialog(
            onDismissRequest = { LifeStore.lastResult = null },
            title = { Text("Fin de la partida") },
            text = { Text(msg + "\n\nEl crono vuelve a empezar: tócalo cuando arranque la siguiente.") },
            confirmButton = { TextButton(onClick = { LifeStore.lastResult = null }) { Text("Vale") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolBtn(text: String, caption: String, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(20.dp)).border(1.5.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(20.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) { Text(text, color = Color.White, fontSize = 16.sp, maxLines = 1) }
        Text(caption, color = Color.White.copy(alpha = 0.75f), fontSize = 10.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun LifeToolbar(vm: AppViewModel, open: (String) -> Unit) {
    val p = LifeStore.p
    Row(
        Modifier.fillMaxWidth().height(62.dp), horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ToolBtn("↻", "Reiniciar") { open("reset") }
        if (p.key == "naruto") ToolBtn("⚡ J${LifeStore.edge + 1}", "Pasar Edge") { LifeStore.toggleEdge() }
        ToolBtn("🕑", "Historial") { open("hist") }
        if (p.magic) ToolBtn("💧", "Maná") { open("mana") }
        ToolBtn("🎲", "Dados") { open("dice") }
        ToolBtn("🔍", "Ver carta") { vm.selectTab(Tab.SCAN); vm.rulesScan = true }
        ToolBtn("⚙", "Ajustes") { open("settings") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SquarePanel(i: Int, onEdit: () -> Unit) {
    val sq = LifeStore.squares.getOrNull(i) ?: return
    val p = LifeStore.p
    val haptic = LocalHapticFeedback.current
    var recent by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) { if (tick > 0) { delay(1500); recent = 0 } }
    fun bump(d: Int) {
        LifeStore.change(i, d); recent += d; tick++
        if (LifeStore.vibrate) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val won = sq.goal > 0 && sq.value >= sq.goal
    val dead = p.magic && (sq.value <= 0 || sq.poison >= 10 || sq.cmd.any { it >= 21 })
    val hasEdge = p.key == "naruto" && !sq.perRound && LifeStore.edge == i
    BoxWithConstraints(
        Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(Color(sq.color))
            .then(
                if (hasEdge) Modifier.border(6.dp, EDGE_COLOR, RoundedCornerShape(22.dp))
                else if (won) Modifier.border(4.dp, Color(0xFF2E7D32), RoundedCornerShape(22.dp)) else Modifier
            ),
    ) {
        // Hueco libre para el número: se descuenta el nombre (arriba) y los contadores de Magic (abajo)
        val topPad = 48.dp
        val bottomPad = if (p.magic) 64.dp else 8.dp
        val extra = if (dead || sq.goal > 0 || hasEdge) 40.dp else 0.dp
        val free = (maxHeight - topPad - bottomPad - extra - 24.dp) * 0.92f
        val big = with(LocalDensity.current) { minOf(maxWidth * 0.32f, free).coerceAtLeast(24.dp).toSp() }
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier.weight(1f).fillMaxHeight().holdRepeat(i, onTap = { bump(-1) }, onHold = { bump(-5) }),
                contentAlignment = Alignment.CenterStart,
            ) { Text("−", fontSize = 40.sp, color = Ink, modifier = Modifier.padding(start = 18.dp)) }
            Box(
                Modifier.weight(1f).fillMaxHeight().holdRepeat(i, onTap = { bump(1) }, onHold = { bump(5) }),
                contentAlignment = Alignment.CenterEnd,
            ) { Text("+", fontSize = 40.sp, color = Ink, modifier = Modifier.padding(end = 18.dp)) }
        }
        // Adorno del juego en la esquina (solo decorativo, no se puede tocar)
        DecoIcon(p.key, i, sq.perRound, Modifier.align(Alignment.TopStart).padding(10.dp).size(28.dp))
        // Eliminado (vida 0, 10 de veneno o 21 de comandante): el cuadrado se apaga, pero se puede seguir corrigiendo
        if (dead) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)))
        // Nombre (tocar para personalizar)
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = 10.dp).clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.55f)).clickable(onClick = onEdit).padding(horizontal = 12.dp, vertical = 5.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sq.label, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // Naruto: partidas ganadas en el mejor de 3, al lado del nombre
                if (p.key == "naruto" && !sq.perRound && i in 0..1) {
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Ink.copy(alpha = 0.8f)).padding(horizontal = 8.dp, vertical = 1.dp)) {
                        Text("🏆 ${LifeStore.wins[i]}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Column(
            Modifier.fillMaxSize().padding(top = topPad, bottom = bottomPad),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (recent != 0) (if (recent > 0) "+$recent" else "$recent") else " ",
                color = Ink.copy(alpha = 0.6f), fontSize = 18.sp, fontWeight = FontWeight.Bold,
            )
            Text(
                "${sq.value}", fontSize = big, lineHeight = big, fontWeight = FontWeight.Bold,
                color = if (dead) Color.White.copy(alpha = 0.75f) else Ink,
            )
            if (dead) Text(
                when {
                    sq.poison >= 10 -> "💀 Eliminado por veneno"
                    sq.cmd.any { it >= 21 } -> "💀 Eliminado por comandante"
                    else -> "💀 Eliminado"
                },
                color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            )
            if (sq.goal > 0) Text(if (won) "¡Llega a ${sq.goal}!" else "de ${sq.goal}", color = Ink.copy(alpha = 0.7f), fontSize = 14.sp)
            if (hasEdge) Box(
                Modifier.padding(top = 4.dp).clip(RoundedCornerShape(14.dp)).background(EDGE_COLOR)
                    .clickable { LifeStore.toggleEdge() }.padding(horizontal = 16.dp, vertical = 6.dp),
            ) { Text("⚡ EDGE", color = Color.Black, fontWeight = FontWeight.Black, fontSize = 22.sp) }
        }
        if (p.magic) {
            // -2 = cerrado, -1 = veneno, j = daño del comandante del jugador j
            var open by remember { mutableIntStateOf(-2) }
            var touch by remember { mutableIntStateOf(0) }
            LaunchedEffect(open, touch) { if (open != -2) { delay(4000); open = -2 } }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)) {
                if (open == -2) Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    MiniCell("☠ ${sq.poison}", "Veneno", Color.White.copy(alpha = 0.55f), sq.poison >= 10) { open = -1 }
                    LifeStore.squares.forEachIndexed { j, other ->
                        if (j != i) {
                            val dmg = sq.cmd.getOrElse(j) { 0 }
                            MiniCell("⚔$dmg", "Comandante", Color(other.color), dmg >= 21) { open = j }
                        }
                    }
                } else {
                    val isPoison = open == -1
                    val who = LifeStore.squares.getOrNull(open)
                    val value = if (isPoison) sq.poison else sq.cmd.getOrElse(open) { 0 }
                    fun step(d: Int) {
                        touch++
                        if (isPoison) LifeStore.poison(i, d) else LifeStore.cmd(i, open, d)
                        if (LifeStore.vibrate) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    Row(
                        Modifier.clip(RoundedCornerShape(14.dp))
                            .background(if (isPoison) Color.White.copy(alpha = 0.85f) else Color(who?.color ?: 0xFFFFFFFF.toInt()))
                            .border(1.5.dp, Ink.copy(alpha = 0.5f), RoundedCornerShape(14.dp)).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StepBtn("−") { step(-1) }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 6.dp)) {
                            Text(
                                if (isPoison) "☠ Veneno" else "⚔ ${who?.label.orEmpty()}",
                                color = Ink, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 90.dp),
                            )
                            Text(
                                "$value", fontSize = 24.sp, fontWeight = FontWeight.Bold,
                                color = if ((isPoison && value >= 10) || (!isPoison && value >= 21)) Color(0xFFB71C1C) else Ink,
                            )
                        }
                        StepBtn("+") { step(1) }
                        Text("✕", color = Ink, fontSize = 16.sp, modifier = Modifier.clickable { open = -2 }.padding(8.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MiniCell(text: String, caption: String, bg: Color, alert: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(8.dp)).background(bg).border(1.dp, Ink.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = if (alert) Color(0xFFB71C1C) else Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(caption, color = Ink.copy(alpha = 0.7f), fontSize = 8.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun StepBtn(text: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Ink.copy(alpha = 0.12f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold) }
}

// ===================================================================== Diálogos

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditSquareDialog(i: Int, onDismiss: () -> Unit) {
    val sq = LifeStore.squares.getOrNull(i) ?: run { onDismiss(); return }
    var label by remember { mutableStateOf(sq.label) }
    var start by remember { mutableStateOf(sq.start.toString()) }
    var goal by remember { mutableStateOf(if (sq.goal > 0) sq.goal.toString() else "") }
    var color by remember { mutableIntStateOf(sq.color) }
    var applyNow by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Personalizar cuadrado") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(label, { label = it }, label = { Text("Nombre") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        start, { start = it.filter { c -> c.isDigit() || c == '-' } }, label = { Text("Valor inicial") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        goal, { goal = it.filter { c -> c.isDigit() } }, label = { Text("Meta") }, singleLine = true,
                        placeholder = { Text("sin meta") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(applyNow, { applyNow = it })
                    Spacer(Modifier.width(8.dp))
                    Text("Poner ya el valor inicial", style = MaterialTheme.typography.bodySmall)
                }
                Pad(6)
                Text("Color", color = Muted, style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LIFE_COLORS.forEach { c ->
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(Color(c))
                                .border(if (c == color) 3.dp else 0.dp, Color.White, CircleShape).clickable { color = c },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val s = start.toIntOrNull() ?: sq.start
                LifeStore.edit(i, sq.copy(
                    label = label.trim().ifBlank { sq.label }, start = s, goal = goal.toIntOrNull() ?: 0, color = color,
                    value = if (applyNow) s else sq.value,
                ))
                onDismiss()
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ResetDialog(onDismiss: () -> Unit) {
    var winner by remember { mutableStateOf<Int?>(null) }
    val p = LifeStore.p
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reiniciar partida") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Toca al ganador (opcional)", color = Muted)
                Pad(6)
                // En Naruto los cuadrados de chakra no son jugadores
                val players = LifeStore.squares.withIndex().filter { !(p.key == "naruto" && it.value.perRound) }
                players.forEach { (i, s) ->
                    val sel = winner == i
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (sel) Accent.color.copy(alpha = 0.35f) else Panel2).clickable { winner = if (sel) null else i }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(s.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${s.value}", fontWeight = FontWeight.Bold)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (winner == -1) Accent.color.copy(alpha = 0.35f) else Panel2)
                        .clickable { winner = if (winner == -1) null else -1 }.padding(10.dp),
                    horizontalArrangement = Arrangement.Center,
                ) { Text("🤝 Empate") }
                Pad(6)
                Text("Todos los cuadrados vuelven a su valor inicial y la partida se guarda en el historial.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { LifeStore.reset(winner); onDismiss() }) { Text("Reiniciar", color = Down) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun LifeHistoryDialog(onDismiss: () -> Unit) {
    val fmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Historial de partidas") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (LifeStore.history.isEmpty()) Text("Todavía no hay partidas. Se guardan al pulsar ↻ Reiniciar.", color = Muted)
                LifeStore.history.forEach { h ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text("${fmt.format(Date(h.time))} · ${h.game}", color = Muted, style = MaterialTheme.typography.labelSmall)
                        Text(
                            when (h.winner) { "" -> "Sin ganador"; "Empate" -> "🤝 Empate"; else -> "🏆 ${h.winner}" },
                            fontWeight = FontWeight.Bold,
                        )
                        Text(h.result, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        dismissButton = {
            TextButton(enabled = LifeStore.history.isNotEmpty(), onClick = { LifeStore.clearHistory() }) { Text("Borrar") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiceDialog(onDismiss: () -> Unit) {
    var result by remember { mutableStateOf("Elige qué tirar") }
    var custom by remember { mutableStateOf("100") }
    var n by remember { mutableIntStateOf(0) }
    var rolling by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val haptic = LocalHapticFeedback.current
    /** Animación de unos 3 s: los valores pasan rápido y cada vez más despacio hasta pararse en el resultado. */
    fun spin(frame: () -> String, final: String) {
        n++
        job?.cancel()
        job = scope.launch {
            rolling = true
            var wait = 25.0
            var total = 0.0
            while (total < 2700) {
                result = frame()
                if (LifeStore.vibrate) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                delay(wait.toLong()); total += wait
                wait *= 1.16
            }
            result = final
            rolling = false
            if (LifeStore.vibrate) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    fun roll(sides: Int) {
        spin({ "d$sides → ${Random.nextInt(1, sides + 1)}" }, "d$sides → ${Random.nextInt(1, sides + 1)}")
    }
    val players = LifeStore.squares.withIndex().filter { !(LifeStore.preset == "naruto" && it.value.perRound) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dados y otros") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel2).padding(18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        result, fontSize = if (rolling) 24.sp else 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        color = if (rolling) Muted else MaterialTheme.colorScheme.primary,
                    )
                }
                Pad(10)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        spin({ if (Random.nextBoolean()) "🪙 Cara" else "🪙 Cruz" }, if (Random.nextBoolean()) "🪙 Cara" else "🪙 Cruz")
                    }) { Text("Moneda") }
                    listOf(4, 6, 8, 10, 12, 20).forEach { s -> OutlinedButton(onClick = { roll(s) }) { Text("d$s") } }
                    OutlinedButton(onClick = {
                        val name = { "🎯 " + (players.randomOrNull()?.value?.label ?: "—") }
                        spin(name, name())
                    }) { Text("Jugador al azar") }
                }
                Pad(8)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        custom, { custom = it.filter { c -> c.isDigit() }.take(4) }, label = { Text("Caras") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(110.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { custom.toIntOrNull()?.takeIf { it >= 2 }?.let { roll(it) } }) { Text("Tirar") }
                }
                if (n > 0) Text("Tiradas: $n", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun ManaDialog(onDismiss: () -> Unit) {
    val names = listOf("Blanco", "Azul", "Negro", "Rojo", "Verde", "Incoloro", "Tormenta")
    val colors = listOf(0xFFF2E6B8, 0xFF4FA3E0, 0xFF6E6470, 0xFFE5533D, 0xFF4CB963, 0xFFB9B9C2, 0xFFE0B23A).map { Color(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Contador de maná") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                names.forEachIndexed { k, name ->
                    if (k == 6) { Pad(6); Text("Contador de tormenta", color = Muted, style = MaterialTheme.typography.labelMedium) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(28.dp).clip(CircleShape).background(colors[k]))
                        Text(name, Modifier.weight(1f).padding(start = 10.dp))
                        TextButton(onClick = { LifeStore.mana[k] = maxOf(0, LifeStore.mana[k] - 1); LifeStore.save() }) { Text("−", fontSize = 22.sp) }
                        Text("${LifeStore.mana[k]}", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp), textAlign = TextAlign.Center)
                        TextButton(onClick = { LifeStore.mana[k] = LifeStore.mana[k] + 1; LifeStore.save() }) { Text("+", fontSize = 22.sp) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        dismissButton = {
            TextButton(onClick = { for (k in LifeStore.mana.indices) LifeStore.mana[k] = 0; LifeStore.save() }) { Text("Limpiar", color = Down) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LifeSettingsDialog(onDismiss: () -> Unit) {
    val p = LifeStore.p
    @Composable
    fun chip(text: String, sel: Boolean, onClick: () -> Unit) = FilterChip(
        selected = sel, onClick = onClick, label = { Text(text, maxLines = 1) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Accent.color, selectedLabelColor = Color.Black),
    )
    @Composable
    fun toggle(text: String, v: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        Switch(v, { set(it); LifeStore.save() })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajustes de la partida") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Juego", fontWeight = FontWeight.Bold, color = Accent.color)
                Text("Cambiarlo empieza una partida nueva.", color = Muted, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LIFE_PRESETS.forEach { pr -> chip(pr.name, pr.key == p.key) { if (pr.key != p.key) LifeStore.choosePreset(pr.key) } }
                }
                if (p.counts.first != p.counts.last) {
                    Pad(8)
                    Text(if (p.key == "libre") "Cuadrados" else "Jugadores", fontWeight = FontWeight.Bold, color = Accent.color)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        p.counts.forEach { c -> chip("$c", LifeStore.squares.size == c) { LifeStore.setCount(c) } }
                    }
                }
                if (p.magic) {
                    Pad(8)
                    Text("Vida inicial", fontWeight = FontWeight.Bold, color = Accent.color)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(20, 25, 30, 40, 60).forEach { v ->
                            chip("$v", LifeStore.squares.all { it.start == v }) { LifeStore.setStartAll(v) }
                        }
                    }
                    Pad(4)
                    toggle("El daño de comandante también quita vida", LifeStore.cmdLoss) { LifeStore.cmdLoss = it }
                }
                Pad(8)
                Text("Dispositivo", fontWeight = FontWeight.Bold, color = Accent.color)
                toggle("Mantener la pantalla encendida", LifeStore.keepOn) { LifeStore.keepOn = it }
                toggle("Vibrar al tocar", LifeStore.vibrate) { LifeStore.vibrate = it }
                toggle("Ocultar barras del sistema", LifeStore.hideBars) { LifeStore.hideBars = it }
                toggle("Pantalla en horizontal (móvil de lado en la mesa)", LifeStore.landscape) { LifeStore.landscape = it }
                Pad(8)
                Text(
                    "Toca el nombre de un cuadrado para cambiar su nombre, color, valor inicial o meta. " +
                        "Toca la mitad izquierda para restar 1 y la derecha para sumar 1; dejando pulsado va de 5 en 5 hasta soltar.",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } },
    )
}


// ------------------------------------------------------------------ Adornos de las esquinas
// Dibujos propios y sencillos (no son símbolos oficiales de los juegos)

@Composable
private fun DecoIcon(preset: String, i: Int, perRound: Boolean, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier.alpha(0.55f)) {
        val w = size.width
        val c = androidx.compose.ui.geometry.Offset(w / 2, w / 2)
        fun disc(col: Color) = drawCircle(col, w / 2, c)
        val ink = Color(0xFF1B1B1B)
        when (preset) {
            "commander", "magic" -> when (i % 5) {
                0 -> { disc(Color(0xFFF8F1D6)); drawSun(c, w, ink) }            // blanco: sol
                1 -> { disc(Color(0xFF9BCDEB)); drawDrop(c, w, ink) }           // azul: gota
                2 -> { disc(Color(0xFFBDB3AE)); drawMoon(c, w, ink) }           // negro: luna
                3 -> { disc(Color(0xFFF0A07E)); drawFlame(c, w, ink) }          // rojo: llama
                else -> { disc(Color(0xFF9FCB98)); drawLeaf(c, w, ink) }        // verde: hoja
            }
            "naruto" -> if (perRound) { disc(Color(0xFF8EC9F2)); drawDrop(c, w, Color(0xFF0D47A1)) }  // chakra
                else drawSpiral(c, w, ink)                                                           // remolino
            "lorcana" -> drawHexDrop(c, w, ink)
            "riftbound" -> drawRune(c, w, ink)
            else -> drawStar(c, w, ink)
        }
    }
}

private typealias DS = androidx.compose.ui.graphics.drawscope.DrawScope
private fun stroke(w: Float) = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.08f, cap = androidx.compose.ui.graphics.StrokeCap.Round)

private fun DS.drawSun(c: androidx.compose.ui.geometry.Offset, w: Float, col: Color) {
    drawCircle(col, w * 0.14f, c)
    for (k in 0 until 8) {
        val a = Math.toRadians(k * 45.0)
        val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
        drawLine(col, androidx.compose.ui.geometry.Offset(c.x + dx * w * 0.22f, c.y + dy * w * 0.22f), androidx.compose.ui.geometry.Offset(c.x + dx * w * 0.34f, c.y + dy * w * 0.34f), w * 0.07f,
            androidx.compose.ui.graphics.StrokeCap.Round)
    }
}
private fun DS.drawDrop(c: androidx.compose.ui.geometry.Offset, w: Float, col: Color) {
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(c.x, c.y - w * 0.32f)
        cubicTo(c.x + w * 0.05f, c.y - w * 0.12f, c.x + w * 0.24f, c.y, c.x + w * 0.22f, c.y + w * 0.12f)
        cubicTo(c.x + w * 0.2f, c.y + w * 0.36f, c.x - w * 0.2f, c.y + w * 0.36f, c.x - w * 0.22f, c.y + w * 0.12f)
        cubicTo(c.x - w * 0.24f, c.y, c.x - w * 0.05f, c.y - w * 0.12f, c.x, c.y - w * 0.32f)
        close()
    }
    drawPath(path, col)
}
private fun DS.drawMoon(c: androidx.compose.ui.geometry.Offset, w: Float, col: Color) {
    val outer = androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, w * 0.27f)) }
    val inner = androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset(c.x + w * 0.12f, c.y - w * 0.08f), w * 0.23f)) }
    drawPath(androidx.compose.ui.graphics.Path.combine(androidx.compose.ui.graphics.PathOperation.Difference, outer, inner), col)
}
private fun DS.drawFlame(c: androidx.compose.ui.geometry.Offset, w: Float, col: Color) {
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(c.x, c.y + w * 0.32f)
        cubicTo(c.x - w * 0.3f, c.y + w * 0.3f, c.x - w * 0.24f, c.y - w * 0.05f, c.x - w * 0.06f, c.y - w * 0.34f)
        cubicTo(c.x - w * 0.02f, c.y - w * 0.12f, c.x + w * 0.1f, c.y - w * 0.14f, c.x + w * 0.1f, c.y - w * 0.24f)
        cubicTo(c.x + w * 0.3f, c.y - w * 0.04f, c.x + w * 0.28f, c.y + w * 0.3f, c.x, c.y + w * 0.32f)
        close()
    }
    drawPath(path, col)
}
private fun DS.drawLeaf(c: androidx.compose.ui.geometry.Offset, w: Float, col: Color) {
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(c.x - w * 0.26f, c.y + w * 0.26f)
        cubicTo(c.x - w * 0.3f, c.y - w * 0.2f, c.x + w * 0.1f, c.y - w * 0.3f, c.x + w * 0.28f, c.y - w * 0.28f)
        cubicTo(c.x + w * 0.3f, c.y - w * 0.1f, c.x + w * 0.2f, c.y + w * 0.3f, c.x - w * 0.26f, c.y + w * 0.26f)
        close()
    }
    drawPath(path, col)
    drawLine(Color.White.copy(alpha = 0.7f), androidx.compose.ui.geometry.Offset(c.x - w * 0.2f, c.y + w * 0.2f), androidx.compose.ui.geometry.Offset(c.x + w * 0.18f, c.y - w * 0.18f), w * 0.04f)
}
private fun DS.drawSpiral(c: androidx.compose.ui.geometry.Offset, w: Float, col: Color) {
    val path = androidx.compose.ui.graphics.Path()
    var first = true
    var t = 0.0
    while (t < 3.2 * Math.PI * 2 / 2) {
        val r = w * 0.04f + w * 0.07f * t.toFloat() / 2f
        val x = c.x + r * Math.cos(t).toFloat(); val y = c.y + r * Math.sin(t).toFloat()
        if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
        t += 0.15
    }
    drawPath(path, col, style = stroke(w))
    drawCircle(col, w * 0.45f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.05f))
}
private fun DS.drawHexDrop(c: androidx.compose.ui.geometry.Offset, w: Float, col: Color) {
    val path = androidx.compose.ui.graphics.Path()
    for (k in 0 until 6) {
        val a = Math.toRadians(k * 60.0 - 90)
        val x = c.x + w * 0.42f * Math.cos(a).toFloat(); val y = c.y + w * 0.42f * Math.sin(a).toFloat()
        if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, col, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.07f))
    scale(0.7f, c) { drawDrop(c, w, col) }
}
private fun DS.drawRune(c: androidx.compose.ui.geometry.Offset, w: Float, col: Color) {
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(c.x, c.y - w * 0.44f); lineTo(c.x + w * 0.3f, c.y); lineTo(c.x, c.y + w * 0.44f); lineTo(c.x - w * 0.3f, c.y); close()
    }
    drawPath(path, col, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.07f))
    drawLine(col, androidx.compose.ui.geometry.Offset(c.x, c.y - w * 0.22f), androidx.compose.ui.geometry.Offset(c.x, c.y + w * 0.22f), w * 0.07f)
    drawLine(col, androidx.compose.ui.geometry.Offset(c.x - w * 0.12f, c.y), androidx.compose.ui.geometry.Offset(c.x + w * 0.12f, c.y), w * 0.07f)
}
private fun DS.drawStar(c: androidx.compose.ui.geometry.Offset, w: Float, col: Color) {
    val path = androidx.compose.ui.graphics.Path()
    for (k in 0 until 10) {
        val r = if (k % 2 == 0) w * 0.44f else w * 0.18f
        val a = Math.toRadians(k * 36.0 - 90)
        val x = c.x + r * Math.cos(a).toFloat(); val y = c.y + r * Math.sin(a).toFloat()
        if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close(); drawPath(path, col)
}


// ------------------------------------------------------------------ Naruto Mythos: crono, pasar y mejor de 3

private fun clockText(ms: Long): String {
    val t = kotlin.math.abs(ms) / 1000
    val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
    return (if (h > 0) "$h:" + "%02d".format(m) else "%02d".format(m)) + ":" + "%02d".format(sec)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NarutoBar(openClock: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(LifeStore.clockOn) {
        now = System.currentTimeMillis()
        while (LifeStore.clockOn) { delay(250); now = System.currentTimeMillis() }
    }
    val haptic = LocalHapticFeedback.current
    val elapsed = LifeStore.clockMs(now)
    val countDown = LifeStore.clockMin > 0
    val left = LifeStore.clockMin * 60_000L - elapsed
    val over = countDown && left <= 0
    LaunchedEffect(over) { if (over && LifeStore.vibrate) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    Row(
        Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PassBtn(0, Modifier.weight(1f))
        Column(
            Modifier.weight(1.3f).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                .background(if (over) Color(0xFFB71C1C) else Color.White.copy(alpha = 0.12f))
                .combinedClickable(onClick = { LifeStore.toggleClock() }, onLongClick = openClock),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text(
                (if (LifeStore.clockOn) "⏱ " else "⏸ ") + (if (!countDown) clockText(elapsed) else if (over) "+" + clockText(left) else clockText(left)),
                color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            )
            Text(
                "Misión ${LifeStore.round}/${LifeStore.MISSIONS} · Bo3 ${LifeStore.wins[0]}–${LifeStore.wins[1]}",
                color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp, maxLines = 1,
            )
        }
        PassBtn(1, Modifier.weight(1f))
    }
}

@Composable
private fun PassBtn(pl: Int, modifier: Modifier) {
    val on = LifeStore.passed[pl]
    val col = Color(NARUTO_PTS[pl])
    Box(
        modifier.fillMaxHeight().clip(RoundedCornerShape(14.dp))
            .background(if (on) col else Color.Transparent)
            .border(2.dp, col, RoundedCornerShape(14.dp))
            .clickable { LifeStore.pass(pl) },
        contentAlignment = Alignment.Center,
    ) {
        val last = LifeStore.round >= LifeStore.MISSIONS
        Text(
            if (last) (if (on) "✓ J${pl + 1} terminó" else "J${pl + 1} · Terminar") else (if (on) "✓ J${pl + 1} pasa" else "J${pl + 1} · Pasar"),
            color = if (on) Ink else Color.White,
            fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClockDialog(onDismiss: () -> Unit) {
    var minutes by remember { mutableStateOf(LifeStore.clockMin.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cronómetro") },
        text = {
            Column {
                Text("Toca el reloj para ponerlo en marcha o pararlo. El tiempo es para todo el mejor de 3.", style = MaterialTheme.typography.bodySmall)
                Pad(8)
                OutlinedTextField(
                    minutes, { minutes = it.filter { c -> c.isDigit() }.take(3) }, singleLine = true,
                    label = { Text("Minutos (0 = contar hacia arriba)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                Pad(6)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30, 40, 45, 50, 60).forEach { m -> OutlinedButton(onClick = { minutes = m.toString() }) { Text("$m") } }
                }
                Pad(6)
                TextButton(onClick = { LifeStore.resetClock() }) { Text("Poner el crono a cero", color = Down) }
                TextButton(onClick = { LifeStore.newMatch(); onDismiss() }) { Text("Nuevo mejor de 3 (marcador y crono a cero)", color = Down) }
            }
        },
        confirmButton = { TextButton(onClick = { LifeStore.changeClockMin(minutes.toIntOrNull() ?: 0); onDismiss() }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun GameEndDialog() {
    val res = LifeStore.gameEnd ?: return
    val a = LifeStore.squares.getOrNull(0)?.value ?: 0
    val b = LifeStore.squares.getOrNull(1)?.value ?: 0
    var winner by remember(res) { mutableIntStateOf(res) }
    val w0 = LifeStore.wins[0] + if (winner == 0) 1 else 0
    val w1 = LifeStore.wins[1] + if (winner == 1) 1 else 0
    val matchOver = w0 >= 2 || w1 >= 2
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Fin de la partida") },
        text = {
            Column {
                Text("Han pasado los dos en la última misión.  J1 $a  ·  J2 $b", style = MaterialTheme.typography.bodyMedium)
                Pad(8)
                Text("Ganador (puedes cambiarlo):", color = Muted, style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "J1", 1 to "J2", -1 to "Empate").forEach { (k, t) ->
                        val sel = winner == k
                        Box(
                            Modifier.clip(RoundedCornerShape(12.dp)).background(if (sel) Accent.color.copy(alpha = 0.4f) else Panel2)
                                .clickable { winner = k }.padding(horizontal = 14.dp, vertical = 8.dp),
                        ) { Text(t, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal) }
                    }
                }
                Pad(8)
                Text("Mejor de 3: $w0 – $w1", fontWeight = FontWeight.Bold)
                if (matchOver) Text("🏆 ${if (w0 >= 2) "J1" else "J2"} gana el mejor de 3", color = Up, fontWeight = FontWeight.Bold)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                LifeStore.nextGame(winner)
                if (matchOver) LifeStore.newMatch()
            }) { Text(if (matchOver) "Guardar y nuevo mejor de 3" else "Siguiente partida") }
        },
        dismissButton = { TextButton(onClick = { LifeStore.gameEnd = null }) { Text("Volver (corregir)") } },
    )
}
