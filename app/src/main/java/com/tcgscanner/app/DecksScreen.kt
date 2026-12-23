package com.tcgscanner.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

fun formatsFor(game: Game) = when (game) {
    Game.MTG -> listOf("Commander", "Standard", "Modern", "Pioneer", "Pauper", "Legacy", "Brawl", "Casual")
    Game.LORCANA -> listOf("Core", "Infinity", "Casual")
    else -> listOf("Estándar", "Casual")
}

@Composable
fun DeckTile(d: Deck, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(Panel).clickable(onClick = onClick),
    ) {
        d.coverArt?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.8f), Color.Transparent, Color.Black.copy(alpha = 0.5f)))))
        Column(Modifier.padding(10.dp)) {
            Text(d.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${d.format} · ${d.game.short}", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${d.count}", style = MaterialTheme.typography.labelSmall, color = Color.White)
            Spacer(Modifier.width(6.dp))
            ColorDots(d.colors)
        }
    }
}

@Composable
fun DecksScreen(vm: AppViewModel) {
    var create by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar("Mazos")
            SearchBox(filter, { filter = it }, "Buscar mazos")
            val f = filter.trim().lowercase()
            val shown = vm.decks.filter { f.isEmpty() || f in it.name.lowercase() || f in it.format.lowercase() }
            if (shown.isEmpty()) {
                EmptyState(if (vm.decks.isEmpty()) "Aún no tienes mazos.\nPulsa + para crear uno." else "Sin resultados.")
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2), contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(shown, key = { it.id }) { d ->
                        Box(Modifier.fillMaxWidth().aspectRatio(1.3f)) { DeckTile(d) { vm.open(Route.DeckView(d.id)) } }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { create = true }, containerColor = Amber, contentColor = Color.Black,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Default.Add, "Nuevo mazo") }
    }
    if (create) NewDeckDialog(vm, vm.game, onDismiss = { create = false }) { name, game, format ->
        val d = vm.addDeck(name, game, format)
        create = false
        vm.open(Route.DeckView(d.id))
    }
}

