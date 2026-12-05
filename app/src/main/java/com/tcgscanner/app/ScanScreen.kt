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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    var pendingCount = 0
    var ignoreKey = ""
    var ignoreUntil = 0L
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
    var foil by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(0) }

    // Estabilidad: la misma lectura en 2 fotogramas seguidos antes de buscarla
    val tracker = remember { ScanTracker() }

    val game by rememberUpdatedState(vm.game)
    val autoAdd by rememberUpdatedState(vm.autoAdd)
    val currentStatus by rememberUpdatedState(status)

    LaunchedEffect(vm.game) { status = ScanStatus.Searching; tracker.pendingKey = "" }

    fun resume(ignore: ScanQuery?, ms: Long) {
        if (ignore != null) {
            tracker.ignoreKey = ignore.key
            tracker.ignoreUntil = SystemClock.elapsedRealtime() + ms
        }
        tracker.pendingKey = ""
        tracker.pendingCount = 0
        selected = 0
        status = ScanStatus.Searching
    }

    fun onLines(lines: List<OcrLine>) {
        if (currentStatus !is ScanStatus.Searching) return
        val queries = Parsers.parse(game, lines)
        val q = queries.firstOrNull() ?: return
        val now = SystemClock.elapsedRealtime()
        if (q.key == tracker.ignoreKey && now < tracker.ignoreUntil) return
        if (q.key == tracker.pendingKey) tracker.pendingCount++ else {
            tracker.pendingKey = q.key; tracker.pendingCount = 1
        }
        if (tracker.pendingCount < 2) return

        status = ScanStatus.Looking(q)
        scope.launch {
            var cards = emptyList<Card>()
            for (candidate in queries) {
                cards = CardApi.lookup(candidate)
                if (cards.isNotEmpty()) break
            }
            if (cards.isEmpty()) {
                status = ScanStatus.NotFound(q)
                delay(1200)
                if (status is ScanStatus.NotFound) resume(q, 3000)
            } else if (autoAdd) {
                vm.add(cards.first(), foil, 1, vm.scanBinder, fromScan = true)
                status = ScanStatus.Found(q, cards, added = true)
                delay(1500)
                if ((status as? ScanStatus.Found)?.query == q) resume(q, 6000)
            } else {
                selected = 0
                status = ScanStatus.Found(q, cards, added = false)
            }
        }
    }

    val analyzer = remember {
        CardTextAnalyzer(shouldRun = { currentStatus is ScanStatus.Searching }, onLines = { onLines(it) })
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

    var binderMenu by remember { mutableStateOf(false) }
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
                .padding(bottom = 80.dp)
                .fillMaxWidth(0.72f)
                .aspectRatio(63f / 88f)
                .border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)), RoundedCornerShape(14.dp))
        )

        // Controles superiores
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill {
                Text("Auto", color = Color.White)
                Spacer(Modifier.width(6.dp))
                Switch(checked = vm.autoAdd, onCheckedChange = vm::changeAutoAdd)
            }
            Pill {
                Text("Foil", color = Color.White)
                Checkbox(checked = foil, onCheckedChange = { foil = it })
            }
            Pill(Modifier.clickable { torch = !torch }) {
                Text(if (torch) "Flash ON" else "Flash", color = Color.White, modifier = Modifier.padding(8.dp))
            }
        }
        Box(Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 62.dp)) {
            Pill(Modifier.clickable { binderMenu = true }) {
                Text("Guardar en: " + vm.binderName(vm.scanBinder), color = Color.White, modifier = Modifier.padding(8.dp))
            }
            androidx.compose.material3.DropdownMenu(expanded = binderMenu, onDismissRequest = { binderMenu = false }) {
                vm.binders.forEach { b ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(b.name) },
                        onClick = { binderMenu = false; vm.changeScanBinder(b.id) },
                    )
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            StatusPanel(
                status = status,
                selected = selected,
                onSelect = { selected = it },
                onAdd = { s ->
                    vm.add(s.cards[selected], foil, 1, vm.scanBinder, fromScan = true)
                    resume(s.query, 5000)
                },
                onSkip = { s -> resume(s.query, 5000) },
                gameHint = hintFor(vm.game),
                onOpen = { c -> vm.open(Route.CardDetail(c)) },
            )
            SessionBar(vm)
        }
    }
    }
}

private fun hintFor(game: Game) = when (game) {
    Game.MTG -> "Encuadra la carta: se lee el nombre o el código de edición (abajo a la izquierda)"
    Game.ONE_PIECE -> "Enfoca el código de la carta (p. ej. OP01-001), abajo a la derecha"
    Game.LORCANA -> "Enfoca la línea inferior: 12/204 • EN • 3"
    Game.RIFTBOUND -> "Enfoca el código inferior (p. ej. OGN • 001/298)"
    Game.DBFW -> "Enfoca el código de la carta (p. ej. FB01-001)"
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
private fun StatusPanel(
    status: ScanStatus,
    selected: Int,
    onSelect: (Int) -> Unit,
    onAdd: (ScanStatus.Found) -> Unit,
    onSkip: (ScanStatus.Found) -> Unit,
    gameHint: String,
    onOpen: (Card) -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth().padding(8.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
    ) {
        Column(Modifier.padding(12.dp)) {
            when (status) {
                is ScanStatus.Searching -> Text(gameHint, style = MaterialTheme.typography.bodyMedium)
                is ScanStatus.Looking -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Buscando «${status.query.label}»…")
                }
                is ScanStatus.NotFound -> Text("No se encontró «${status.query.label}». Prueba otra vez.")
                is ScanStatus.Found -> {
                    val card = status.cards[selected.coerceIn(0, status.cards.lastIndex)]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = card.imageUrl, contentDescription = card.name,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.width(64.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(4.dp))
                                .clickable { onOpen(card) },
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(card.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${card.setName} · ${card.number}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                formatPrice(card.price, card.currency) +
                                    (card.foilPrice?.let { " · foil " + formatPrice(it, card.currency) } ?: ""),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (status.added) Text("✓ Añadida", color = Color(0xFF81C784))
                        }
                    }
                    if (!status.added) {
                        if (status.cards.size > 1) {
                            Spacer(Modifier.height(8.dp))
                            Text("${status.cards.size} versiones:", style = MaterialTheme.typography.bodySmall)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                itemsIndexed(status.cards) { i, c ->
                                    AsyncImage(
                                        model = c.imageUrl, contentDescription = c.name,
                                        modifier = Modifier
                                            .width(44.dp).aspectRatio(63f / 88f)
                                            .clip(RoundedCornerShape(3.dp))
                                            .border(
                                                2.dp,
                                                if (i == selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                                RoundedCornerShape(3.dp),
                                            )
                                            .clickable { onSelect(i) },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onAdd(status) }, modifier = Modifier.weight(1f)) { Text("Añadir") }
                            OutlinedButton(onClick = { onSkip(status) }, modifier = Modifier.weight(1f)) { Text("Saltar") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionBar(vm: AppViewModel) {
    if (vm.session.isEmpty()) return
    val total = vm.session.groupBy { it.card.currency }
        .map { (cur, list) -> formatPrice(list.sumOf { (it.unitPrice ?: 0.0) * it.quantity }, cur) }
        .joinToString(" + ")
    Row(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${vm.session.size} escaneadas · $total",
            color = Color.White, modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = vm::undoLastSession) { Text("Deshacer") }
    }
}
