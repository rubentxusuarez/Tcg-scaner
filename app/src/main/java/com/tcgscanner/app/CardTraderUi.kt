package com.tcgscanner.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private fun euros(cents: Long) = formatPrice(cents / 100.0, "EUR")

private fun centsText(cents: Long) = String.format(Locale.US, "%.2f", cents / 100.0)

private fun parseEuros(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }

private fun details(s: CardTrader.StockItem) =
    listOf(s.condition, s.language.uppercase(), if (s.foil) "Foil" else "").filter { it.isNotBlank() }.joinToString(" · ")

private fun gameLabel(gameId: Long): String =
    CardTrader.gameOf(gameId)?.short ?: CardTrader.gameNames[gameId] ?: "Otros"

/** Miniatura de una carta de tu stock (siempre visible: con el nombre de fondo mientras carga o si no hay imagen). */
@Composable
private fun CtThumb(item: CardTrader.StockItem, modifier: Modifier) {
    val url = CardTrader.imageFor(item)
    Box(modifier.aspectRatio(63f / 88f).clip(RoundedCornerShape(7.dp)).background(Panel2), contentAlignment = Alignment.Center) {
        Text(
            item.name, color = Muted, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 4,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(4.dp),
        )
        if (url.isNotBlank()) {
            AsyncImage(url, item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

// ===================================================================== Conexión (token)

@Composable
fun CtConnectDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(vm.ctToken) }
    var show by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Conectar con CardTrader") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (vm.ctToken.isNotBlank()) {
                    Text("Conectado" + if (vm.ctAccount.isNotBlank()) " como ${vm.ctAccount}" else "", color = Up, fontWeight = FontWeight.Bold)
                    Pad(6)
                }
                Text(
                    "Pega tu token de la API (CardTrader › ajustes de tu perfil › API). Se guarda solo en este móvil: " +
                        "no va en la copia de seguridad ni se comparte. Cada persona pone el suyo.",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                Pad(6)
                OutlinedTextField(
                    token, { token = it; status = null }, singleLine = true, label = { Text("Token") },
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { show = !show }) { Text(if (show) "Ocultar" else "Mostrar") }
                    Spacer(Modifier.weight(1f))
                    Button(enabled = token.isNotBlank() && !testing, onClick = {
                        testing = true; status = null
                        scope.launch {
                            try {
                                val name = CardTrader.info(token.trim())
                                vm.saveCtToken(token, name)
                                status = "Conexión correcta: $name"; ok = true
                            } catch (e: Exception) {
                                status = e.message ?: "No se pudo conectar"; ok = false
                            }
                            testing = false
                        }
                    }) { Text(if (testing) "Probando…" else "Probar conexión") }
                }
                status?.let { Text(it, color = if (ok) Up else Down) }
                if (vm.ctToken.isNotBlank()) {
                    Pad(6)
                    TextButton(onClick = { vm.saveCtToken(""); token = ""; status = null }) { Text("Desconectar (borrar token)", color = Down) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = vm.ctToken.isNotBlank() || token.isNotBlank(), onClick = {
                if (token.trim() != vm.ctToken) vm.saveCtToken(token)
                onDismiss()
                if (vm.ctToken.isNotBlank() && vm.stack.lastOrNull() !is Route.CtStock) vm.open(Route.CtStock)
            }) { Text("Ver mi stock") }
        },
        dismissButton = { TextButton(onClick = { if (token.trim() != vm.ctToken) vm.saveCtToken(token); onDismiss() }) { Text("Cerrar") } },
    )
}

// ===================================================================== Ajustes del autoprecio