@Composable
private fun NewDeckDialog(vm: AppViewModel, initialGame: Game, onDismiss: () -> Unit, onCreate: (String, Game, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var game by remember { mutableStateOf(initialGame) }
    var format by remember { mutableStateOf(formatsFor(initialGame).first()) }
    var precon by remember { mutableStateOf(false) }
    if (precon) { PreconPickerDialog(vm, onBack = { precon = false }, onDone = onDismiss); return }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuevo mazo") },
        text = {
            Column {
                if (game == Game.MTG) {
                    androidx.compose.material3.OutlinedButton(onClick = { precon = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Importar mazo preconstruido (Commander)…")
                    }
                    Text("o crea uno vacío:", color = Muted, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
                }
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Nombre") })
                Pad(8)
                Text("Juego", color = Muted, style = MaterialTheme.typography.bodySmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(Game.visible) { g ->
                        FilterChip(g == game, { game = g; format = formatsFor(g).first() }, { Text(g.short) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Amber, selectedLabelColor = Color.Black))
                    }
                }
                Text("Formato", color = Muted, style = MaterialTheme.typography.bodySmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(formatsFor(game)) { fm ->
                        FilterChip(fm == format, { format = fm }, { Text(fm) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Amber, selectedLabelColor = Color.Black))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(name.trim(), game, format) }) { Text("Crear") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Tipo principal de la carta, para agrupar la lista del mazo. */
private fun mainType(c: Card): String {
    val t = c.typeLine.substringBefore("—").substringBefore("//").lowercase()
    if (c.game == Game.MTG) {
        return when {
            "land" in t || "tierra" in t -> "Tierras"
            "creature" in t || "criatura" in t -> "Criaturas"
            "planeswalker" in t -> "Planeswalkers"
            "instant" in t || "instantáneo" in t -> "Instantáneos"
            "sorcery" in t || "conjuro" in t -> "Conjuros"
            "artifact" in t || "artefacto" in t -> "Artefactos"
            "enchantment" in t || "encantamiento" in t -> "Encantamientos"
            "battle" in t -> "Batallas"
            else -> "Otras"
        }
    }
    return c.typeLine.substringBefore(" ").substringBefore("·").trim().ifBlank { "Cartas" }
}

@Composable
fun DeckScreen(vm: AppViewModel, deckId: String) {
    val context = LocalContext.current
    val deck = vm.deck(deckId)
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var combos by remember { mutableStateOf(false) }
    var toBinder by remember { mutableStateOf(false) }

    if (deck == null) {
        Column { TopBar("Mazo", onBack = { vm.back() }); EmptyState("Este mazo ya no existe.") }
        return
    }

    if (combos) DeckCombosDialog(vm, deck) { combos = false }
    if (toBinder) DeckToBinderDialog(vm, deck) { toBinder = false }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 90.dp)) {
            item {
                TopBar(
                    deck.name,
                    subtitle = "${deck.format} · ${deck.count} cartas · ${formatPrice(deck.value, deck.cards.firstOrNull()?.card?.currency ?: "EUR")}",
                    onBack = { vm.back() },
                    actions = {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (deck.game == Game.MTG) DropdownMenuItem(text = { Text("Combos y nivel (bracket)") },
                                    onClick = { menu = false; combos = true })
                                DropdownMenuItem(text = { Text("Copiar lista") }, onClick = {
                                    menu = false
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText(deck.name, vm.deckAsText(deck)))
                                    Toast.makeText(context, "Lista copiada", Toast.LENGTH_SHORT).show()
                                })
                                DropdownMenuItem(text = { Text("Compartir archivo (para importar)") }, onClick = {
                                    menu = false
                                    Share.csv(context, deck.name, vm.deckCsv(deck),
                                        "Mazo «${deck.name}» desde TCG Lens: ábrelo con la app para importarlo.")
                                })
                                DropdownMenuItem(text = { Text("Compartir como texto") }, onClick = {
                                    menu = false
                                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                        .putExtra(Intent.EXTRA_SUBJECT, deck.name)
                                        .putExtra(Intent.EXTRA_TEXT, vm.deckAsText(deck))
                                    context.startActivity(Intent.createChooser(send, "Compartir mazo"))
                                })
                                DropdownMenuItem(text = { Text("Exportar CSV (Cardmarket / CardTrader)") }, onClick = {
                                    menu = false
                                    Share.csv(context, deck.name, vm.csvFor(vm.deckEntries(deck)),
                                        "Mazo «${deck.name}» (${deck.count} cartas) en CSV, formato Cardmarket.")
                                })
                                DropdownMenuItem(text = { Text("Pasar a una colección o lista…") }, onClick = { menu = false; toBinder = true })
                                DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menu = false; rename = true })
                                DropdownMenuItem(text = { Text("Eliminar mazo") }, onClick = { menu = false; confirmDelete = true })
                            }
                        }
                    },
                )
            }
            item { deck.coverArt?.let {
                AsyncImage(it, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(140.dp).padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp)))
            } }
            if (deck.cards.isNotEmpty()) item { ManaCurve(deck) }
            if (deck.cards.isEmpty()) item {
                Box(Modifier.heightIn(min = 300.dp).fillMaxWidth()) { EmptyState("Mazo vacío.\nPulsa + para añadir cartas.") }
            }
            for (board in Board.entries) {
                val inBoard = deck.cards.filter { it.board == board }
                if (inBoard.isEmpty()) continue
                val groups = if (board == Board.MAIN) inBoard.groupBy { mainType(it.card) }.toSortedMap() else mapOf(board.label to inBoard)
                for ((group, list) in groups) {
                    item(key = "h-$board-$group") {
                        SectionTitle("$group (${list.sumOf { it.quantity }})", Modifier.padding(start = 16.dp, top = 8.dp))
                    }
                    items(list.sortedWith(compareBy({ it.card.manaValue ?: 0.0 }, { it.card.name })), key = { it.id }) { dc ->
                        DeckCardRow(vm, deck, dc)
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { adding = true }, containerColor = Amber, contentColor = Color.Black,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Default.Add, "Añadir cartas") }
    }

    if (adding) AddToDeckDialog(vm, deck) { adding = false }
    if (rename) NameDialog("Renombrar mazo", deck.name, onDismiss = { rename = false }) { vm.renameDeck(deck.id, it); rename = false }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("¿Eliminar «${deck.name}»?") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.back(); vm.deleteDeck(deck.id) }) { Text("Eliminar") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun ManaCurve(deck: Deck) {
    val main = deck.cards.filter { it.board != Board.SIDE && it.card.manaValue != null && "land" !in it.card.typeLine.lowercase() && "tierra" !in it.card.typeLine.lowercase() }
    if (main.isEmpty()) return
    val buckets = (0..7).map { v -> main.filter { (it.card.manaValue ?: 0.0).toInt().coerceAtMost(7) == v }.sumOf { it.quantity } }
    val max = (buckets.maxOrNull() ?: 1).coerceAtLeast(1)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        SectionTitle("Curva de coste")
        Row(Modifier.fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            buckets.forEachIndexed { i, n ->
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
                    if (n > 0) Text("$n", style = MaterialTheme.typography.labelSmall, color = Muted)
                    Box(Modifier.fillMaxWidth().fillMaxHeight(0.75f * n / max).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(Amber))
                    Text(if (i == 7) "7+" else "$i", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun DeckCardRow(vm: AppViewModel, deck: Deck, dc: DeckCard) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { vm.open(Route.CardDetail(dc.card)) }.padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Miniatura grande de la carta
        AsyncImage(
            dc.card.imageUrl, dc.card.name, contentScale = ContentScale.Crop,
            modifier = Modifier.size(width = 86.dp, height = 120.dp).clip(RoundedCornerShape(6.dp)),
        )
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(dc.card.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (dc.card.game == Game.MTG && dc.card.cost.isNotBlank()) {
                Pad(3)
                ManaCost(dc.card.cost, 22)
            }
            Text(formatPrice(dc.card.price, dc.card.currency), color = Muted, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { vm.changeDeckQuantity(deck.id, dc, -1) }) { Text("−", fontSize = 20.sp) }
                Text("${dc.quantity}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                TextButton(onClick = { vm.changeDeckQuantity(deck.id, dc, 1) }) { Text("+", fontSize = 20.sp) }
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Opciones") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                Board.entries.filter { it != dc.board }.forEach { b ->
                    DropdownMenuItem(text = { Text("Mover a ${b.label}") }, onClick = { menu = false; vm.moveDeckCard(deck.id, dc, b) })
                }
                DropdownMenuItem(text = { Text("Quitar") }, onClick = { menu = false; vm.changeDeckQuantity(deck.id, dc, -dc.quantity) })
            }
        }
    }
}

@Composable
private fun AddToDeckDialog(vm: AppViewModel, deck: Deck, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Card>>(emptyList()) }
    var fromCollection by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Añadir a ${deck.name}") },
        text = {
            Column {
                Row {
                    FilterChip(!fromCollection, { fromCollection = false }, { Text("Buscar") })
                    Spacer(Modifier.width(6.dp))
                    FilterChip(fromCollection, { fromCollection = true }, { Text("De mi colección") })
                }
                OutlinedTextField(
                    text, { text = it }, singleLine = true,
                    label = { Text(if (fromCollection) "Filtrar" else "Nombre o código") },
                    trailingIcon = {
                        if (!fromCollection) TextButton(onClick = {
                            loading = true
                            scope.launch { results = CardApi.search(deck.game, text); loading = false }
                        }) { Text("Ir") }
                    },
                )
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
                val list = if (fromCollection) {
                    val f = text.trim().lowercase()
                    vm.collection.filter { it.card.game == deck.game && (f.isEmpty() || f in it.card.name.lowercase()) }
                        .map { it.card }.distinctBy { it.key }
                } else results
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(list) { c ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(c.imageUrl, null, contentScale = ContentScale.Crop,
                                modifier = Modifier.width(36.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(3.dp)))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${c.setCode} ${c.number}", color = Muted, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = {
                                vm.addToDeck(deck.id, c)
                                Toast.makeText(context, "Añadida: ${c.name}", Toast.LENGTH_SHORT).show()
                            }) { Text("+1") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Hecho") } },
    )
}


/** Elegir un mazo precon de Commander (buscador por nombre/comandante y por colores) y crearlo como mazo. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PreconPickerDialog(vm: AppViewModel, onBack: () -> Unit, onDone: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var decks by remember { mutableStateOf<List<PreconDecks.DeckInfo>?>(null) }
    var meta by remember { mutableStateOf<Map<String, PreconDecks.Meta>>(emptyMap()) }
    var query by remember { mutableStateOf("") }
    var colors by remember { mutableStateOf(setOf<Char>()) }
    var exact by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf<String?>(null) }
    var setNames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        decks = runCatching { PreconDecks.list() }.getOrDefault(emptyList())
            .filter { it.type.contains("Commander", true) }.sortedByDescending { it.date }
        meta = PreconDecks.meta()
        // Nombre de la edición (p. ej. ECC → «Lorwyn Eclipsed Commander») para poder buscar por él
        setNames = runCatching { CardApi.sets(Game.MTG) }.getOrDefault(emptyList()).associate { it.code.lowercase() to it.name }
    }
    fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
    val shown = (decks ?: emptyList()).filter { d ->
        val m = meta[d.fileName]
        val q = norm(query.trim())
        val setName = norm(setNames[d.code.lowercase()].orEmpty())
        // Cada palabra buscada tiene que aparecer en el nombre del mazo, la edición o el comandante
        val hay = norm(d.name) + " " + norm(d.code) + " " + setName + " " + (m?.commanders?.joinToString(" ") { norm(it) } ?: "")
        val textOk = q.isEmpty() || q.split(" ").filter { it.isNotBlank() }.all { hay.contains(it) } ||
            (m?.commanders?.any { norm(it).contains(q) } == true)
        val colOk = colors.isEmpty() || (m != null && (if (exact) m.colors.toSet() == colors else m.colors.toSet().containsAll(colors)))
        textOk && colOk
    }
    fun importDeck(d: PreconDecks.DeckInfo) {
        scope.launch {
            working = "Cargando ${d.name}…"
            val refs = PreconDecks.refs(d)
            if (refs.isEmpty()) { working = null; vm.message = "No se pudo leer ese mazo (sin conexión)"; return@launch }
            val cards = mutableListOf<DeckCard>()
            val missing = mutableListOf<String>()
            refs.forEachIndexed { i, r ->
                working = "Buscando cartas… ${i + 1}/${refs.size}"
                val c = PreconDecks.resolve(r)
                if (c == null) missing += r.name else cards += DeckCard(c, r.count, if (r.commander) Board.COMMANDER else Board.MAIN)
            }
            val deck = vm.addDeckWithCards(d.name, Game.MTG, "Commander", cards)
            working = null
            vm.message = "Mazo «${d.name}» creado: ${cards.sumOf { it.quantity }} cartas" +
                (if (missing.isNotEmpty()) " · no encontradas: " + missing.joinToString(", ") else "")
            onDone()
            vm.open(Route.DeckView(deck.id))
        }
    }
    val manaColors = listOf('W' to Color(0xFFF2E6B8), 'U' to Color(0xFF4FA3E0), 'B' to Color(0xFF6E6470), 'R' to Color(0xFFE5533D), 'G' to Color(0xFF4CB963))
    AlertDialog(
        onDismissRequest = { if (working == null) onBack() },
        title = { Text("Mazo preconstruido") },
        text = {
            Column {
                if (working != null) { Text(working!!, color = Amber); return@Column }
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Nombre, edición o comandante") },
                    modifier = Modifier.fillMaxWidth())
                Pad(6)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    manaColors.forEach { (c, col) ->
                        val sel = c in colors
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(34.dp).clip(androidx.compose.foundation.shape.CircleShape).background(col.copy(alpha = if (sel) 1f else 0.3f))
                                .border(if (sel) 2.dp else 0.dp, Color.White, androidx.compose.foundation.shape.CircleShape)
                                .clickable { colors = if (sel) colors - c else colors + c },
                            contentAlignment = Alignment.Center,
                        ) { Text(c.toString(), color = Color.Black, fontWeight = FontWeight.Bold) }
                    }
                    FilterChip(exact, { exact = !exact }, { Text("Exactos") })
                }
                if (colors.isNotEmpty() && meta.isEmpty()) Text("Los colores aún no están disponibles (sin conexión con la copia de GitHub).",
                    color = Down, style = MaterialTheme.typography.labelSmall)
                Pad(4)
                when {
                    decks == null -> Text("Cargando la lista de mazos…", color = Muted)
                    decks!!.isEmpty() -> Text("No hay lista de mazos. Descárgala en ⚙ › Base de cartas.", color = Muted)
                    else -> {
                        Text("${shown.size} mazos", color = Muted, style = MaterialTheme.typography.labelSmall)
                        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            items(shown) { d ->
                                val m = meta[d.fileName]
                                Column(Modifier.fillMaxWidth().clickable { importDeck(d) }.padding(vertical = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(d.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                        m?.colors?.forEach { c ->
                                            val col = manaColors.firstOrNull { it.first == c }?.second ?: Color.Gray
                                            androidx.compose.foundation.layout.Box(Modifier.padding(start = 2.dp).size(12.dp)
                                                .clip(androidx.compose.foundation.shape.CircleShape).background(col))
                                        }
                                    }
                                    Text(listOfNotNull(d.code.uppercase().ifBlank { null }, setNames[d.code.lowercase()], d.date.take(4).ifBlank { null },
                                        m?.commanders?.joinToString(" + ")).joinToString(" · "),
                                        color = Muted, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = working == null, onClick = onBack) { Text("Atrás") } },
    )
}


/** Copiar las cartas de un mazo a una colección o lista (existente o nueva). */
@Composable
private fun DeckToBinderDialog(vm: AppViewModel, deck: Deck, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var isList by remember { mutableStateOf(false) }
    val options = if (isList) vm.listsFor(deck.game) else vm.collectionsFor(deck.game).filter { !vm.isLocked(it.id) }
    var target by remember(isList) { mutableStateOf(options.firstOrNull()?.id ?: "__new") }
    var newName by remember { mutableStateOf(deck.name) }
    var side by remember { mutableStateOf(false) }
    val hasSide = deck.cards.any { it.board == Board.SIDE }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pasar «${deck.name}»") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text("Se copian las cartas del mazo (el mazo no cambia).", color = Muted, style = MaterialTheme.typography.bodySmall)
                Pad(6)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!isList, { isList = false }, { Text("Colección") })
                    FilterChip(isList, { isList = true }, { Text("Lista") })
                }
                options.forEach { b ->
                    Row(Modifier.fillMaxWidth().clickable { target = b.id }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(target == b.id, { target = b.id })
                        Text(b.name)
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { target = "__new" }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(target == "__new", { target = "__new" })
                    Text(if (isList) "Nueva lista" else "Nueva colección")
                }
                if (target == "__new") OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text("Nombre") },
                    modifier = Modifier.fillMaxWidth())
                if (hasSide) Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(side, { side = it })
                    Text("Incluir el banquillo")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val id = if (target == "__new") vm.addBinder(newName.trim(), isList, deck.game).id else target
                val n = vm.deckToBinder(deck, id, side)
                Toast.makeText(context, "$n cartas copiadas a «${vm.binderName(id)}»", Toast.LENGTH_SHORT).show()
                onDismiss()
            }) { Text("Copiar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
