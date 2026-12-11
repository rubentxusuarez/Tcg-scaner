package com.tcgscanner.app

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private fun euros(cents: Long) = formatPrice(cents / 100.0, "EUR")

private fun centsText(cents: Long) = String.format(Locale.US, "%.2f", cents / 100.0)

private fun parseEuros(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }

// ===================================================================== Ajustes

/** Token de CardTrader, probar conexión y preferencias del autoprecio. */
@Composable
fun CardTraderDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf(vm.ctToken) }
    var pos by remember { mutableStateOf(vm.ctPosition) }
    var min by remember { mutableStateOf(vm.ctMinText) }
    var under by remember { mutableStateOf(vm.ctUnderText) }
    var show by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }

    fun save() = vm.saveCt(token, pos, min, under)

    AlertDialog(
        onDismissRequest = { save(); onDismiss() },
        title = { Text("CardTrader") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Token de la API", fontWeight = FontWeight.Bold)
                Text(
                    "Lo generas en CardTrader (ajustes de tu perfil, API). Se guarda solo en este móvil y no va en la copia de seguridad.",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    token, { token = it; status = null }, singleLine = true,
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
                                status = "Conectado: $name"; ok = true
                                save()
                            } catch (e: Exception) {
                                status = e.message ?: "No se pudo conectar"; ok = false
                            }
                            testing = false
                        }
                    }) { Text(if (testing) "Probando…" else "Probar conexión") }
                }
                status?.let { Text(it, color = if (ok) Up else Down) }

                Pad(10)
                Text("Autoprecio", fontWeight = FontWeight.Bold)
                Text(
                    "Posición que quieres ocupar entre los vendedores más baratos (1.ª = la más barata).",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                ChipRow(listOf("1" to "1.ª", "2" to "2.ª", "3" to "3.ª", "4" to "4.ª"), pos.toString()) { pos = it.toInt() }
                Pad(6)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        under, { under = it }, singleLine = true, label = { Text("Rebajar (€)") },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        min, { min = it }, singleLine = true, label = { Text("Mínimo (€)") },
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "El precio sale de las ofertas de otros vendedores con tu mismo idioma y estado (si no hay, de todas).",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                Pad(8)
                TextButton(enabled = token.isNotBlank(), onClick = { save(); vm.open(Route.CtStock); onDismiss() }) {
                    Text("Ver mi stock de CardTrader")
                }
            }
        },
        confirmButton = { TextButton(onClick = { save(); onDismiss() }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

// ===================================================================== Stock y autoprecio

private class PricePlan(val item: CardTrader.StockItem, val newCents: Long)

/** Tu inventario de CardTrader, con autoprecio de todas las cartas en un clic. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CardTraderStockScreen(vm: AppViewModel) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<List<PricePlan>?>(null) }
    var excluded by remember { mutableStateOf(setOf<Long>()) }
    var result by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<CardTrader.StockItem?>(null) }

    fun load() {
        scope.launch {
            loading = true; error = null
            try {
                val l = CardTrader.stock(vm.ctToken)
                vm.ctStock = l
                l.firstOrNull()?.let { vm.noteCtUser(it.userId) }
            } catch (e: Exception) {
                error = e.message ?: "No se pudo leer el stock"
            }
            loading = false
        }
    }
    LaunchedEffect(Unit) { if (vm.ctStock == null && vm.ctToken.isNotBlank()) load() }

    fun computePlan(items: List<CardTrader.StockItem>) {
        scope.launch {
            val out = mutableListOf<PricePlan>()
            var failed = 0
            for ((i, it) in items.withIndex()) {
                progress = "Mirando precios ${i + 1}/${items.size}"
                try {
                    val offers = CardTrader.offers(vm.ctToken, it.blueprintId, it.foil)
                    val s = vm.ctSuggest(offers, CardTrader.languageNameOf(it.language), CardTrader.conditionCodeOf(it.condition))
                    if (s != null && s != it.priceCents) out += PricePlan(it, s)
                } catch (e: Exception) {
                    failed++
                    if (e.message?.contains("Token") == true) break
                }
                delay(150)
            }
            progress = null
            excluded = emptySet()
            result = if (failed > 0) "$failed cartas sin precio de mercado (se dejan como están)" else null
            plan = out
        }
    }

    fun applyPlan(p: List<PricePlan>) {
        scope.launch {
            var done = 0
            var failed = 0
            val changed = HashMap<Long, Long>()
            for ((i, x) in p.withIndex()) {
                progress = "Cambiando precios ${i + 1}/${p.size}"
                try {
                    CardTrader.setPrice(vm.ctToken, x.item.id, x.newCents / 100.0)
                    changed[x.item.id] = x.newCents
                    done++
                } catch (e: Exception) {
                    failed++
                    if (e.message?.contains("Token") == true) break
                }
                delay(120)
            }
            vm.ctStock = vm.ctStock?.map { s -> changed[s.id]?.let { s.copy(priceCents = it) } ?: s }
            progress = null
            plan = null
            result = "Precios cambiados: $done" + if (failed > 0) " · con error: $failed" else ""
        }
    }

    val stock = vm.ctStock
    Column(Modifier.fillMaxSize()) {
        TopBar(
            "Mi stock en CardTrader",
            subtitle = stock?.let { "${it.size} productos · ${it.sumOf { s -> s.quantity }} cartas" },
            onBack = { vm.back() },
            actions = {
                TextButton(enabled = !loading && progress == null, onClick = { load() }) { Text("Recargar") }
            },
        )
        if (vm.ctToken.isBlank()) {
            Column(Modifier.padding(16.dp)) {
                Text("Primero conecta tu cuenta de CardTrader con tu token.")
                TextButton(onClick = { vm.showCt = true }) { Text("Conectar con CardTrader") }
            }
            return@Column
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
        progress?.let {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
            Text(it, color = Amber, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
        error?.let { Text(it, color = Down, modifier = Modifier.padding(12.dp)) }
        result?.let { Text(it, color = Up, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }

        if (stock != null) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = progress == null && stock.isNotEmpty(), onClick = { computePlan(stock) }) {
                    Text("Autopreciar todo")
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "Posición ${vm.ctPosition}.ª · rebaja ${vm.ctUnderText} €",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
            }
            SearchBox(filter, { filter = it }, "Buscar en mi stock")
            val f = filter.trim().lowercase()
            val shown = stock.filter { f.isEmpty() || f in it.name.lowercase() }
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.id }) { s ->
                    Row(
                        Modifier.fillMaxWidth().combinedClickable(onClick = { editing = s }, onLongClick = { editing = s })
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOf(s.condition, s.language.uppercase(), if (s.foil) "Foil" else "", "x${s.quantity}")
                                    .filter { it.isNotBlank() }.joinToString(" · "),
                                color = Muted, style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Text(euros(s.priceCents), color = Amber, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    editing?.let { s ->
        CtItemDialog(vm, s) { editing = null }
    }

    val p = plan
    if (p != null) {
        val chosen = p.filter { it.item.id !in excluded }
        AlertDialog(
            onDismissRequest = { plan = null },
            title = { Text(if (p.isEmpty()) "Nada que cambiar" else "Autoprecio: ${chosen.size} de ${p.size} cartas") },
            text = {
                if (p.isEmpty()) Text("Todos tus precios ya están en la posición elegida.")
                else Column {
                    Text("Toca una carta para quitarla del cambio.", color = Muted, style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(p, key = { it.item.id }) { x ->
                            val on = x.item.id !in excluded
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                                    .clickable { excluded = if (on) excluded + x.item.id else excluded - x.item.id }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = on, onCheckedChange = { excluded = if (on) excluded + x.item.id else excluded - x.item.id })
                                Column(Modifier.weight(1f)) {
                                    Text(x.item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        listOf(x.item.condition, x.item.language.uppercase(), if (x.item.foil) "Foil" else "")
                                            .filter { it.isNotBlank() }.joinToString(" · "),
                                        color = Muted, style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                                Text(
                                    euros(x.item.priceCents) + " → " + euros(x.newCents),
                                    color = if (x.newCents < x.item.priceCents) Down else Up,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (p.isNotEmpty()) TextButton(enabled = chosen.isNotEmpty(), onClick = { applyPlan(chosen) }) { Text("Aplicar") }
            },
            dismissButton = { TextButton(onClick = { plan = null }) { Text(if (p.isEmpty()) "Cerrar" else "Cancelar") } },
        )
    }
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
fun CtUploadDialog(vm: AppViewModel, entries: List<CollectionEntry>, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val rows = remember { entries.map { UpItem(it) } }
    var uploading by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<String?>(null) }
    var fatal by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (vm.ctToken.isBlank()) return@LaunchedEffect
        for (it in rows) {
            val e = it.entry
            try {
                val bp = CardTrader.blueprint(vm.ctToken, e.card)
                if (bp == null) {
                    it.state = "notfound"; it.include = false
                } else {
                    it.bp = bp
                    it.offers = CardTrader.offers(vm.ctToken, bp.id, e.foil)
                    val s = vm.ctSuggest(it.offers, e.language, e.condition)
                    if (s != null) it.priceText = centsText(s)
                    else if (e.card.currency == "EUR" && e.card.price != null) it.priceText = String.format(Locale.US, "%.2f", e.card.price)
                    it.state = "ready"
                }
            } catch (ex: Exception) {
                it.state = "error"; it.message = ex.message ?: "Error"; it.include = false
                if (ex.message?.contains("Token") == true) { fatal = ex.message; break }
            }
            delay(150)
        }
    }

    fun upload() {
        scope.launch {
            uploading = true
            var ok = 0
            var bad = 0
            for (it in rows) {
                if (!it.include || it.state != "ready") continue
                val price = parseEuros(it.priceText)
                val bp = it.bp
                if (price == null || bp == null) { it.state = "error"; it.message = "Pon un precio válido"; bad++; continue }
                try {
                    val warn = CardTrader.create(
                        vm.ctToken, bp, it.entry.card.game, price, it.entry.quantity,
                        it.entry.condition, it.entry.language, it.entry.foil,
                    )
                    it.state = "uploaded"; it.message = warn
                    ok++
                } catch (ex: Exception) {
                    it.state = "error"; it.message = ex.message ?: "Error"; bad++
                }
                delay(150)
            }
            uploading = false
            summary = "Subidas: $ok" + if (bad > 0) " · con error: $bad" else ""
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
                LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    items(rows) { row -> UpRow(vm, row, enabled = !uploading) }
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
        dismissButton = { TextButton(enabled = !uploading, onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun UpRow(vm: AppViewModel, it: UpItem, enabled: Boolean) {
    val e = it.entry
    val comparable = CardTrader.comparable(it.offers, e.language, e.condition, vm.ctUserId)
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = it.include, onCheckedChange = { v -> it.include = v },
                enabled = enabled && it.state == "ready",
            )
            Column(Modifier.weight(1f)) {
                Text("${e.quantity}× ${e.card.name}", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(e.card.setCode.ifBlank { e.card.setName }, e.card.number, languageLabel(e.language), e.condition, if (e.foil) "Foil" else "")
                        .filter { s -> s.isNotBlank() }.joinToString(" · "),
                    color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when (it.state) {
            "loading" -> Text("Buscando…", color = Muted, style = MaterialTheme.typography.bodySmall)
            "notfound" -> Text("No encontrada en CardTrader (no se sube)", color = Down, style = MaterialTheme.typography.bodySmall)
            "error" -> Text(it.message, color = Down, style = MaterialTheme.typography.bodySmall)
            "uploaded" -> Text("✓ Subida" + if (it.message.isNotBlank()) " (con avisos)" else "", color = Up, style = MaterialTheme.typography.bodySmall)
            else -> {
                if (comparable.isEmpty()) {
                    Text("Sin ofertas de otros vendedores", color = Muted, style = MaterialTheme.typography.bodySmall)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        comparable.take(4).forEachIndexed { i, o ->
                            Box(
                                Modifier.clip(RoundedCornerShape(10.dp)).background(Panel2)
                                    .clickable(enabled = enabled) {
                                        vm.ctSuggest(it.offers, e.language, e.condition, i + 1)?.let { c -> it.priceText = centsText(c) }
                                    }
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                            ) { Text("${i + 1}.º ${euros(o.priceCents)}", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    Text(
                        "Toca una posición para ponerte justo por debajo de esa oferta.",
                        color = Muted, style = MaterialTheme.typography.labelSmall,
                    )
                }
                OutlinedTextField(
                    it.priceText, { v -> it.priceText = v }, singleLine = true, enabled = enabled,
                    label = { Text("Precio (€)") }, modifier = Modifier.width(150.dp),
                )
            }
        }
    }
}


// ===================================================================== Editar un producto del stock

/** Opciones de una carta ya subida: precio, cantidad, autoprecio, ofertas del mercado y eliminar. */
@Composable
fun CtItemDialog(vm: AppViewModel, item: CardTrader.StockItem, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var price by remember { mutableStateOf(centsText(item.priceCents)) }
    var qty by remember { mutableStateOf(item.quantity.toString()) }
    var offers by remember { mutableStateOf<List<CardTrader.Offer>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val lang = CardTrader.languageNameOf(item.language)
    val cond = CardTrader.conditionCodeOf(item.condition)
    val comparable = offers?.let { CardTrader.comparable(it, lang, cond, vm.ctUserId) }.orEmpty()

    LaunchedEffect(item.id) {
        try {
            offers = CardTrader.offers(vm.ctToken, item.blueprintId, item.foil)
        } catch (e: Exception) {
            offers = emptyList()
            error = e.message
        }
    }

    fun save() {
        val p = parseEuros(price)
        val q = qty.trim().toIntOrNull()
        if (p == null || q == null || q < 0) { error = "Pon un precio y una cantidad válidos"; return }
        scope.launch {
            busy = true; error = null
            try {
                CardTrader.update(vm.ctToken, item.id, p, q)
                if (q == 0) vm.ctStock = vm.ctStock?.filter { it.id != item.id }
                else vm.ctStock = vm.ctStock?.map { s -> if (s.id == item.id) s.copy(priceCents = Math.round(p * 100), quantity = q) else s }
                onDismiss()
            } catch (e: Exception) {
                error = e.message ?: "No se pudo guardar"
            }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    listOf(item.condition, item.language.uppercase(), if (item.foil) "Foil" else "")
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                Pad(6)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        price, { price = it }, singleLine = true, label = { Text("Precio (€)") }, modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        qty, { qty = it }, singleLine = true, label = { Text("Cantidad") }, modifier = Modifier.weight(1f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { qty = ((qty.toIntOrNull() ?: 0) - 1).coerceAtLeast(0).toString() }) { Text("− 1") }
                    TextButton(onClick = { qty = ((qty.toIntOrNull() ?: 0) + 1).toString() }) { Text("+ 1") }
                }
                Text("Precios del mercado", fontWeight = FontWeight.Bold)
                if (offers == null) Text("Mirando ofertas…", color = Muted, style = MaterialTheme.typography.bodySmall)
                else if (comparable.isEmpty()) Text("Sin ofertas de otros vendedores", color = Muted, style = MaterialTheme.typography.bodySmall)
                else {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        comparable.take(4).forEachIndexed { i, o ->
                            Box(
                                Modifier.clip(RoundedCornerShape(10.dp)).background(Panel2)
                                    .clickable { vm.ctSuggest(offers.orEmpty(), lang, cond, i + 1)?.let { c -> price = centsText(c) } }
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                            ) { Text("${i + 1}.º ${euros(o.priceCents)}", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    Text(
                        "Toca una posición para ponerte justo por debajo de esa oferta.",
                        color = Muted, style = MaterialTheme.typography.labelSmall,
                    )
                    TextButton(onClick = { vm.ctSuggest(offers.orEmpty(), lang, cond)?.let { c -> price = centsText(c) } }) {
                        Text("Autoprecio (posición ${vm.ctPosition}.ª)")
                    }
                }
                error?.let { Text(it, color = Down) }
                Pad(4)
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