@Composable
fun CtAutoPriceDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var pos by remember { mutableStateOf(vm.ctPosition) }
    var min by remember { mutableStateOf(vm.ctMinText) }
    var under by remember { mutableStateOf(vm.ctUnderText) }
    var zero by remember { mutableStateOf(vm.ctZero) }
    var strict by remember { mutableStateOf(vm.ctStrictLang) }
    var rulesOn by remember { mutableStateOf(vm.ctRulesOn) }
    var trendOn by remember { mutableStateOf(vm.ctTrendOn) }
    var trendPct by remember { mutableStateOf(vm.ctTrendPct.toString()) }
    val rules = remember { androidx.compose.runtime.mutableStateListOf<RuleDraft>().apply { addAll(vm.ctRules.map { RuleDraft.of(it) }) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajustes del autoprecio") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("¿Con qué lista comparar?", fontWeight = FontWeight.Bold)
                ChipRow(listOf("zero" to "CardTrader Zero", "all" to "Todos (envío directo)"), if (zero) "zero" else "all") { zero = it == "zero" }
                Text(
                    "Zero: solo vendedores que venden por CardTrader Zero (precios sin envío por vendedor). " +
                        "Todos: cualquier vendedor, como en la pestaña Envío directo.",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                Pad(8)
                Text("Solo se compara con el mismo idioma y el mismo acabado (foil / no foil). Si nadie vende tu carta en tu idioma, no se toca.",
                    color = Muted, style = MaterialTheme.typography.bodySmall)
                Pad(8)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("No bajar de la tendencia de Cardmarket", fontWeight = FontWeight.Bold)
                        Text("Si el precio nuevo queda por debajo de este % de la tendencia (foil o normal), la carta no se modifica. " +
                            "Las subidas se hacen igual.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    androidx.compose.material3.Switch(checked = trendOn, onCheckedChange = { trendOn = it })
                }
                if (trendOn) OutlinedTextField(trendPct, { trendPct = it.filter { c -> c.isDigit() }.take(3) }, singleLine = true,
                    label = { Text("% de la tendencia (100 = igual que la tendencia)") }, modifier = Modifier.fillMaxWidth())
                Pad(8)
                Text("¿En qué posición quieres quedar?", fontWeight = FontWeight.Bold)
                Text("Entre los vendedores más baratos con tu mismo idioma y estado.", color = Muted, style = MaterialTheme.typography.bodySmall)
                Pad(4)
                ChipRow(listOf("1" to "1.ª", "2" to "2.ª", "3" to "3.ª", "4" to "4.ª"), pos.toString()) { pos = it.toInt() }
                Pad(8)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(under, { under = it }, singleLine = true, label = { Text("Rebajar (€)") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(min, { min = it }, singleLine = true, label = { Text("Mínimo (€)") }, modifier = Modifier.weight(1f))
                }
                Pad(4)
                Text(
                    "Ejemplo: 1.ª posición y rebaja 0,01 € → si la más barata está a 1,50 €, tu precio será 1,49 €. " +
                        "Nunca baja del mínimo. Antes de cambiar nada verás siempre la lista con el precio actual y el nuevo.",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                Pad(12)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Reglas por tramos de precio", fontWeight = FontWeight.Bold)
                        Text(
                            "Como en CardTrader: cada tramo (según el precio actual) con su posición y si puede subir o bajar. " +
                                "Si están activas, sustituyen a la posición general; lo que no entre en ningún tramo no se toca.",
                            color = Muted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    androidx.compose.material3.Switch(checked = rulesOn, onCheckedChange = { rulesOn = it })
                }
                if (rulesOn) {
                    rules.forEachIndexed { i, r -> RuleEditor(r, onDelete = { rules.removeAt(i) }) }
                    Row {
                        TextButton(onClick = { rules.add(RuleDraft("", "", 2, "both", true)) }) { Text("+ Añadir tramo") }
                        TextButton(onClick = { rules.clear(); rules.addAll(CtRule.DEFAULTS.map { RuleDraft.of(it) }) }) { Text("Restaurar") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.saveCtAuto(pos, min, under, zero, strict)
                vm.saveCtTrend(trendOn, trendPct.toIntOrNull() ?: 100)
                vm.saveCtRules(rulesOn, rules.mapNotNull { it.toRule() }.sortedBy { it.fromCents })
                onDismiss()
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ===================================================================== Stock

/**
 * Una carta en la revisión del autoprecio. Guarda el precio que tendría en cada posición (1.ª–4.ª)
 * para poder cambiar de posición en la propia ventana sin volver a consultar el mercado.
 */
private class PricePlan(val item: CardTrader.StockItem, val byPos: LongArray, val mode: String, startPos: Int, val floorCents: Long = -1) {
    var pos by mutableStateOf(startPos)

    val newCents: Long
        get() {
            val s = byPos[(pos - 1).coerceIn(0, 3)]
            return when {
                s < 0 -> item.priceCents
                // por debajo de la tendencia de Cardmarket: no se modifica
                floorCents > 0 && s < floorCents && s < item.priceCents -> item.priceCents
                mode == "down" && s > item.priceCents -> item.priceCents
                mode == "up" && s < item.priceCents -> item.priceCents
                else -> s
            }
        }

    val changed: Boolean get() = newCents != item.priceCents

    /** Cambio grande: más del doble o menos de la mitad (y más de 0,50 €). Se deja sin marcar. */
    val big: Boolean
        get() = kotlin.math.abs(newCents - item.priceCents) > 50 &&
            (newCents > item.priceCents * 2 || newCents * 2 < item.priceCents)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CardTraderStockScreen(vm: AppViewModel) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("") }
    var gameSel by remember { mutableStateOf<Long?>(null) }
    var expSel by remember { mutableStateOf<Long?>(null) }
    var grid by remember { mutableStateOf(true) }
    var thumbs by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<Pair<List<PricePlan>, Int>?>(null) }
    var showPlan by remember { mutableStateOf(false) }
    var planExcluded by remember { mutableStateOf<Set<Long>?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<CardTrader.StockItem?>(null) }
    var menu by remember { mutableStateOf(false) }
    var pickExp by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf<(() -> Unit)?>(null) }   // qué repetir si falló la conexión
    var retryLabel by remember { mutableStateOf("Reintentar") }

    fun load() {
        scope.launch {
            loading = true; error = null; retry = null
            try {
                CardTrader.loadGames(vm.ctToken)
                val l = CardTrader.stock(vm.ctToken)
                vm.ctStock = l
                l.firstOrNull()?.let { vm.noteCtUser(it.userId) }
            } catch (e: Exception) {
                error = e.message ?: "No se pudo leer el stock"
                retry = { load() }; retryLabel = "Reintentar"
            }
            loading = false
        }
    }
    LaunchedEffect(vm.ctToken) { if (vm.ctToken.isNotBlank() && vm.ctStock == null) load() }
    // Edición y miniatura de cada carta (se guardan en el móvil; solo se piden las nuevas)
    LaunchedEffect(vm.ctStock) {
        val s = vm.ctStock ?: return@LaunchedEffect
        CardTrader.resolve(vm.ctToken, s) { i, n -> thumbs = "Completando ediciones y miniaturas nuevas: $i de $n (solo la primera vez; se guardan)" }
        thumbs = null
    }

    fun computePlan(items: List<CardTrader.StockItem>, append: Boolean = false) {
        error = null; retry = null
        scope.launch(kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            progress = null; error = "Error al revisar precios: ${t.message ?: t.javaClass.simpleName}"
            retry = { computePlan(items, append) }; retryLabel = "Reintentar"
        }) {
            val out = mutableListOf<PricePlan>()
            val failedItems = mutableListOf<CardTrader.StockItem>()   // sin respuesta (conexión): se pueden reintentar
            var noMarket = 0
            var skipped = 0
            // Por edición: una consulta trae los precios de todas sus cartas
            val byExp = items.groupBy { CardTrader.meta[it.blueprintId]?.expansionId ?: 0L }
            var n = 0
            for ((exp, list) in byExp) {
                val expOffers = if (exp > 0) {
                    try { CardTrader.expansionOffers(vm.ctToken, exp, list.map { it.blueprintId }.toSet()) } catch (e: Throwable) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        if (e.message?.contains("Token") == true) break
                        null
                    }
                } else null
                for (it in list) {
                    n++
                    progress = "Mirando precios $n/${items.size}"
                    try {
                        val offers = expOffers?.get(it.blueprintId)?.filter { o -> o.foil == it.foil }
                            ?: CardTrader.offers(vm.ctToken, it.blueprintId, it.foil).also { delay(120) }
                        val rule = if (vm.ctRulesOn) vm.ctRuleFor(it.priceCents) ?: run { skipped++; null } else null
                        if (vm.ctRulesOn && rule == null) continue
                        val lang = CardTrader.languageNameOf(it.language)
                        val cond = CardTrader.conditionCodeOf(it.condition)
                        val byPos = LongArray(4) { i -> vm.ctSuggest(offers, lang, cond, i + 1, it.foil) ?: -1L }
                        if (byPos[0] < 0) noMarket++
                        else out += PricePlan(it, byPos, rule?.mode ?: "both", rule?.position ?: vm.ctPosition,
                            vm.ctFloorCents(it, offers) ?: -1)
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        failedItems += it
                        if (e.message?.contains("Token") == true) break
                    }
                }
            }
            progress = null
            val prev = if (append) plan else null
            plan = ((prev?.first ?: emptyList()).filter { p -> out.none { it.item.id == p.item.id } } + out) to
                ((prev?.second ?: 0) + noMarket + skipped)
            if (!append) planExcluded = null
            if (failedItems.isNotEmpty()) {
                error = "No se pudieron leer los precios de ${failedItems.size} cartas (¿sin conexión?)."
                val again = failedItems.toList()
                retry = { computePlan(again, append = true) }; retryLabel = "🔄 Reintentar esas ${again.size}"
            }
            // Si todo falló (sin conexión) no se abre una revisión vacía: queda el aviso con «Reintentar»
            showPlan = out.isNotEmpty() || failedItems.isEmpty()
        }
    }

    fun applyPlan(p: List<PricePlan>) {
        error = null; retry = null
        scope.launch(kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            progress = null; error = "Error al cambiar precios: ${t.message ?: t.javaClass.simpleName}"
            retry = { applyPlan(p) }; retryLabel = "Reintentar"
        }) {
            var done = 0
            var failed = 0
            val failedPlans = mutableListOf<PricePlan>()
            val changed = HashMap<Long, Long>()
            for ((i, x) in p.withIndex()) {
                progress = "Cambiando precios ${i + 1}/${p.size}"
                try {
                    CardTrader.setPrice(vm.ctToken, x.item.id, x.newCents / 100.0)
                    changed[x.item.id] = x.newCents
                    done++
                } catch (e: Exception) {
                    failed++; failedPlans += x
                    if (e.message?.contains("Token") == true) break
                }
                delay(120)
            }
            vm.ctStock = vm.ctStock?.map { s -> changed[s.id]?.let { s.copy(priceCents = it) } ?: s }
            progress = null
            result = "Precios cambiados: $done" + if (failed > 0) " · con error: $failed" else ""
            if (failedPlans.isNotEmpty()) {
                error = "No se pudo cambiar el precio de ${failedPlans.size} cartas (¿sin conexión?)."
                val again = failedPlans.toList()
                retry = { applyPlan(again) }; retryLabel = "🔄 Reintentar esas ${again.size}"
            }
        }
    }

    val stock = vm.ctStock
    var showOrders by remember { mutableStateOf(false) }
    if (showOrders) CtOrdersDialog(vm) { showOrders = false }
    Column(Modifier.fillMaxSize()) {
        TopBar(
            "CardTrader",
            subtitle = vm.ctAccount.ifBlank { null },
            onBack = { vm.back() },
            actions = {
                TextButton(onClick = { showOrders = true }) { Text("📦 Pedidos", color = Amber) }
                IconButton(enabled = !loading && progress == null, onClick = { load() }) { Icon(Icons.Default.Refresh, "Recargar") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.Settings, "Ajustes") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Conexión (token)") }, onClick = { menu = false; vm.showCt = true })
                        DropdownMenuItem(text = { Text("Ajustes del autoprecio") }, onClick = { menu = false; vm.showCtAuto = true })
                        DropdownMenuItem(text = { Text(if (grid) "Ver en lista" else "Ver en cuadrícula") }, onClick = { menu = false; grid = !grid })
                    }
                }
            },
        )
        if (vm.ctToken.isBlank()) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text("Conecta tu cuenta de CardTrader", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Pad(6)
                Text("Con tu token verás tu stock, podrás subir cartas escaneadas y ajustar precios.", color = Muted, textAlign = TextAlign.Center)
                Pad(12)
                Button(onClick = { vm.showCt = true }) { Text("Conectar") }
            }
            return@Column
        }
        if (loading || progress != null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
        progress?.let { Text(it, color = Amber, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) }
        error?.let { msg ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(msg, color = Down, modifier = Modifier.weight(1f))
                retry?.let { r -> TextButton(enabled = progress == null && !loading, onClick = { r() }) { Text(retryLabel, color = Amber) } }
            }
        }
        result?.let { Text(it, color = Up, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) }
        if (stock == null) {
            if (!loading) EmptyState("No se ha podido cargar el stock")
            return@Column
        }

        // ---------------- filtros
        val games = stock.groupBy { it.gameId }
        val inGame = stock.filter { gameSel == null || it.gameId == gameSel }
        val exps = inGame.groupBy { CardTrader.meta[it.blueprintId]?.expansionId ?: 0L }
        val f = filter.trim().lowercase()
        val shown = inGame
            .filter { expSel == null || (CardTrader.meta[it.blueprintId]?.expansionId ?: 0L) == expSel }
            .filter { f.isEmpty() || f in it.name.lowercase() || f in (CardTrader.meta[it.blueprintId]?.expansion ?: "").lowercase() }

        // ---------------- resumen
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatBox("Productos", "${shown.size}", Modifier.weight(1f))
            StatBox("Cartas", "${shown.sumOf { it.quantity }}", Modifier.weight(1f))
            StatBox("Valor", euros(shown.sumOf { it.priceCents * it.quantity }), Modifier.weight(1.3f))
        }

        // ---------------- autoprecio
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp)).background(Panel)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).clickable { vm.showCtAuto = true }) {
                Text("Autoprecio", fontWeight = FontWeight.Bold)
                Text(
                    "${if (vm.ctZero) "Zero" else "Todos"} · ${if (vm.ctRulesOn) "reglas por tramos" else "${vm.ctPosition}.ª posición"} · rebaja ${vm.ctUnderText} € · mín. ${vm.ctMinText} € · toca para cambiar",
                    color = Muted, style = MaterialTheme.typography.labelSmall,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Button(
                    enabled = progress == null && shown.isNotEmpty(), onClick = { result = null; computePlan(shown) },
                    colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black),
                ) { Text("Revisar ${shown.size}") }
                plan?.let { (l, _) ->
                    TextButton(enabled = progress == null, onClick = { showPlan = true }) { Text("Ver última revisión (${l.count { it.changed }})") }
                }
            }
        }

        // ---------------- juegos y ediciones
        if (games.size > 1) {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { Chip("Todos (${stock.size})", gameSel == null) { gameSel = null; expSel = null } }
                items(games.keys.toList()) { g ->
                    Chip("${gameLabel(g)} (${games[g]?.size ?: 0})", gameSel == g) { gameSel = g; expSel = null }
                }
            }
        }
        if (exps.size > 1) {
            val expName = { e: Long ->
                exps[e]?.firstOrNull()?.let { CardTrader.meta[it.blueprintId]?.expansion }?.ifBlank { null } ?: "Sin edición"
            }
            OutlinedButton(
                onClick = { pickExp = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    "Edición: " + (expSel?.let { "${expName(it)} (${exps[it]?.size ?: 0})" } ?: "todas (${exps.size})"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text(" ▾")
            }
            if (pickExp) EditionPicker(
                exps.keys.map { Triple(it, expName(it), exps[it]?.size ?: 0) }, expSel,
                onDismiss = { pickExp = false },
            ) { expSel = it; pickExp = false }
        }
        SearchBox(filter, { filter = it }, "Buscar carta o edición")
        thumbs?.let { Text(it, color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 12.dp)) }

        // ---------------- cartas agrupadas por edición
        if (shown.isEmpty()) {
            EmptyState(if (stock.isEmpty()) "Tu stock de CardTrader está vacío" else "Nada coincide con el filtro")
            return@Column
        }
        val groups = shown.groupBy { CardTrader.meta[it.blueprintId]?.expansion?.ifBlank { null } ?: "Sin edición" }
            .toList().sortedBy { it.first }
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (grid) 3 else 1),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            for ((exp, list) in groups) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "h_$exp") {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            exp, color = Amber, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${list.sumOf { it.quantity }} · ${euros(list.sumOf { it.priceCents * it.quantity })}",
                            color = Muted, style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                items(list.sortedBy { it.name }, key = { it.id }) { s ->
                    val m = Modifier.combinedClickable(onClick = { editing = s }, onLongClick = { editing = s })
                    if (grid) StockTile(s, m) else StockRow(s, m)
                }
            }
        }
    }

    editing?.let { s -> CtItemDialog(vm, s) { editing = null } }

    plan?.takeIf { showPlan }?.let { (p, noMarket) ->
        AutoPricePreview(
            vm, p, noMarket, planExcluded,
            onDismiss = { ex -> planExcluded = ex; showPlan = false },
            onApply = { chosen ->
                // lo aplicado sale de la revisión guardada; lo demás sigue disponible
                val ids = chosen.map { it.item.id }.toSet()
                plan = plan?.let { (l, n) -> l.filter { it.item.id !in ids } to n }?.takeIf { it.first.isNotEmpty() }
                showPlan = false
                applyPlan(chosen)
            },
        )
    }
}

