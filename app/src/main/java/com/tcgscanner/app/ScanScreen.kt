package com.tcgscanner.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

sealed class ScanStatus {
    data object Searching : ScanStatus()
    data class Looking(val query: ScanQuery) : ScanStatus()
    data class Found(val query: ScanQuery, val cards: List<Card>, val added: Boolean) : ScanStatus()
    data class NotFound(val query: ScanQuery) : ScanStatus()
}

class ScanTracker {
    var pendingKey = ""
    var pendingFoil = false
    var pendingCount = 0
    var ignoreKey = ""
    var ignoreUntil = 0L
    /** Carta recién añadida: no se vuelve a leer hasta que salga de la cámara (o aparezca otra). */
    var mustLeave = ""
    var mustLeaveQ: ScanQuery? = null
    /** La carta ya añadida: sirve para reconocerla aunque el OCR la lea por nombre en vez de por código. */
    var mustLeaveCard: Card? = null
    /** Última carta añadida o descartada y cuándo: si vuelve a salir enseguida sin haberse retirado, es la misma. */
    var lastCard: Card? = null
    var lastAt = 0L
    var absentFrames = 0
    /** Lecturas seguidas de una carta distinta mientras la anterior debe salir. */
    var otherKey = ""
    var otherCount = 0
}

/**
 * ¿Es la misma carta aunque el OCR la haya leído algo distinto al moverse el móvil?
 * Mismo número con la misma edición o el mismo idioma (un fallo de OCR no cambia las dos cosas a la vez).
 */
fun sameCard(a: ScanQuery, b: ScanQuery): Boolean {
    if (a.key == b.key) return true
    if (a.game != b.game) return false
    if (a is ScanQuery.ByCode && b is ScanQuery.ByCode) {
        if (a.code == b.code) return true
        return a.number.isNotBlank() && a.number.trimStart('0').lowercase() == b.number.trimStart('0').lowercase() && (a.set == b.set || a.lang == b.lang)
    }
    return false
}

/** ¿Lo leído corresponde a esta carta ya guardada? (por número o por nombre) */
fun matchesCard(q: ScanQuery, c: Card): Boolean {
    if (q.game != c.game) return false
    return when (q) {
        is ScanQuery.ByCode -> {
            val n = c.number.lowercase()
            (q.code.isNotBlank() && q.code.lowercase() == n) ||
                (q.number.isNotBlank() && q.number.lowercase().trimStart('0') == n.trimStart('0') &&
                    (q.set.equals(c.setCode, true) || q.set.isBlank()))
        }
        is ScanQuery.ByName -> {
            val n = q.name.trim().lowercase()
            n.isNotEmpty() && (n == c.name.lowercase() || n == c.oracleName.lowercase() || n == c.cmName.lowercase())
        }
    }
}

/** Pasa fotogramas de la cámara al OCR de ML Kit, como mucho ~3 por segundo. */
class CardTextAnalyzer(
    private val shouldRun: () -> Boolean,
    private val onLines: (List<OcrLine>) -> Unit,
) : ImageAnalysis.Analyzer {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var last = 0L
    @Volatile private var busy = false

    override fun analyze(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (busy || !shouldRun() || now - last < 300) {
            image.close(); return
        }
        last = now
        busy = true
        val rotation = image.imageInfo.rotationDegrees
        val bitmap = try {
            image.toBitmap()
        } catch (e: Exception) {
            null
        } finally {
            image.close()
        }
        if (bitmap == null) {
            busy = false; return
        }
        recognizer.process(InputImage.fromBitmap(bitmap, rotation))
            .addOnSuccessListener { text ->
                val lines = text.textBlocks.flatMap { it.lines }.map {
                    OcrLine(it.text, it.boundingBox?.top ?: 0, it.boundingBox?.bottom ?: 0)
                }
                onLines(lines)
            }
            .addOnCompleteListener { busy = false }
    }

    fun close() = recognizer.close()
}

@Composable
fun ScanScreen(vm: AppViewModel) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(Manifest.permission.CAMERA) }

    if (!hasPermission) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("La app necesita la cámara para escanear cartas.")
            Spacer(Modifier.height(12.dp))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("Dar permiso") }
        }
        return
    }
    Scanner(vm)
}