/** Lista de ediciones con buscador (hay demasiadas para un scroll lateral). */
@Composable
private fun EditionPicker(options: List<Triple<Long, String, Int>>, selected: Long?, onDismiss: () -> Unit, onPick: (Long?) -> Unit) {
    var q by remember { mutableStateOf("") }
    val f = q.trim().lowercase()
    val list = options.filter { f.isEmpty() || f in it.second.lowercase() }.sortedBy { it.second.lowercase() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edición") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, singleLine = true, label = { Text("Buscar edición") }, modifier = Modifier.fillMaxWidth())
                Pad(4)
                LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    item {
                        Text(
                            "Todas las ediciones", fontWeight = if (selected == null) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected == null) Amber else Color.Unspecified,
                            modifier = Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 10.dp),
                        )
                    }
                    items(list, key = { it.first }) { (id, name, n) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(id) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontWeight = if (id == selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (id == selected) Amber else Color.Unspecified,
                            )
                            Text("$n", color = Muted)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun StatBox(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(Panel).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Text(label, color = Muted, style = MaterialTheme.typography.labelSmall)
        Text(value, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(label, maxLines = 1) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Amber, selectedLabelColor = Color.Black),
    )
}

@Composable
private fun StockTile(s: CardTrader.StockItem, modifier: Modifier) {
    Column(modifier) {
        Box {
            CtThumb(s, Modifier.fillMaxWidth())
            Text(
                euros(s.priceCents), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.78f)).padding(horizontal = 6.dp, vertical = 1.dp),
            )
            if (s.quantity > 1) Text(
                "x${s.quantity}", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(50))
                    .background(Amber).padding(horizontal = 6.dp, vertical = 1.dp),
            )
            if (s.foil) Box(
                Modifier.align(Alignment.TopStart).padding(4.dp).size(16.dp).clip(CircleShape).background(Amber),
                contentAlignment = Alignment.Center,
            ) { Text("F", color = Color.Black, fontSize = 9.sp, fontWeight = FontWeight.Bold) }
        }
        Text(s.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(details(s), color = Muted, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun StockRow(s: CardTrader.StockItem, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CtThumb(s, Modifier.width(52.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(details(s), color = Muted, style = MaterialTheme.typography.labelSmall)
            Text("x${s.quantity}", color = Muted, style = MaterialTheme.typography.labelSmall)
        }
        Text(euros(s.priceCents), color = Amber, fontWeight = FontWeight.Bold)
    }
}

/** Lo que cambiaría el autoprecio: miniatura y precio actual → nuevo. Nada se toca sin pulsar Aplicar. */
@Composable
private fun AutoPricePreview(
    vm: AppViewModel, all: List<PricePlan>, noMarket: Int, initialExcluded: Set<Long>?,
    onDismiss: (Set<Long>) -> Unit, onApply: (List<PricePlan>) -> Unit,
) {
    // Los cambios grandes empiezan sin marcar: hay que revisarlos a mano
    var excluded by remember { mutableStateOf(initialExcluded ?: all.filter { it.big }.map { it.item.id }.toSet()) }
    var detail by remember { mutableStateOf<PricePlan?>(null) }
    detail?.let { d ->
        CtItemDialog(vm, d.item, suggested = d.newCents) {
            // si cambiaste el precio a mano en la ficha, esa carta ya no se toca desde aquí
            val now = vm.ctStock?.firstOrNull { it.id == d.item.id }
            if (now == null || now.priceCents != d.item.priceCents || now.quantity != d.item.quantity) excluded = excluded + d.item.id
            detail = null
        }
    }
    var view by remember { mutableStateOf("all") }
    var langSel by remember { mutableStateOf<String?>(null) }
    var foilSel by remember { mutableStateOf("all") }

    // Filtro por idioma y foil (también decide a qué cartas se aplica el cambio de posición)
    val filtered = all.filter {
        (langSel == null || it.item.language.uppercase() == langSel) &&
            (foilSel == "all" || (foilSel == "foil") == it.item.foil)
    }
    val p = filtered.filter { it.changed }
    val chosen = p.filter { it.item.id !in excluded }
    val up = chosen.count { it.newCents > it.item.priceCents }
    val down = chosen.size - up
    val bigCount = p.count { it.big }
    val unchanged = filtered.size - p.size
    val shown = when (view) {
        "up" -> p.filter { it.newCents > it.item.priceCents && !it.big }
        "down" -> p.filter { it.newCents < it.item.priceCents && !it.big }
        "big" -> p.filter { it.big }
        else -> p
    }.sortedWith(compareByDescending<PricePlan> { it.big }.thenByDescending { kotlin.math.abs(it.newCents - it.item.priceCents) })
    val langs = all.map { it.item.language.uppercase() }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }.map { it.key }
    val positions = filtered.map { it.pos }.distinct()

    AlertDialog(
        onDismissRequest = { onDismiss(excluded) },
        title = { Text("Cambios de precio") },
        text = {
            Column {
                Text(
                    "↑ suben $up · ↓ bajan $down · ${unchanged + noMarket} sin cambios",
                    style = MaterialTheme.typography.bodySmall,
                )
                val before = chosen.sumOf { it.item.priceCents * it.item.quantity }
                val after = chosen.sumOf { it.newCents * it.item.quantity }
                Text("Valor: ${euros(before)} → ${euros(after)}", fontWeight = FontWeight.Bold, color = if (after >= before) Up else Down)
                if (bigCount > 0) Text(
                    "⚠ $bigCount con cambio grande (más del doble o menos de la mitad): sin marcar, revísalas.",
                    color = Amber, style = MaterialTheme.typography.labelSmall,
                )
                // ---- idioma y foil
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    item { Chip("Todos idiomas", langSel == null) { langSel = null } }
                    items(langs) { l -> Chip(l, langSel == l) { langSel = l } }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    item { Chip("Foil y normal", foilSel == "all") { foilSel = "all" } }
                    item { Chip("Solo foil", foilSel == "foil") { foilSel = "foil" } }
                    item { Chip("Solo normal", foilSel == "normal") { foilSel = "normal" } }
                }
                // ---- posición para las cartas de este filtro
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Posición: ", style = MaterialTheme.typography.bodySmall)
                    ChipRow(
                        listOf("1" to "1.ª", "2" to "2.ª", "3" to "3.ª", "4" to "4.ª"),
                        if (positions.size == 1) positions.first().toString() else "", compact = true,
                    ) { v ->
                        val n = v.toInt()
                        filtered.forEach { it.pos = n }
                        // las que ahora queden con cambio grande se desmarcan para revisarlas
                        excluded = excluded + filtered.filter { it.big }.map { it.item.id }
                    }
                }
                Text(
                    "La posición se aplica a las cartas del idioma y tipo elegidos. Toca una carta para ver sus ofertas.",
                    color = Muted, style = MaterialTheme.typography.labelSmall,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    item { Chip("Todas ${p.size}", view == "all") { view = "all" } }
                    item { Chip("Suben", view == "up") { view = "up" } }
                    item { Chip("Bajan", view == "down") { view = "down" } }
                    if (bigCount > 0) item { Chip("⚠ Grandes $bigCount", view == "big") { view = "big" } }
                }
                Row {
                    TextButton(onClick = { excluded = excluded - shown.map { it.item.id }.toSet() }) { Text("Marcar estas") }
                    TextButton(onClick = { excluded = excluded + shown.map { it.item.id } }) { Text("Desmarcar estas") }
                }
                if (shown.isEmpty()) Text("Nada que cambiar con este filtro.", color = Muted)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { it.item.id }) { x ->
                        val on = x.item.id !in excluded
                        val toggle = { excluded = if (on) excluded + x.item.id else excluded - x.item.id }
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { detail = x }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = { toggle() })
                            CtThumb(x.item, Modifier.width(48.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(x.item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                Text(
                                    (CardTrader.meta[x.item.blueprintId]?.code?.uppercase()?.ifBlank { null }?.let { "$it · " } ?: "") +
                                        details(x.item) + " · x${x.item.quantity} · ${x.pos}.ª",
                                    color = Muted, fontSize = 10.sp, maxLines = 1,
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (x.big) Text("⚠ ", color = Amber, fontSize = 12.sp)
                                    Text(euros(x.item.priceCents), color = Muted, fontSize = 12.sp, textDecoration = TextDecoration.LineThrough)
                                    Text("  →  ", fontSize = 12.sp)
                                    Text(
                                        euros(x.newCents), fontWeight = FontWeight.Bold, fontSize = 13.sp,
                                        color = if (x.newCents > x.item.priceCents) Up else Down,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            // Solo se aplican las marcadas de la lista que estás viendo (filtros incluidos)
            val toApply = shown.filter { it.item.id !in excluded }
            TextButton(enabled = toApply.isNotEmpty(), onClick = { onApply(toApply) }) {
                Text("Aplicar ${toApply.size}" + when (view) { "up" -> " que suben"; "down" -> " que bajan"; "big" -> " grandes"; else -> "" })
            }
        },
        dismissButton = { TextButton(onClick = { onDismiss(excluded) }) { Text("Cerrar (se guarda)") } },
    )
}

// ===================================================================== Editar un producto del stock

@Composable
fun CtItemDialog(vm: AppViewModel, item: CardTrader.StockItem, suggested: Long? = null, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var price by remember { mutableStateOf(centsText(suggested ?: item.priceCents)) }
    var qty by remember { mutableStateOf(item.quantity.toString()) }
    var offers by remember { mutableStateOf<List<CardTrader.Offer>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    // Ajuste solo para esta carta, sobre el precio base (el actual o el de la posición elegida)
    var floorState by remember { mutableStateOf<Long?>(null) }
    var base by remember { mutableStateOf(suggested ?: item.priceCents) }
    var pct by remember { mutableStateOf(false) }
    var adj by remember { mutableStateOf(0) }          // céntimos o puntos de %
    fun adjusted(b: Long): Long =
        maxOf(1L, if (pct) Math.round(b * (100 + adj) / 100.0) else b + adj)
    fun setBase(b: Long) { base = b; price = centsText(adjusted(b)) }

    val lang = CardTrader.languageNameOf(item.language)
    val cond = CardTrader.conditionCodeOf(item.condition)
    val comparable = offers?.let { CardTrader.comparable(it, lang, cond, vm.ctUserId, vm.ctZero, vm.ctStrictLang, item.foil) }.orEmpty()

    LaunchedEffect(item.id) {
        offers = try {
            CardTrader.offers(vm.ctToken, item.blueprintId, item.foil)
        } catch (e: Exception) {
            error = e.message; emptyList()
        }
    }

    fun save() {
        val p = parseEuros(price)
        val q = qty.trim().toIntOrNull()
        if (p == null || q == null || q < 0) { error = "Pon un precio y una cantidad válidos"; return }
        scope.launch {
            busy = true; error = null
            try {
                if (q == 0) CardTrader.delete(vm.ctToken, item.id) else CardTrader.update(vm.ctToken, item.id, p, q)
                vm.ctStock = if (q == 0) vm.ctStock?.filter { it.id != item.id }
                else vm.ctStock?.map { s -> if (s.id == item.id) s.copy(priceCents = Math.round(p * 100), quantity = q) else s }
                onDismiss()
            } catch (e: Exception) {
                error = e.message ?: "No se pudo guardar"
            }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row {
                    CtThumb(item, Modifier.width(120.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        CardTrader.meta[item.blueprintId]?.expansion?.ifBlank { null }?.let {
                            Text(it, color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(details(item), color = Muted, style = MaterialTheme.typography.bodySmall)
                        Pad(4)
                        Text("Ahora: ${euros(item.priceCents)} · x${item.quantity}", color = Amber)
                        suggested?.let { Text("Autoprecio propone: ${euros(it)}", color = Muted, style = MaterialTheme.typography.bodySmall) }
                        // Tendencia de Cardmarket (foil o normal) como referencia
                        var trend by remember(item.id) { mutableStateOf<Long?>(null) }
                        LaunchedEffect(item.id) { trend = runCatching { CardTrader.trendCents(vm.ctToken, item) }.getOrNull() }
                        val median = offers?.let { vm.ctMedian(it, lang, cond, item.foil) }
                        trend?.let { t -> Text("Tendencia Cardmarket: ${euros(t)}", color = Muted, style = MaterialTheme.typography.bodySmall) }
                        median?.let { m -> Text("Precio típico en CardTrader: ${euros(m)}", color = Muted, style = MaterialTheme.typography.bodySmall) }
                        val fl = if (!vm.ctTrendOn) null else listOfNotNull(trend?.let { it * vm.ctTrendPct / 100 }, median).maxOrNull()
                        fl?.let { Text("Suelo (el mayor): ${euros(it)}", color = Amber, style = MaterialTheme.typography.bodySmall) }
                        floorState = fl
                    }
                }
                Pad(8)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(price, { price = it }, singleLine = true, label = { Text("Precio (€)") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(qty, { qty = it }, singleLine = true, label = { Text("Cantidad") }, modifier = Modifier.weight(0.8f))
                }
                Row {
                    TextButton(onClick = { qty = ((qty.toIntOrNull() ?: 0) - 1).coerceAtLeast(0).toString() }) { Text("− 1") }
                    TextButton(onClick = { qty = ((qty.toIntOrNull() ?: 0) + 1).toString() }) { Text("+ 1") }
                }
                Text("Precios del mercado", fontWeight = FontWeight.Bold)
                when {
                    offers == null -> Text("Mirando ofertas…", color = Muted, style = MaterialTheme.typography.bodySmall)
                    comparable.isEmpty() -> Text("Sin ofertas de otros vendedores", color = Muted, style = MaterialTheme.typography.bodySmall)
                    else -> {
                        PositionChips(comparable) { i -> vm.ctSuggest(offers.orEmpty(), lang, cond, i + 1, item.foil)?.let { c -> setBase(c) } }
                        val rule = if (vm.ctRulesOn) vm.ctRuleFor(item.priceCents) else null
                        TextButton(onClick = {
                            val s = if (vm.ctRulesOn) vm.ctAutoPrice(offers.orEmpty(), lang, cond, item.priceCents, item.foil)
                            else vm.ctSuggest(offers.orEmpty(), lang, cond, foil = item.foil)
                            val floor = floorState
                            if (s != null && floor != null && s < floor && s < item.priceCents)
                                error = "El autoprecio (${euros(s)}) queda por debajo de la tendencia de Cardmarket: no se cambia"
                            else if (s != null) setBase(s) else error = "La regla de este tramo no permite cambiar el precio"
                        }) {
                            Text(
                                if (vm.ctRulesOn) rule?.let { "Autoprecio (tramo: ${it.position}.ª, ${modeLabel(it.mode)})" } ?: "Sin regla para este precio"
                                else "Autoprecio (${vm.ctPosition}.ª posición)"
                            )
                        }
                    }
                }
                Pad(4)
                Text("Ajuste solo para esta carta", fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChipRow(listOf("eur" to "Céntimos", "pct" to "%"), if (pct) "pct" else "eur", compact = true) {
                        pct = it == "pct"; adj = 0; price = centsText(adjusted(base))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { adj -= 1; price = centsText(adjusted(base)) }) { Text("−") }
                    Text(
                        when {
                            adj == 0 -> "Sin ajuste"
                            pct -> (if (adj > 0) "+" else "") + "$adj %"
                            else -> (if (adj > 0) "+" else "−") + formatPrice(kotlin.math.abs(adj) / 100.0, "EUR")
                        },
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                        color = if (adj > 0) Up else if (adj < 0) Down else Muted,
                    )
                    OutlinedButton(onClick = { adj += 1; price = centsText(adjusted(base)) }) { Text("+") }
                }
                Text(
                    "Base ${euros(base)} → ${euros(adjusted(base))}. La base es el precio actual o el de la posición que toques.",
                    color = Muted, style = MaterialTheme.typography.labelSmall,
                )
                error?.let { Text(it, color = Down) }
                TextButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("Eliminar de CardTrader", color = Down) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = { save() }) { Text(if (busy) "Guardando…" else "Guardar") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancelar") } },
    )

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Eliminar de CardTrader?") },
            text = { Text("Se quitará ${item.name} (${item.quantity} uds.) de tu inventario de CardTrader. No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        busy = true; error = null
                        try {
                            CardTrader.delete(vm.ctToken, item.id)
                            vm.ctStock = vm.ctStock?.filter { it.id != item.id }
                            onDismiss()
                        } catch (e: Exception) {
                            error = e.message ?: "No se pudo eliminar"
                        }
                        busy = false
                    }
                }) { Text("Eliminar", color = Down) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

/** Las 4 ofertas más baratas; al tocar una, te pones justo por debajo. */
@Composable
private fun PositionChips(offers: List<CardTrader.Offer>, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val sane = CardTrader.saneLevels(offers).size
        CardTrader.levels(offers).take(4).forEachIndexed { i, (cents, sellers) ->
            // Precio disparatado (salto de más del doble): en rojo; no cuenta como posición
            val absurd = i >= sane
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (absurd) Down.copy(alpha = 0.18f) else Panel2)
                    .clickable { onPick(i) }.padding(horizontal = 2.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (absurd) "⚠ absurdo" else "${i + 1}.º" + if (sellers > 1) " ($sellers)" else "",
                    color = if (absurd) Down else Muted, fontSize = 10.sp, maxLines = 1, softWrap = false,
                )
                Text(euros(cents), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                    color = if (absurd) Down else Color.Unspecified)
            }
        }
    }
    Text(
        "Toca una posición para quedarte en ella (justo por debajo de ese precio)." +
            if (CardTrader.saneLevels(offers).size < CardTrader.levels(offers).size)
                " Los precios en rojo son absurdos: se ignoran y se iguala el último precio normal." else "",
        color = Muted, style = MaterialTheme.typography.labelSmall,
    )
}

// ===================================================================== Subir cartas

private class UpItem(val entry: CollectionEntry) {
    var bp by mutableStateOf<CardTrader.Bp?>(null)
    var offers by mutableStateOf<List<CardTrader.Offer>>(emptyList())
    var priceText by mutableStateOf("")
    var state by mutableStateOf("loading")   // loading | ready | notfound | uploaded | error
    var message by mutableStateOf("")
    var include by mutableStateOf(true)
}

/** Sube cartas a CardTrader mostrando las ofertas más baratas y dejando elegir el precio de cada una. */
@Composable
fun CtUploadDialog(
    vm: AppViewModel, entries: List<CollectionEntry>,
    onUploaded: (List<CollectionEntry>) -> Unit = {}, onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val rows = remember { androidx.compose.runtime.mutableStateListOf<UpItem>().apply { addAll(entries.map { UpItem(it) }) } }
    var autoMsg by remember { mutableStateOf<String?>(null) }

    fun autoprice() {
        var n = 0
        for (r in rows) if (r.include && r.state == "ready") {
            vm.ctSuggest(r.offers, r.entry.language, r.entry.condition, foil = r.entry.foil)?.let { r.priceText = centsText(it); n++ }
        }
        autoMsg = "Autoprecio aplicado a $n (${if (vm.ctZero) "Zero" else "todos"}, ${vm.ctPosition}.ª posición)"
    }
    var uploading by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<String?>(null) }
    var fatal by remember { mutableStateOf<String?>(null) }

    /** Busca la carta en CardTrader y sus ofertas. Devuelve false si el error es del token (hay que parar). */
    suspend fun loadRow(it: UpItem): Boolean {
            val e = it.entry
            it.state = "loading"; it.message = ""
            try {
                val bp = CardTrader.blueprint(vm.ctToken, e.card)
                if (bp == null) {
                    it.state = "notfound"; it.include = false
                } else {
                    it.bp = bp
                    it.offers = CardTrader.offers(vm.ctToken, bp.id, e.foil)
                    val s = vm.ctSuggest(it.offers, e.language, e.condition, foil = e.foil)
                    if (s != null) it.priceText = centsText(s)
                    else if (e.card.currency == "EUR" && e.card.price != null) it.priceText = String.format(Locale.US, "%.2f", e.card.price)
                    it.state = "ready"
                }
            } catch (ex: Exception) {
                it.state = "error"; it.message = ex.message ?: "Error"; it.include = false
                if (ex.message?.contains("Token") == true) { fatal = ex.message; return false }
            }
            return true
    }
    var retrying by remember { mutableStateOf(false) }
    fun retryFailed() {
        scope.launch {
            retrying = true
            for (r in rows.filter { it.state == "error" }) {
                if (!loadRow(r)) break
                if (r.state == "ready") r.include = true
                delay(150)
            }
            retrying = false
        }
    }

    LaunchedEffect(Unit) {
        if (vm.ctToken.isBlank()) return@LaunchedEffect
        for (it in rows) {
            if (!loadRow(it)) break
            delay(150)
        }
    }

    fun upload() {
        scope.launch {
            uploading = true
            var ok = 0
            var bad = 0
            val session = System.currentTimeMillis()
            for (it in rows) {
                if (!it.include || it.state != "ready") continue
                val price = parseEuros(it.priceText)
                val bp = it.bp
                if (price == null || bp == null) { it.state = "error"; it.message = "Pon un precio válido"; bad++; continue }
                try {
                    val (warn, pid) = CardTrader.createWithId(
                        vm.ctToken, bp, it.entry.card.game, price, it.entry.quantity,
                        it.entry.condition, it.entry.language, it.entry.foil,
                    )
                    it.state = "uploaded"; it.message = warn
                    CtUploadHistory.add(CtUpload(
                        System.currentTimeMillis(), it.entry.card.name, it.entry.card.setCode, it.entry.card.number,
                        it.entry.quantity, price, it.entry.language, it.entry.condition, it.entry.foil, warn,
                        session = session, productId = pid, blueprintId = bp.id, bpName = bp.name,
                        binderId = it.entry.binderId, card = it.entry.card.toJson().toString(),
                    ))
                    ok++
                } catch (ex: Exception) {
                    it.state = "error"; it.message = ex.message ?: "Error"; bad++
                }
                delay(150)
            }
            uploading = false
            val done = rows.filter { it.state == "uploaded" }
            if (done.isNotEmpty()) {
                vm.ctStock = null   // se recarga al abrir el stock
                onUploaded(done.map { it.entry })
                rows.removeAll(done)
                rows.forEach { if (it.state == "ready") it.include = false }
            }
            summary = "Subidas: $ok (quitadas del lote)" + (if (bad > 0) " · con error: $bad" else "") +
                if (rows.isNotEmpty()) ". Quedan ${rows.size}: marca las que quieras subir o cierra para seguir escaneando." else ""
        }
    }

    val readyCount = rows.count { it.include && it.state == "ready" }
    val loadingCount = rows.count { it.state == "loading" }

    AlertDialog(
        onDismissRequest = { if (!uploading) onDismiss() },
        title = { Text("Subir a CardTrader (${rows.size})") },
        text = {
            if (vm.ctToken.isBlank()) {
                Column {
                    Text("Primero conecta tu cuenta de CardTrader con tu token.")
                    TextButton(onClick = { vm.showCt = true; onDismiss() }) { Text("Conectar con CardTrader") }
                }
            } else Column {
                if (loadingCount > 0) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
                    Text("Buscando cartas y precios… faltan $loadingCount", color = Amber, style = MaterialTheme.typography.bodySmall)
                }
                fatal?.let { Text(it, color = Down) }
                summary?.let { Text(it, color = Up, fontWeight = FontWeight.Bold) }
                val selectable = rows.filter { it.state == "ready" }
                // Tres botones del mismo ancho: el texto se ajusta para que quepan en cualquier móvil
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val all = selectable.isNotEmpty() && selectable.all { it.include }
                    val pad = PaddingValues(horizontal = 2.dp, vertical = 4.dp)
                    TextButton(enabled = !uploading && selectable.isNotEmpty(), onClick = { selectable.forEach { it.include = !all } },
                        contentPadding = pad, modifier = Modifier.weight(1.2f)) {
                        Text(if (all) "Desmarcar todo" else "Marcar todo", maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = MaterialTheme.typography.labelLarge)
                    }
                    TextButton(enabled = !uploading && readyCount > 0, onClick = { autoprice() }, contentPadding = pad, modifier = Modifier.weight(1f)) {
                        Text("Autoprecio", maxLines = 1, style = MaterialTheme.typography.labelLarge)
                    }
                    TextButton(enabled = !uploading, onClick = { vm.showCtAuto = true }, contentPadding = pad, modifier = Modifier.weight(0.9f)) {
                        Text("Ajustes", maxLines = 1, style = MaterialTheme.typography.labelLarge)
                    }
                }
                autoMsg?.let { Text(it, color = Muted, style = MaterialTheme.typography.labelSmall) }
                val failedN = rows.count { it.state == "error" }
                if (failedN > 0) TextButton(enabled = !uploading && !retrying, onClick = { retryFailed() }) {
                    Text(if (retrying) "Reintentando…" else "🔄 Reintentar las que dieron error ($failedN)", color = Amber)
                }
                if (rows.isEmpty()) Text("No quedan cartas por subir.", color = Muted)
                LazyColumn(Modifier.heightIn(max = 600.dp)) {
                    items(rows, key = { it.entry.id }) { row -> UpRow(vm, row, enabled = !uploading) }
                }
            }
        },
        confirmButton = {
            if (vm.ctToken.isNotBlank()) {
                TextButton(enabled = readyCount > 0 && !uploading, onClick = { upload() }) {
                    Text(if (uploading) "Subiendo…" else "Subir $readyCount")
                }
            }
        },
        dismissButton = { TextButton(enabled = !uploading, onClick = onDismiss) { Text("Cerrar y seguir") } },
    )
}

@Composable
private fun UpRow(vm: AppViewModel, it: UpItem, enabled: Boolean) {
    val e = it.entry
    val comparable = CardTrader.comparable(it.offers, e.language, e.condition, vm.ctUserId, vm.ctZero, vm.ctStrictLang, e.foil)
    var compare by remember { mutableStateOf(false) }
    var pickOther by remember { mutableStateOf(false) }
    if (pickOther) CtPickDialog(vm, it) { pickOther = false }
    if (compare) CtCompareDialog(vm, it, enabled, onOther = { compare = false; pickOther = true }) { compare = false }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        // Imagen grande; al tocarla se compara con la versión que se va a subir a CardTrader
        AsyncImage(
            e.card.imageUrl, e.card.name, contentScale = ContentScale.Crop,
            modifier = Modifier.width(104.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(8.dp)).background(Panel2)
                .then(if (it.include && it.state == "ready") Modifier.border(2.dp, Amber, RoundedCornerShape(8.dp)) else Modifier)
                .clickable { compare = true },
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${e.quantity}× ${e.card.name}", fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Checkbox(checked = it.include, onCheckedChange = { v -> it.include = v }, enabled = enabled && it.state == "ready")
            }
            Text(
                listOf(e.card.setCode.uppercase().ifBlank { e.card.setName }, e.card.number, languageLabel(e.language), e.condition, if (e.foil) "Foil" else "")
                    .filter { s -> s.isNotBlank() }.joinToString(" · "),
                color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            it.bp?.let { bp ->
                if (bp.name != e.card.name || bp.number.isNotBlank()) Text(
                    "En CardTrader: ${bp.name}" + (if (bp.number.isNotBlank()) " · #${bp.number}" else ""),
                    color = if (bp.name.contains("(")) Amber else Muted, style = MaterialTheme.typography.labelSmall, maxLines = 2,
                )
            }
            when (it.state) {
                "loading" -> Text("Buscando…", color = Muted, style = MaterialTheme.typography.bodySmall)
                "notfound" -> {
                    Text("No encontrada sola en CardTrader", color = Down, style = MaterialTheme.typography.bodySmall)
                    var pick by remember { mutableStateOf(false) }
                    TextButton(enabled = enabled, onClick = { pick = true }, contentPadding = PaddingValues(0.dp)) { Text("Elegir la versión a mano…") }
                    if (pick) CtPickDialog(vm, it) { pick = false }
                }
                "error" -> Text(it.message, color = Down, style = MaterialTheme.typography.bodySmall)
                "uploaded" -> Text("✓ Subida" + if (it.message.isNotBlank()) " (con avisos)" else "", color = Up, style = MaterialTheme.typography.bodySmall)
                else -> {
                    if (comparable.isEmpty()) Text("Sin ofertas de otros vendedores", color = Muted, style = MaterialTheme.typography.bodySmall)
                    else PositionChips(comparable) { i -> vm.ctSuggest(it.offers, e.language, e.condition, i + 1, e.foil)?.let { c -> it.priceText = centsText(c) } }
                    OutlinedTextField(
                        it.priceText, { v -> it.priceText = v }, singleLine = true, enabled = enabled,
                        label = { Text("Precio (€)") }, modifier = Modifier.width(140.dp),
                    )
                }
            }
        }
    }
}


// ===================================================================== Editor de reglas por tramos

fun modeLabel(m: String) = when (m) { "down" -> "solo bajar"; "up" -> "solo subir"; else -> "sube y baja" }

private class RuleDraft(from: String, to: String, position: Int, mode: String, enabled: Boolean) {
    var from by mutableStateOf(from)
    var to by mutableStateOf(to)
    var position by mutableStateOf(position)
    var mode by mutableStateOf(mode)
    var enabled by mutableStateOf(enabled)

    fun toRule(): CtRule? {
        val f = from.replace(',', '.').toDoubleOrNull() ?: return null
        val t = to.replace(',', '.').toDoubleOrNull() ?: return null
        if (t < f) return null
        return CtRule(Math.round(f * 100), Math.round(t * 100), position, mode, enabled)
    }

    companion object {
        fun of(r: CtRule) = RuleDraft(centsText(r.fromCents), centsText(r.toCents), r.position, r.mode, r.enabled)
    }
}

@Composable
private fun RuleEditor(r: RuleDraft, onDelete: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(Panel2).padding(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = r.enabled, onCheckedChange = { r.enabled = it })
            Text(if (r.enabled) "Activa" else "No se aplica", color = if (r.enabled) Up else Muted, modifier = Modifier.weight(1f))
            TextButton(onClick = onDelete) { Text("Quitar", color = Down) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(r.from, { r.from = it }, singleLine = true, label = { Text("De €") }, modifier = Modifier.weight(1f))
            OutlinedTextField(r.to, { r.to = it }, singleLine = true, label = { Text("a €") }, modifier = Modifier.weight(1f))
        }
        Text("Posición", color = Muted, style = MaterialTheme.typography.labelSmall)
        ChipRow(listOf("1" to "1.ª", "2" to "2.ª", "3" to "3.ª", "4" to "4.ª"), r.position.toString(), compact = true) { r.position = it.toInt() }
        Pad(2)
        ChipRow(listOf("both" to "Sube y baja", "down" to "Solo bajar", "up" to "Solo subir"), r.mode, compact = true) { r.mode = it }
    }
}


/** Lista las versiones de CardTrader con el mismo nombre para elegir la buena a mano. */
@Composable
private fun CtPickDialog(vm: AppViewModel, row: UpItem, onDismiss: () -> Unit) {
    val e = row.entry
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<CardTrader.Bp>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        list = try { CardTrader.alternatives(vm.ctToken, e.card) } catch (ex: Exception) { err = ex.message; emptyList() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Cuál es en CardTrader?") },
        text = {
            Column {
                Text("Tu carta: ${e.card.setCode.uppercase()} · ${e.card.number}" + if (e.foil) " · Foil" else "",
                    color = Muted, style = MaterialTheme.typography.labelSmall)
                when {
                    list == null -> Text("Buscando versiones…", color = Muted)
                    list!!.isEmpty() -> Text(err ?: "CardTrader no tiene ninguna carta con ese nombre en ediciones parecidas.", color = Down)
                }
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list ?: emptyList(), key = { it.id }) { bp ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                onDismiss()
                                row.bp = bp; row.state = "loading"
                                scope.launch {
                                    try {
                                        row.offers = CardTrader.offers(vm.ctToken, bp.id, e.foil)
                                        vm.ctSuggest(row.offers, e.language, e.condition, foil = e.foil)?.let { c -> row.priceText = centsText(c) }
                                        row.state = "ready"; row.include = true
                                    } catch (ex: Exception) { row.state = "error"; row.message = ex.message ?: "Error" }
                                }
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(bp.imageUrl.ifBlank { null }, bp.name, contentScale = ContentScale.Crop,
                                modifier = Modifier.width(56.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(5.dp)).background(Panel2))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(bp.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOf(bp.expCode.uppercase(), bp.number.ifBlank { "sin número" }).filter { it.isNotBlank() }.joinToString(" · "),
                                    color = Muted, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}


// ===================================================================== Pedidos

private fun orderStateLabel(s: String) = when (s) {
    "paid" -> "Pagado · por enviar"
    "hub_pending" -> "Pendiente (Zero)"
    "sent" -> "Enviado"
    "arrived" -> "Recibido"
    "done" -> "Completado"
    "request_for_cancel" -> "Cancelación pedida"
    "canceled" -> "Cancelado"
    "lost" -> "Perdido"
    else -> s
}

/** Pedidos de CardTrader como vendedor: ver las cartas de cada uno, ir marcándolas al prepararlo, poner seguimiento y enviarlo. */
@Composable
fun CtOrdersDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("ct_orders", android.content.Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf("paid") }   // paid | sent | all
    var kind by remember { mutableStateOf(prefs.getString("kind", "zero") ?: "zero") }   // zero | single
    var orders by remember { mutableStateOf<List<CardTrader.Order>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<Long?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val picked = remember { androidx.compose.runtime.mutableStateMapOf<Long, Boolean>() }
    fun isPicked(id: Long) = picked[id] ?: prefs.getBoolean("p$id", false)
    fun setPicked(id: Long, v: Boolean) { picked[id] = v; prefs.edit().putBoolean("p$id", v).apply() }
    LaunchedEffect(filter, tick) {
        orders = null; error = null
        try {
            orders = when (filter) {
                "paid" -> CardTrader.orders(vm.ctToken, "paid") + CardTrader.orders(vm.ctToken, "hub_pending")
                "sent" -> CardTrader.orders(vm.ctToken, "sent")
                else -> CardTrader.orders(vm.ctToken, null)
            }.distinctBy { it.id }.sortedByDescending { it.paidAt }
        } catch (e: Exception) { error = e.message ?: "Error"; orders = emptyList() }
        // Fotos de las cartas vendidas que ya no están en el stock
        orders?.let { l -> runCatching { CardTrader.loadOrderImages(vm.ctToken, l.flatMap { it.items }) } }
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val act = ctx as? android.app.Activity
            val density = androidx.compose.ui.platform.LocalDensity.current
            val nav = act?.window?.decorView?.let { androidx.core.view.ViewCompat.getRootWindowInsets(it) }
                ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            Column(Modifier.fillMaxSize().padding(
                top = with(density) { (nav?.top ?: 0).toDp() } + 8.dp, bottom = with(density) { (nav?.bottom ?: 0).toDp() }.coerceAtLeast(48.dp) + 8.dp,
            )) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "Cerrar") }
                    Text("Mis pedidos", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { tick++ }) { Icon(Icons.Default.Refresh, "Recargar") }
                }
                // CardTrader Zero e individuales por separado
                val all = orders ?: emptyList()
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("zero" to "CardTrader Zero", "single" to "Individuales").forEach { (k, t) ->
                        // Zero: se cuentan envíos (uno por día), no pedidos sueltos de cada comprador
                        val n = if (k == "zero") all.filter { it.zero }.map { CardTrader.localDay(it.paidAt) }.distinct().size
                            else all.count { !it.zero }
                        val sel = kind == k
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (sel) Amber else Panel)
                                .clickable { kind = k; prefs.edit().putString("kind", k).apply() }.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text("$t ($n)", color = if (sel) Color.Black else Color.White, fontWeight = FontWeight.Bold) }
                    }
                }
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Por enviar", filter == "paid") { filter = "paid" }
                    Chip("Enviados", filter == "sent") { filter = "sent" }
                    Chip("Todos", filter == "all") { filter = "all" }
                }
                Pad(4)
                error?.let { Text(it, color = Down, modifier = Modifier.padding(horizontal = 16.dp)) }
                // Zero: en el orden de CardTrader Zero (nº de paquete, de menor a mayor); individuales: los más recientes primero
                fun packNum(o: CardTrader.Order) = Regex("""\d+""").findAll(o.packing).lastOrNull()?.value?.toLongOrNull() ?: Long.MAX_VALUE
                val list = orders?.filter { it.zero == (kind == "zero") }?.let { l ->
                    if (kind == "zero") l.sortedWith(compareBy<CardTrader.Order> { packNum(it) }.thenBy { it.paidAt }) else l.sortedByDescending { it.paidAt }
                }
                if (list == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = Amber)
                    Text("Cargando pedidos…", color = Muted, modifier = Modifier.padding(16.dp))
                } else if (list.isEmpty() && error == null) {
                    Text(if (filter == "paid") "No tienes pedidos ${if (kind == "zero") "de Zero" else "individuales"} por enviar. 🎉" else "No hay pedidos.",
                        color = Muted, modifier = Modifier.padding(16.dp))
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    // CardTrader Zero: un envío por día con todas las cartas juntas, como en la web
                    if (kind == "zero") {
                        val days = (list ?: emptyList()).groupBy { CardTrader.localDay(it.paidAt) }.toSortedMap(compareByDescending { it })
                        items(days.keys.toList(), key = { "day$it" }) { day ->
                            ZeroDay(vm, day, days[day].orEmpty(), ::isPicked, ::setPicked) { tick++ }
                        }
                        return@LazyColumn
                    }
                    items(list ?: emptyList(), key = { it.id }) { o ->
                        val done = o.items.count { isPicked(it.id) }
                        val expanded = open == o.id
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(Panel)
                                .clickable { open = if (expanded) null else o.id }.padding(12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    if (o.zero && o.packing.isNotBlank()) Text("📦 ${o.packing}", fontWeight = FontWeight.Bold, color = Amber,
                                        style = MaterialTheme.typography.titleMedium)
                                    Text(o.code.ifBlank { "#" + o.id }, fontWeight = if (o.zero) FontWeight.Normal else FontWeight.Bold)
                                    Text(listOf(o.buyer, o.paidAt.take(10), orderStateLabel(o.state)).filter { it.isNotBlank() }.joinToString(" · "),
                                        color = Muted, style = MaterialTheme.typography.bodySmall)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(o.total, color = Amber, fontWeight = FontWeight.Bold)
                                    Text("${o.items.sumOf { it.quantity }} cartas · $done/${o.items.size} ✓",
                                        color = if (done == o.items.size && o.items.isNotEmpty()) Up else Muted, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (expanded) {
                                Pad(8)
                                if (o.zero && o.packing.isNotBlank()) Text("Nº de paquete (Zero): ${o.packing}", fontWeight = FontWeight.Bold, color = Amber)
                                if (!o.zero && o.address.isNotBlank()) {
                                    Text("Enviar a:", color = Muted, style = MaterialTheme.typography.labelSmall)
                                    Text(o.address, style = MaterialTheme.typography.bodySmall)
                                }
                                if (o.shipping.isNotBlank()) Text("Envío: ${o.shipping}" + (if (o.tracked) " (con seguimiento)" else "") +
                                    (if (o.tracking.isNotBlank()) " · ${o.tracking}" else ""), color = Muted, style = MaterialTheme.typography.bodySmall)
                                Pad(6)
                                Text("Toca cada carta cuando la tengas preparada:", color = Muted, style = MaterialTheme.typography.labelSmall)
                                o.items.forEach { it2 ->
                                    val ok = isPicked(it2.id)
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp))
                                            .background(if (ok) Up.copy(alpha = 0.18f) else Panel2).clickable { setPicked(it2.id, !ok) }.padding(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val img = CardTrader.meta[it2.blueprintId]?.image?.ifBlank { null }
                                            ?: it2.scryfallId.takeIf { it.length > 2 }?.let { "https://cards.scryfall.io/small/front/${it[0]}/${it[1]}/$it.jpg" }
                                        AsyncImage(img, it2.name, contentScale = ContentScale.Crop,
                                            modifier = Modifier.width(44.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(4.dp)).background(Panel))
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text("${it2.quantity}× ${it2.name}", fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                textDecoration = if (ok) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                                            Text(listOf(it2.expansion, it2.props).filter { it.isNotBlank() }.joinToString(" · "),
                                                color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                                            if (it2.description.isNotBlank()) Text(it2.description, color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        }
                                        Text(it2.priceText.ifBlank { if (it2.priceCents > 0) euros(it2.priceCents) else "" }, color = Amber, style = MaterialTheme.typography.labelMedium)
                                        Checkbox(checked = ok, onCheckedChange = { v -> setPicked(it2.id, v) })
                                    }
                                }
                                if (o.state == "paid" || o.state == "hub_pending") {
                                    var tracking by remember(o.id) { mutableStateOf(o.tracking) }
                                    var busy by remember(o.id) { mutableStateOf<String?>(null) }
                                    var confirmShip by remember(o.id) { mutableStateOf(false) }
                                    Pad(8)
                                    OutlinedTextField(tracking, { tracking = it.trim() }, singleLine = true,
                                        label = { Text(if (o.zero) "Código de seguimiento (obligatorio en Zero)" else "Código de seguimiento (opcional)") },
                                        modifier = Modifier.fillMaxWidth())
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                                        OutlinedButton(enabled = busy == null && tracking.isNotBlank(), onClick = {
                                            busy = "Guardando…"
                                            scope.launch {
                                                busy = try { CardTrader.setTracking(vm.ctToken, o.id, tracking); "✓ Seguimiento guardado" } catch (e: Exception) { e.message }
                                                delay(1500); busy = null
                                            }
                                        }) { Text("Guardar seguimiento") }
                                        Button(enabled = busy == null, onClick = { confirmShip = true },
                                            colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) { Text("Marcar enviado") }
                                    }
                                    busy?.let { Text(it, color = Amber, style = MaterialTheme.typography.bodySmall) }
                                    if (confirmShip) AlertDialog(
                                        onDismissRequest = { confirmShip = false },
                                        title = { Text("¿Marcar como enviado?") },
                                        text = { Text("Se avisará al comprador en CardTrader de que el pedido ${o.code} está enviado." +
                                            (if (done < o.items.size) "\n\nOjo: has marcado $done de ${o.items.size} cartas como preparadas." else "")) },
                                        confirmButton = { TextButton(onClick = {
                                            confirmShip = false; busy = "Enviando…"
                                            scope.launch {
                                                try {
                                                    if (tracking.isNotBlank() && tracking != o.tracking) CardTrader.setTracking(vm.ctToken, o.id, tracking)
                                                    CardTrader.ship(vm.ctToken, o.id)
                                                    busy = null; tick++
                                                } catch (e: Exception) { busy = e.message ?: "Error" }
                                            }
                                        }) { Text("Enviado") } },
                                        dismissButton = { TextButton(onClick = { confirmShip = false }) { Text("Cancelar") } },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


private fun rarityRank(r: String) = when (r.lowercase().take(1)) { "m" -> 0; "r" -> 1; "u" -> 2; "c" -> 3; else -> 4 }
private fun numKey(n: String) = Regex("""\d+""").find(n)?.value?.toIntOrNull() ?: Int.MAX_VALUE

/** Un envío de CardTrader Zero (todos los pedidos de un día): cartas juntas, ordenadas como en la web y con filas iguales unidas. */
@Composable
private fun ZeroDay(
    vm: AppViewModel, day: String, orders: List<CardTrader.Order>,
    isPicked: (Long) -> Boolean, setPicked: (Long, Boolean) -> Unit, reload: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var merge by remember { mutableStateOf(true) }
    var sort by remember { mutableStateOf("set") }   // set | rarity | number | name
    data class PickRow(val ids: List<Long>, val item: CardTrader.OrderItem, val qty: Int)
    val all = orders.flatMap { it.items }
    val rows = (if (merge) all.groupBy { Triple(it.blueprintId, it.props, it.number) }.values.map { g -> PickRow(g.map { it.id }, g.first(), g.sumOf { it.quantity }) }
        else all.map { PickRow(listOf(it.id), it, it.quantity) }).sortedWith(
        when (sort) {
            "rarity" -> compareBy<PickRow>({ rarityRank(it.item.rarity) }, { it.item.expansion }, { numKey(it.item.number) })
            "number" -> compareBy<PickRow>({ numKey(it.item.number) }, { it.item.expansion })
            "name" -> compareBy<PickRow>({ it.item.name })
            else -> compareBy<PickRow>({ it.item.expansion.lowercase() }, { rarityRank(it.item.rarity) }, { numKey(it.item.number) })
        })
    val cards = all.sumOf { it.quantity }
    val doneCards = rows.filter { r -> r.ids.all(isPicked) }.sumOf { it.qty }
    val total = all.sumOf { it.priceCents * it.quantity }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(Panel)
            .clickable { open = !open }.padding(12.dp),
    ) {
        // Como en la web: CARDTRADER ZERO · creado 23 dic · cantidad · valor
        val dayText = runCatching {
            val d = java.time.LocalDate.parse(day)
            "${d.dayOfMonth} " + listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")[d.monthValue - 1]
        }.getOrDefault(day)
        val states = orders.map { it.state }.distinct()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("CARDTRADER", color = Muted, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
                Text("ZERO", fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleLarge, color = Color(0xFF7FB7D6))
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 12.dp)) {
                Text("creado", color = Muted, style = MaterialTheme.typography.labelSmall)
                Text(dayText, fontWeight = FontWeight.SemiBold)
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 12.dp)) {
                Text("cant.", color = Muted, style = MaterialTheme.typography.labelSmall)
                Text("$cards", fontWeight = FontWeight.SemiBold)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(if (total > 0) euros(total) else "—", color = Amber, fontWeight = FontWeight.Bold)
                Text("$doneCards/$cards ✓", color = if (doneCards == cards && cards > 0) Up else Muted, style = MaterialTheme.typography.labelSmall)
            }
        }
        Text("${orders.size} pedidos · " + states.joinToString(", ") { orderStateLabel(it) } +
            (if (day == java.time.LocalDate.now().toString()) " · hoy: sigue sumando cartas hasta el cierre" else ""),
            color = Muted, style = MaterialTheme.typography.labelSmall)
        if (!open) return@Column
        Pad(6)
        Text("Ordenar por:", color = Muted, style = MaterialTheme.typography.labelSmall)
        Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Edición", sort == "set") { sort = "set" }
            Chip("Rareza", sort == "rarity") { sort = "rarity" }
            Chip("Número", sort == "number") { sort = "number" }
            Chip("Nombre", sort == "name") { sort = "name" }
            Chip(if (merge) "Unir iguales: sí" else "Unir iguales: no", merge) { merge = !merge }
        }
        Pad(4)
        rows.forEachIndexed { idx, r ->
            val it2 = r.item
            val ok = r.ids.all(isPicked)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (ok) Up.copy(alpha = 0.18f) else Panel2).clickable { r.ids.forEach { id -> setPicked(id, !ok) } }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${idx + 1}", color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(22.dp))
                val img = CardTrader.meta[it2.blueprintId]?.image?.ifBlank { null }
                    ?: it2.scryfallId.takeIf { it.length > 2 }?.let { "https://cards.scryfall.io/small/front/${it[0]}/${it[1]}/$it.jpg" }
                AsyncImage(img, it2.name, contentScale = ContentScale.Crop,
                    modifier = Modifier.width(40.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(4.dp)).background(Panel))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("${r.qty}× ${it2.name}", fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textDecoration = if (ok) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                    Text(listOf(it2.expansion, it2.rarity.take(1), it2.number.ifBlank { null }?.let { "#$it" } ?: "", it2.props)
                        .filter { it.isNotBlank() }.joinToString(" · "), color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                }
                if (it2.priceCents > 0) Text(euros(it2.priceCents), color = Amber, style = MaterialTheme.typography.labelMedium)
                else if (it2.priceText.isNotBlank()) Text(it2.priceText, color = Amber, style = MaterialTheme.typography.labelMedium)
                Checkbox(checked = ok, onCheckedChange = { v -> r.ids.forEach { id -> setPicked(id, v) } })
            }
        }
        // Envío del día: seguimiento y marcar enviados todos los pedidos de Zero de ese día
        val pending = orders.filter { it.state == "paid" || it.state == "hub_pending" }
        if (pending.isNotEmpty()) {
            var tracking by remember(day) { mutableStateOf(pending.firstOrNull { it.tracking.isNotBlank() }?.tracking.orEmpty()) }
            var busy by remember(day) { mutableStateOf<String?>(null) }
            var confirm by remember(day) { mutableStateOf(false) }
            Pad(8)
            OutlinedTextField(tracking, { tracking = it.trim() }, singleLine = true,
                label = { Text("Código de seguimiento del envío (obligatorio en Zero)") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = busy == null && tracking.isNotBlank(), onClick = { confirm = true }, modifier = Modifier.padding(top = 6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) { Text("Guardar seguimiento y marcar enviados (${pending.size})") }
            busy?.let { Text(it, color = Amber, style = MaterialTheme.typography.bodySmall) }
            if (confirm) AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text("¿Enviar el paquete de Zero?") },
                text = { Text("Se pondrá el seguimiento $tracking en los ${pending.size} pedidos de Zero del $day y se marcarán como enviados." +
                    (if (doneCards < cards) "\n\nOjo: has marcado $doneCards de $cards cartas como preparadas." else "")) },
                confirmButton = { TextButton(onClick = {
                    confirm = false
                    scope.launch {
                        var ok = 0; var err: String? = null
                        for ((i, o) in pending.withIndex()) {
                            busy = "Enviando ${i + 1}/${pending.size}…"
                            try { CardTrader.setTracking(vm.ctToken, o.id, tracking); CardTrader.ship(vm.ctToken, o.id); ok++ }
                            catch (e: Exception) { err = e.message }
                            delay(200)
                        }
                        busy = "✓ $ok de ${pending.size} marcados como enviados" + (err?.let { " · error: $it" } ?: "")
                        delay(1500); reload()
                    }
                }) { Text("Enviar") } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancelar") } },
            )
        }
    }
}


/** Tu carta escaneada al lado de la versión de CardTrader que se va a subir, para ver si coinciden. */
@Composable
private fun CtCompareDialog(vm: AppViewModel, row: UpItem, enabled: Boolean, onOther: () -> Unit, onDismiss: () -> Unit) {
    val e = row.entry
    val bp = row.bp
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${e.quantity}× ${e.card.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Tu carta", color = Muted, style = MaterialTheme.typography.labelSmall)
                        AsyncImage(e.card.imageUrl, e.card.name, contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f).clip(RoundedCornerShape(8.dp)).background(Panel2))
                        Text(listOf(e.card.setCode.uppercase(), e.card.number, if (e.foil) "Foil" else "").filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall)
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("En CardTrader", color = Muted, style = MaterialTheme.typography.labelSmall)
                        AsyncImage(bp?.imageUrl?.ifBlank { null }, bp?.name, contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f).clip(RoundedCornerShape(8.dp)).background(Panel2))
                        Text(bp?.let { b -> listOf(b.expCode.uppercase(), b.number).filter { it.isNotBlank() }.joinToString(" · ") } ?: "sin elegir",
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
                bp?.let { Text(it.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp)) }
                Text("Si no es la misma (promo, arte, número…), elige otra versión antes de subir.", color = Muted,
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Row {
                if (row.state == "ready") TextButton(enabled = enabled, onClick = { row.include = !row.include; onDismiss() }) {
                    Text(if (row.include) "No subir" else "Subir esta")
                }
                TextButton(enabled = enabled && row.state != "uploaded" && vm.ctToken.isNotBlank(), onClick = onOther) { Text("Otra versión…") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}