@Composable
private fun Scanner(vm: AppViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var status by remember { mutableStateOf<ScanStatus>(ScanStatus.Searching) }
    var torch by remember { mutableStateOf(false) }
    var saveDialog by remember { mutableStateOf(false) }
    var justAdded by remember { mutableStateOf<String?>(null) }
    var skipped by remember { mutableStateOf(false) }

    // Estabilidad: la misma lectura en 2 fotogramas seguidos antes de buscarla
    val tracker = remember { ScanTracker() }

    val game by rememberUpdatedState(vm.game)
    val autoAdd by rememberUpdatedState(vm.autoAdd)
    val currentStatus by rememberUpdatedState(status)
    val paused by rememberUpdatedState(saveDialog)

    LaunchedEffect(vm.game) { status = ScanStatus.Searching; tracker.pendingKey = "" }

    /** Tras añadir o descartar: volver a la cámara; esa carta no cuenta hasta que se retire. */
    fun resumeAfter(q: ScanQuery, added: String?, card: Card? = null) {
        tracker.mustLeave = q.key
        tracker.mustLeaveQ = q
        tracker.mustLeaveCard = card
        tracker.lastCard = card
        tracker.lastAt = SystemClock.elapsedRealtime()
        tracker.absentFrames = 0
        tracker.otherKey = ""
        tracker.otherCount = 0
        tracker.ignoreKey = ""
        tracker.pendingKey = ""
        tracker.pendingCount = 0
        justAdded = added
        skipped = added == null
        status = ScanStatus.Searching
    }

    /** Toque en el centro: volver a leer la carta que sigue delante (p. ej. en un card slider). */
    fun retry() {
        if (status is ScanStatus.Found || status is ScanStatus.Looking) return
        tracker.lastCard = null
        tracker.mustLeave = ""
        tracker.mustLeaveQ = null
        tracker.absentFrames = 0
        tracker.otherCount = 0
        tracker.ignoreKey = ""
        tracker.ignoreUntil = 0L
        tracker.pendingKey = ""
        tracker.pendingCount = 0
        justAdded = null
        skipped = false
        status = ScanStatus.Searching
    }

    fun resume(ignore: ScanQuery?, ms: Long) {
        if (ignore != null) {
            tracker.ignoreKey = ignore.key
            tracker.ignoreUntil = SystemClock.elapsedRealtime() + ms
        }
        tracker.pendingKey = ""
        tracker.pendingCount = 0
        status = ScanStatus.Searching
    }

    fun onLines(lines: List<OcrLine>) {
        if (currentStatus !is ScanStatus.Searching || paused) return
        val queries = Parsers.parse(game, lines)
        val found = queries.firstOrNull()
        if (tracker.mustLeave.isNotEmpty()) {
            val prev = tracker.mustLeaveQ
            when {
                // Sigue la misma carta (aunque el OCR la lea un poco distinta por el movimiento): se ignora
                found != null && ((prev != null && sameCard(found, prev)) ||
                    tracker.mustLeaveCard?.let { matchesCard(found, it) } == true) -> { tracker.absentFrames = 0; tracker.otherCount = 0; return }
                found == null -> {
                    // Hace falta que la carta falte unas 2 s seguidas para considerar que la han quitado
                    if (++tracker.absentFrames < 10) return
                    tracker.mustLeave = ""; tracker.mustLeaveQ = null; tracker.mustLeaveCard = null; tracker.lastCard = null; skipped = false; return
                }
                else -> {
                    // Otra carta distinta: tiene que leerse 3 veces seguidas para no saltar por un fallo de OCR
                    tracker.absentFrames = 0
                    if (found.key == tracker.otherKey) tracker.otherCount++ else { tracker.otherKey = found.key; tracker.otherCount = 1 }
                    if (tracker.otherCount < 3) return
                    tracker.mustLeave = ""; tracker.mustLeaveQ = null; justAdded = null; skipped = false
                }
            }
        }
        var q = found ?: return
        val now = SystemClock.elapsedRealtime()
        if (q.key == tracker.ignoreKey && now < tracker.ignoreUntil) return
        val frameFoil = (q as? ScanQuery.ByCode)?.foil == true
        if (q.key == tracker.pendingKey) { tracker.pendingCount++; tracker.pendingFoil = tracker.pendingFoil || frameFoil } else {
            tracker.pendingKey = q.key; tracker.pendingCount = 1; tracker.pendingFoil = frameFoil
        }
        // Basta con que la estrella del foil se lea en una de las lecturas
        if (tracker.pendingFoil && q is ScanQuery.ByCode && !q.foil) q = q.copy(foil = true)
        // Por código bastan 2 lecturas iguales; por nombre (más fácil de confundir con texto cualquiera), 3
        if (tracker.pendingCount < (if (q is ScanQuery.ByName) 3 else 2)) return

        status = ScanStatus.Looking(q)
        scope.launch {
            var cards = emptyList<Card>()
            for (candidate in queries) {
                cards = CardApi.lookup(candidate)
                if (cards.isNotEmpty()) break
            }
            val lc = tracker.lastCard
            if (lc != null && cards.isNotEmpty() && SystemClock.elapsedRealtime() - tracker.lastAt < 20_000 &&
                (matchesCard(q, lc) || cards.any { it.key == lc.key })) {
                // La misma carta que acabas de añadir o descartar (el flash y los reflejos hacen que el OCR la vea "nueva")
                AppLog.i("escaneo", "Ignorada lectura repetida de ${lc.name}")
                tracker.mustLeave = q.key; tracker.mustLeaveQ = q; tracker.mustLeaveCard = lc
                tracker.absentFrames = 0; tracker.otherKey = ""; tracker.otherCount = 0
                tracker.pendingKey = ""; tracker.pendingCount = 0
                status = ScanStatus.Searching
                return@launch
            }
            if (cards.isEmpty()) {
                status = ScanStatus.NotFound(q)
                delay(1200)
                if (status is ScanStatus.NotFound) resume(q, 3000)
            } else if (vm.rulesScan) {
                // Escaneo para leer reglas durante una partida: se abre la ficha y se vuelve a la partida al salir
                vm.selectTab(Tab.LIFE)
                vm.open(Route.CardDetail(cards.first()))
            } else if (autoAdd) {
                val lang = vm.scanLang[game] ?: detectedLanguage(q) ?: vm.lastLanguage(game)
                // Edición fijada en el escáner: se usa esa impresión si existe
                val promoPick = if ((q as? ScanQuery.ByCode)?.promoHint == true && vm.scanSet[game] == null)
                    runCatching { CardApi.versions(cards.first()) }.getOrDefault(emptyList()).firstOrNull { it.key.contains(":cm") } else null
                val pick = if (promoPick != null) promoPick
                    else if (vm.scanSet[game] == null || vm.matchesScanSet(cards.first())) cards.first()
                    else cards.firstOrNull { vm.matchesScanSet(it) }
                        ?: runCatching { CardApi.versions(cards.first()) }.getOrDefault(emptyList()).firstOrNull { vm.matchesScanSet(it) }
                        ?: cards.first()
                val foilNow = vm.scanFoil || (q as? ScanQuery.ByCode)?.foil == true
                vm.addPending(CollectionEntry(pick, 1, foilNow, 0L, "", null, lang, vm.lastCondition()))
                resumeAfter(q, pick.name, pick)
            } else {
                status = ScanStatus.Found(q, cards, added = false)
            }
        }
    }

    val analyzer = remember {
        CardTextAnalyzer(shouldRun = { currentStatus is ScanStatus.Searching && !paused }, onLines = { onLines(it) })
    }
    val executor = remember { Executors.newSingleThreadExecutor() }

    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            setImageAnalysisBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            setImageAnalysisOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            setImageAnalysisResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1920, 1080),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        )
                    )
                    .build()
            )
            setImageAnalysisAnalyzer(executor, analyzer)
        }
    }

    DisposableEffect(lifecycleOwner) {
        controller.bindToLifecycle(lifecycleOwner)
        onDispose {
            controller.unbind()
            analyzer.close()
            executor.shutdown()
        }
    }
    LaunchedEffect(torch) { controller.enableTorch(torch) }

    Column(Modifier.fillMaxSize()) {
        GameSelector(vm.game, vm::selectGame)
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        this.controller = controller
                    }
                },
            )

            // Guía con forma de carta (63 × 88 mm)
            Box(
                Modifier
                    .align(Alignment.Center)
                    .padding(bottom = 90.dp)
                    .fillMaxWidth(0.66f)
                    .aspectRatio(63f / 88f)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { retry() }
                    .border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)), RoundedCornerShape(14.dp))
            )

            // Arriba: opciones para las siguientes cartas (idioma, foil y edición)
            ScanPresets(vm, Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(8.dp))
            if (vm.rulesScan) Row(
                Modifier.align(Alignment.TopCenter).padding(top = 60.dp).clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("🔍 Modo reglas: apunta a la carta para ver su texto", color = Color.White, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { vm.selectTab(Tab.LIFE) }) { Text("Volver") }
            }

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                // Abajo, debajo del recuadro: controles que se usan poco y estado de la base local
                if (status !is ScanStatus.Found || (status as ScanStatus.Found).added) {
                    if (vm.game == Game.MTG) {
                        val txt = when {
                            MtgLocal.busy -> "⬇ " + MtgLocal.status.ifBlank { "Descargando base…" }
                            !MtgLocal.ready -> "Base local no descargada (Inicio ⚙)"
                            MtgLocal.lastMs < 0 -> "⚡ Base local: ${MtgLocal.count} cartas"
                            MtgLocal.lastLocal -> "⚡ Base local · última carta ${MtgLocal.lastMs} ms"
                            else -> "☁ Internet · última carta ${MtgLocal.lastMs} ms"
                        }
                        Pill(Modifier.align(Alignment.CenterHorizontally).height(26.dp)) {
                            Text(txt, color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp))
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Pill(Modifier.height(40.dp)) {
                            Text("Auto", color = Color.White, style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.width(4.dp))
                            Switch(checked = vm.autoAdd, onCheckedChange = vm::changeAutoAdd, modifier = Modifier.scale(0.8f))
                        }
                        Pill(Modifier.height(40.dp)) {
                            Text("Rápida", color = Color.White, style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.width(4.dp))
                            Switch(checked = vm.quickConfirm, onCheckedChange = vm::changeQuickConfirm, modifier = Modifier.scale(0.8f))
                        }
                        Pill(Modifier.height(40.dp).clickable { torch = !torch }) {
                            Text(if (torch) "Flash ON" else "Flash", color = if (torch) Color(0xFFFFD54F) else Color.White,
                                style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 6.dp))
                        }
                    }
                }
                when (val st = status) {
                    is ScanStatus.Found -> if (st.added) {
                        StatusText("✓ ${st.cards.first().name} añadida al lote")
                    } else {
                        ConfirmPanel(
                            vm, st,
                            onConfirm = { entry ->
                                vm.addPending(entry)
                                vm.rememberScanChoice(entry.card.game, entry.language, entry.condition)
                                resumeAfter(st.query, (if (entry.quantity > 1) "${entry.quantity}× " else "") + entry.card.name, entry.card)
                            },
                            onSkip = { resumeAfter(st.query, null, st.cards.firstOrNull()) },
                            onOpen = { c -> vm.open(Route.CardDetail(c)) },
                        )
                    }
                    is ScanStatus.Searching -> {
                        val added = justAdded
                        if (added != null) StatusText("✓ $added añadida. Pon la siguiente carta.")
                        else if (skipped) StatusText("Descartada. Toca el centro para volver a leerla o pon otra carta.")
                        else StatusText(hintFor(vm.game))
                    }
                    is ScanStatus.Looking -> Surface(
                        Modifier.fillMaxWidth().padding(8.dp), shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Buscando «${st.query.label}»…")
                        }
                    }
                    is ScanStatus.NotFound -> StatusText("No se encontró «${st.query.label}». Toca el centro para reintentar.")
                }
                PendingBar(vm, onSave = { saveDialog = true })
            }
        }
    }

    if (saveDialog) SaveScanDialog(vm, onDismiss = { saveDialog = false }) { binder ->
        val n = vm.savePending(binder.id)
        saveDialog = false
        android.widget.Toast.makeText(context, "$n cartas guardadas en «${binder.name}»", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** Idioma que dice la propia carta (solo Magic lo imprime de forma legible). */
private fun detectedLanguage(q: ScanQuery): String? {
    val code = (q as? ScanQuery.ByCode)?.lang ?: return null
    if (q.game != Game.MTG) return null
    return mapOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian",
        "pt" to "Portuguese", "ja" to "Japanese", "ko" to "Korean", "ru" to "Russian",
        "zhs" to "S-Chinese", "zht" to "T-Chinese",
    )[code]
}

private fun hintFor(game: Game) = when (game) {
    Game.MTG -> "Encuadra la carta: se lee el nombre o el código de edición (abajo a la izquierda)"
    Game.ONE_PIECE -> "Enfoca el código de la carta (p. ej. OP01-001), abajo a la derecha. Las DON!! se reconocen por «DON!! CARD»"
    Game.LORCANA -> "Enfoca la línea inferior: 12/204 • EN • 3 (promos: 10/P4 • EN • 13)"
    Game.RIFTBOUND -> "Enfoca el código inferior (p. ej. OGN • 001/298)"
    Game.DBFW -> "Enfoca el código de la carta (p. ej. FB01-001)"
    Game.PALWORLD -> "Enfoca el código de la carta (p. ej. EBP01-001)"
    Game.POKEMON -> "Enfoca abajo a la izquierda: PAL EN 123/193 (o solo 123/193)"
}

@Composable
private fun Pill(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun StatusText(text: String) {
    Surface(
        Modifier.fillMaxWidth().padding(8.dp), shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
    ) { Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium) }
}

@Composable
fun ChipRow(
    options: List<Pair<String, String>>, selected: String, compact: Boolean = false, onSelect: (String) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
        items(options.size) { i ->
            val (value, label) = options[i]
            if (compact) {
                // Botón pequeño para dejar sitio a las imágenes de la carta
                val on = value == selected
                Box(
                    Modifier.clip(RoundedCornerShape(14.dp))
                        .background(if (on) Amber else Panel2)
                        .clickable { onSelect(value) }
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    Text(label, fontSize = 12.sp, color = if (on) Color.Black else Color.White, maxLines = 1)
                }
            } else {
                FilterChip(
                    selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Amber, selectedLabelColor = Color.Black),
                )
            }
        }
    }
}

/** Panel para confirmar la carta: versión, idioma, estado, foil y cantidad. */
@Composable
private fun ConfirmPanel(
    vm: AppViewModel,
    found: ScanStatus.Found,
    onConfirm: (CollectionEntry) -> Unit,
    onSkip: () -> Unit,
    onOpen: (Card) -> Unit,
) {
    val first = found.cards.first()
    var versions by remember(found) { mutableStateOf(found.cards) }
    var loadingVersions by remember(found) { mutableStateOf(true) }
    var selected by remember(found) { mutableStateOf(0) }
    var language by remember(found) { mutableStateOf(vm.scanLang[first.game] ?: detectedLanguage(found.query) ?: vm.lastLanguage(first.game)) }
    var condition by remember(found) { mutableStateOf(vm.lastCondition()) }
    var foil by remember(found) { mutableStateOf(vm.scanFoil || (found.query as? ScanQuery.ByCode)?.foil == true) }
    var qty by remember(found) { mutableStateOf(1) }
    var donFilter by remember(found) { mutableStateOf("") }

    LaunchedEffect(found) {
        val all = CardApi.versions(first)
        versions = (found.cards + all).distinctBy { it.key }
        // Edición fijada en el escáner: queda seleccionada esa versión
        if (vm.scanSet[first.game] != null) versions.indexOfFirst { vm.matchesScanSet(it) }.takeIf { it >= 0 }?.let { selected = it }
        // Sello de promo leído en la carta (One Piece): se elige la versión promo de Cardmarket
        else if ((found.query as? ScanQuery.ByCode)?.promoHint == true)
            versions.indexOfFirst { it.key.contains(":cm") }.takeIf { it >= 0 }?.let { selected = it }
        loadingVersions = false
    }

    // Un doble toque rápido no puede añadir la carta dos veces
    var confirmed by remember(found) { mutableStateOf(false) }
    fun confirmOnce(e: CollectionEntry) { if (!confirmed) { confirmed = true; onConfirm(e) } }

    val card = versions[selected.coerceIn(0, versions.lastIndex)]
    Surface(
        Modifier.fillMaxWidth().padding(8.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
    ) {
        Column(Modifier.heightIn(max = 700.dp).padding(12.dp)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Column(Modifier.fillMaxWidth().clickable { onOpen(card) }) {
                Text(card.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(card.setName, card.number, card.versionLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    formatPrice(if (foil) card.foilPrice ?: card.price else card.price, card.currency),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Spacer(Modifier.height(6.dp))
            val isDon = (found.query as? ScanQuery.ByCode)?.code == DON_CODE
            if (isDon) {
                // Las DON!! no dicen de quién son: lista con buscador ("zoro", "luffy"...)
                Text("Carta DON!!: elige cuál es (${versions.size})", style = MaterialTheme.typography.labelMedium, color = Muted)
                androidx.compose.material3.OutlinedTextField(
                    donFilter, { donFilter = it }, singleLine = true,
                    placeholder = { Text("Buscar: zoro, luffy, OP05…") },
                    modifier = Modifier.fillMaxWidth(),
                )
                val f = donFilter.trim().lowercase()
                LazyColumn(Modifier.heightIn(max = 170.dp)) {
                    items(versions.indices.filter { f.isEmpty() || f in versions[it].cmName.lowercase() || f in versions[it].name.lowercase() }) { i ->
                        val c = versions[i]
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                                .background(if (i == selected) Color(0xFF4A3A14) else Color.Transparent)
                                .clickable {
                                    selected = i
                                    if (vm.quickConfirm) confirmOnce(CollectionEntry(c, qty, foil, 0L, "", null, language, condition))
                                }.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(c.cmName.ifBlank { c.name }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(formatPrice(c.price, c.currency), color = Amber, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            } else {
            Text(
                if (loadingVersions) "Buscando versiones…" else "Versión (${versions.size})",
                style = MaterialTheme.typography.labelMedium, color = Muted,
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(versions) { i, c ->
                    Column(
                        Modifier.width(190.dp).clip(RoundedCornerShape(6.dp))
                            .border(2.dp, if (i == selected) Amber else Color.Transparent, RoundedCornerShape(6.dp))
                            .clickable {
                                selected = i
                                if (vm.quickConfirm) confirmOnce(CollectionEntry(c, qty, foil, 0L, "", null, language, condition))
                            }.padding(3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AsyncImage(
                            model = c.imageUrl, contentDescription = c.name,
                            modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f).clip(RoundedCornerShape(3.dp)),
                        )
                        Text(
                            listOf(c.setCode.ifBlank { c.setName }, c.versionLabel).filter { it.isNotBlank() }.joinToString(" "),
                            style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(formatPrice(c.price, c.currency), style = MaterialTheme.typography.labelSmall, color = Amber, maxLines = 1)
                    }
                }
            }
            }

            Spacer(Modifier.height(6.dp))
            Text("Idioma", style = MaterialTheme.typography.labelMedium, color = Muted)
            ChipRow(languagesFor(card.game), language, compact = true) { language = it }
            Text("Estado", style = MaterialTheme.typography.labelMedium, color = Muted)
            ChipRow(CONDITIONS.map { it.first to it.first }, condition, compact = true) { condition = it }

        }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = foil, onCheckedChange = { foil = it })
                Text("Foil")
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { if (qty > 1) qty-- }) { Text("−") }
                Text("$qty", fontWeight = FontWeight.Bold)
                TextButton(onClick = { qty++ }) { Text("+") }
            }
            // Descartar a la izquierda y confirmar a la derecha
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSkip, modifier = Modifier.weight(1f)) { Text("Descartar") }
                Button(
                    onClick = { confirmOnce(CollectionEntry(card, qty, foil, 0L, "", null, language, condition)) },
                    modifier = Modifier.weight(1f),
                ) { Text("Confirmar carta") }
            }
        }
    }
}

/** Barra inferior con las cartas escaneadas pendientes de guardar. */
@Composable
private fun PendingBar(vm: AppViewModel, onSave: () -> Unit) {
    if (vm.pending.isEmpty()) return
    var review by remember { mutableStateOf(false) }
    val total = formatTotals(vm.pending.map { it.total to it.card.currency })
    Row(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.75f)).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).clickable { review = true }) {
            Text("${vm.pending.sumOf { it.quantity }} cartas escaneadas  ›", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("$total · toca para ver y editar", color = Amber, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = vm::undoLastPending) { Text("Deshacer") }
        Button(onClick = onSave) { Text("Guardar") }
    }
    if (review) PendingReviewDialog(vm, onDismiss = { review = false }, onSave = { review = false; onSave() })
}

/** Lista del lote escaneado: ver, cambiar cantidades, quitar o editar cada carta. */
@Composable
private fun PendingReviewDialog(vm: AppViewModel, onDismiss: () -> Unit, onSave: () -> Unit) {
    var editing by remember { mutableStateOf<CollectionEntry?>(null) }
    var toCardTrader by remember { mutableStateOf(false) }
    // Al cerrar la subida se vuelve directamente al escáner; las subidas salen del lote
    if (toCardTrader) CtUploadDialog(vm, vm.pending.toList(), onUploaded = { vm.removePending(it) }) {
        toCardTrader = false; onDismiss()
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // Hueco de la barra de navegación del móvil: algunos móviles no se lo pasan a la ventana del diálogo,
            // así que se mira también en la ventana de la app y se usa el mayor
            val act = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
            val density = androidx.compose.ui.platform.LocalDensity.current
            val navApp = act?.window?.decorView?.let { androidx.core.view.ViewCompat.getRootWindowInsets(it) }
                ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
            val navHere = WindowInsets.navigationBars.getBottom(density)
            // Si el móvil no dice la altura de la barra (pasa en algunos), se deja hueco de sobra: 48 dp
            val navDp = with(density) { maxOf(navApp, navHere).toDp() }.coerceAtLeast(48.dp)
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 12.dp, bottom = navDp + 12.dp)) {
                val pend = vm.pending.toList()
                val tileW = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 0.84f).dp
                var askClear by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Lote escaneado · ${pend.sumOf { it.quantity }} cartas",
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (pend.isNotEmpty()) TextButton(onClick = { askClear = true }) { Text("🗑 Eliminar todo", color = Down) }
                }
                if (askClear) AlertDialog(
                    onDismissRequest = { askClear = false },
                    title = { Text("¿Eliminar todo el lote?") },
                    text = { Text("Se quitan las ${pend.sumOf { it.quantity }} cartas escaneadas sin guardar. No se puede deshacer.") },
                    confirmButton = { TextButton(onClick = { vm.clearPending(); askClear = false }) { Text("Eliminar todo", color = Down) } },
                    dismissButton = { TextButton(onClick = { askClear = false }) { Text("Cancelar") } },
                )
                Text(
                    formatTotals(pend.map { it.total to it.card.currency }) + " · desliza para ver más",
                    color = Amber, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
                if (pend.isEmpty()) Text("No queda ninguna carta.", color = Muted, modifier = Modifier.padding(16.dp))
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                LazyRow(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(pend, key = { it.id }) { e ->
                        Surface(
                            Modifier.width(tileW),
                            shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
                        ) {
                            Column(
                                Modifier.padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                AsyncImage(
                                    e.card.imageUrl, e.card.name, contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f)
                                        .clip(RoundedCornerShape(8.dp)).clickable { editing = e },
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(e.card.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth())
                                Text(
                                    listOf(e.card.setName.ifBlank { e.card.setCode }, e.card.number, e.card.versionLabel)
                                        .filter { it.isNotBlank() }.joinToString(" · "),
                                    color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
                                )
                                Text(
                                    listOf(languageLabel(e.language), e.condition, if (e.foil) "Foil" else "")
                                        .filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth(),
                                )
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        formatPrice(e.unitPrice, e.card.currency), color = Amber,
                                        fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (e.quantity > 1) Text("= " + formatPrice(e.total, e.card.currency), color = Muted,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { vm.updatePending(e, e.copy(quantity = e.quantity - 1)) }) { Text("−") }
                                    Text("${e.quantity}", fontWeight = FontWeight.Bold)
                                    TextButton(onClick = { vm.updatePending(e, e.copy(quantity = e.quantity + 1)) }) { Text("+") }
                                    Spacer(Modifier.weight(1f))
                                    TextButton(onClick = { vm.updatePending(e, e.copy(quantity = 0)) }) { Text("✕", color = Down) }
                                }
                            }
                        }
                    }
                }
                }
                // Botones por encima de la barra de navegación del móvil
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = onDismiss) { Text("Seguir") }
                    Spacer(Modifier.weight(1f))
                    if (vm.pending.isNotEmpty()) OutlinedButton(onClick = { toCardTrader = true }) { Text("CardTrader") }
                    Spacer(Modifier.width(8.dp))
                    Button(enabled = vm.pending.isNotEmpty(), onClick = onSave) { Text("Guardar…") }
                }
            }
        }
    }
    editing?.let { e ->
        EntryEditDialog(e, showBinder = false, vm = vm, onDismiss = { editing = null }) { new ->
            vm.updatePending(e, new); editing = null
        }
    }
}

/** Revisar el lote escaneado y guardarlo en una colección o lista (existente o nueva). */
@Composable
fun SaveScanDialog(vm: AppViewModel, onDismiss: () -> Unit, onSave: (Binder) -> Unit) {
    var listsTab by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CollectionEntry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Guardar ${vm.pending.sumOf { it.quantity }} cartas") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(vm.pending.toList(), key = { it.id }) { e ->
                        Row(
                            Modifier.fillMaxWidth().clickable { editing = e }.padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(e.card.imageUrl, null, contentScale = ContentScale.Crop,
                                modifier = Modifier.width(56.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(3.dp)))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.card.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    listOf(e.card.number, e.card.versionLabel, languageLabel(e.language), e.condition, if (e.foil) "Foil" else "")
                                        .filter { it.isNotBlank() }.joinToString(" · "),
                                    color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                                )
                            }
                            Text("×${e.quantity}", fontWeight = FontWeight.Bold)
                        }
                    }
                }
                TextButton(onClick = { confirmClear = true }) { Text("Vaciar lote", color = Down) }
                HorizontalDivider()
                Row {
                    FilterChip(!listsTab, { listsTab = false; target = null }, { Text("Colecciones") })
                    Spacer(Modifier.width(6.dp))
                    FilterChip(listsTab, { listsTab = true; target = null }, { Text("Listas") })
                }
                val options = if (listsTab) vm.lists else vm.collections
                LazyColumn(Modifier.heightIn(max = 180.dp)) {
                    items(options, key = { it.id }) { b ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .background(if (target == b.id) Amber.copy(alpha = 0.18f) else Color.Transparent)
                                .border(
                                    BorderStroke(if (target == b.id) 2.dp else 0.dp, if (target == b.id) Amber else Color.Transparent),
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { target = b.id }.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(binderColor(b.color)))
                            Spacer(Modifier.width(8.dp))
                            Text(b.name, Modifier.weight(1f), fontWeight = if (target == b.id) FontWeight.Bold else FontWeight.Normal)
                            Text("${vm.collection.filter { it.binderId == b.id }.sumOf { it.quantity }}", color = Muted)
                            if (target == b.id) {
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.Filled.CheckCircle, "Seleccionada", tint = Amber, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
                TextButton(onClick = { creating = true }) {
                    Text(if (listsTab) "+ Nueva lista" else "+ Nueva colección")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = target != null && vm.pending.isNotEmpty(), onClick = {
                vm.binders.firstOrNull { it.id == target }?.let(onSave)
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Seguir escaneando") } },
    )

    if (creating) NameDialog(if (listsTab) "Nueva lista" else "Nueva colección", confirm = "Crear", onDismiss = { creating = false }) {
        target = vm.addBinder(it, listsTab).id
        creating = false
    }
    editing?.let { e ->
        EntryEditDialog(e, showBinder = false, vm = vm, onDismiss = { editing = null }) { new ->
            vm.updatePending(e, new); editing = null
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("¿Vaciar el lote?") },
        text = { Text("Se descartan las cartas escaneadas sin guardar.") },
        confirmButton = { TextButton(onClick = { vm.clearPending(); confirmClear = false; onDismiss() }) { Text("Vaciar") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar") } },
    )
}


@Composable
private fun ScanPresets(vm: AppViewModel, modifier: Modifier) {
    val g = vm.game
    var langMenu by remember { mutableStateOf(false) }
    var setPicker by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        // En Lorcana y Riftbound solo se escanean en inglés: sin selector de idioma
        if (g != Game.LORCANA && g != Game.RIFTBOUND) Box {
            Pill(Modifier.height(40.dp).clickable { langMenu = true }) {
                Text("🌐 " + (vm.scanLang[g]?.let { languageLabel(it) } ?: "Idioma auto") + " ▾", color = Color.White,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            DropdownMenu(expanded = langMenu, onDismissRequest = { langMenu = false }) {
                DropdownMenuItem(text = { Text("Automático (el que se detecte)") }, onClick = { langMenu = false; vm.setScanLang(g, null) })
                languagesFor(g).forEach { (code, label) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { langMenu = false; vm.setScanLang(g, code) })
                }
            }
        }
        Pill(Modifier.height(40.dp).clickable { vm.changeScanFoil(!vm.scanFoil) }) {
            Text(if (vm.scanFoil) "✨ Foil" else "No foil", color = if (vm.scanFoil) Color(0xFFFFD54F) else Color.White,
                style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        Pill(Modifier.height(40.dp).weight(1f, fill = false).clickable { setPicker = true }) {
            val set = vm.scanSet[g]
            val icon = vm.scanSetIcon[g]
            if (set != null && icon != null) {
                coil.compose.AsyncImage(icon, null, modifier = Modifier.size(18.dp),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White))
                Spacer(Modifier.width(5.dp))
            }
            Text(
                if (set == null) "📦 Edición auto ▾" else "${set.first.substringAfter(':').uppercase()} · ${set.second} ▾",
                color = Color.White, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
    if (setPicker) ScanSetPicker(vm, g) { setPicker = false }
}

@Composable
private fun ScanSetPicker(vm: AppViewModel, g: Game, onDismiss: () -> Unit) {
    var sets by remember { mutableStateOf<List<SetInfo>?>(null) }
    var q by remember { mutableStateOf("") }
    LaunchedEffect(g) { sets = runCatching { CardApi.sets(g) }.getOrDefault(emptyList()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edición para las siguientes cartas") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, singleLine = true, label = { Text("Buscar edición o código") },
                    modifier = Modifier.fillMaxWidth())
                Pad(4)
                TextButton(onClick = { vm.setScanSet(g, null, null); onDismiss() }) { Text("Automática (la que se detecte)") }
                val list = (sets ?: emptyList()).filter {
                    q.isBlank() || it.name.contains(q.trim(), true) || it.code.contains(q.trim(), true)
                }
                if (sets == null) Text("Cargando ediciones…", color = Muted)
                else if (sets!!.isEmpty()) Text("No se han podido cargar las ediciones (sin conexión).", color = Down)
                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(list.size) { i ->
                        val s = list[i]
                        val chosen = vm.scanSet[g]?.first.equals(s.code, true)
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.setScanSet(g, s.code, s.name, s.iconUrl); onDismiss() }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Símbolo de la edición
                            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                if (s.iconUrl != null) coil.compose.AsyncImage(s.iconUrl, null, modifier = Modifier.size(28.dp),
                                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(MaterialTheme.colorScheme.onSurface))
                            }
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(s.name, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                                    color = if (chosen) Accent.color else Color.Unspecified)
                                if (s.released.length >= 4) Text(s.released.take(4) + (if (s.cardCount > 0) " · ${s.cardCount} cartas" else ""),
                                    color = Muted, style = MaterialTheme.typography.labelSmall)
                            }
                            // Código de 3 letras (el que viene abajo a la izquierda de la carta)
                            Text(s.code.substringAfter(':').uppercase(), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}
