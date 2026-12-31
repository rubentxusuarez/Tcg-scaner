package com.tcgscanner.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Estado de la pestaña Buscar (vive en el ViewModel para no perderse al volver). */
class SearchState {
    var tab by mutableStateOf(0)
    var text by mutableStateOf("")
    var loading by mutableStateOf(false)
    var results by mutableStateOf<List<Card>?>(null)
    var setFilter by mutableStateOf("")
}

@Composable
fun SearchBox(value: String, onChange: (String) -> Unit, placeholder: String, onSearch: () -> Unit = {}) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = value, onValueChange = onChange,
        placeholder = { Text(placeholder, color = Muted) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        singleLine = true,
        shape = RoundedCornerShape(50),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); onSearch() }),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = Panel, focusedContainerColor = Panel,
            unfocusedBorderColor = Panel, focusedBorderColor = Amber,
        ),
    )
}

@Composable
fun SearchScreen(vm: AppViewModel) {
    val st = vm.search
    val scope = rememberCoroutineScope()
    var sets by remember(vm.game, vm.resumeTick) { mutableStateOf(vm.cachedSets(vm.game)) }

    LaunchedEffect(vm.game, st.tab, vm.resumeTick) {
        if (st.tab == 1 && sets == null && vm.game.hasSets) {
            val loaded = CardApi.sets(vm.game)
            if (loaded.isNotEmpty()) vm.storeSets(vm.game, loaded)
            sets = loaded
        }
    }

    fun run() {
        if (st.text.isBlank()) return
        st.loading = true
        val game = vm.game
        scope.launch {
            st.results = CardApi.search(game, st.text)
            st.loading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        GameSelector(vm.game) { vm.selectGame(it); st.results = null }
        TabRow(selectedTabIndex = st.tab, containerColor = BgTop, contentColor = Amber) {
            Tab(selected = st.tab == 0, onClick = { st.tab = 0 }, text = { Text("Cartas") })
            Tab(selected = st.tab == 1, onClick = { st.tab = 1 }, text = { Text("Ediciones") })
        }

        if (st.tab == 0) {
            val placeholder = when (vm.game) {
                Game.MTG -> "Nombre o código (MKM 123)"
                Game.ONE_PIECE -> "Nombre o código (OP01-001, don zoro)"
                Game.LORCANA -> "Nombre o set/número (1/1)"
                Game.RIFTBOUND -> "Nombre o código (OGN-001)"
                Game.DBFW -> "Nombre o código (FB01-001)"
                Game.POKEMON -> "Nombre o código (PAL 123, 123/193)"
                Game.PALWORLD -> "Nombre o código (EBP01-001)"
            }
            SearchBox(st.text, { st.text = it }, placeholder) { run() }
            if (st.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
            val list = st.results
            when {
                list == null -> EmptyState(
                    if (vm.game == Game.ONE_PIECE) "Busca por nombre o código.\nPara las DON!!, escribe «don» y el personaje."
                    else "Busca cualquier carta por su nombre o código."
                )
                list.isEmpty() && !st.loading -> EmptyState("Sin resultados.")
                else -> CardGrid(list, vm)
            }
        } else if (!vm.game.hasSets) {
            EmptyState("Para ${vm.game.label} no hay una lista pública de ediciones. Busca por código.")
        } else {
            SearchBox(st.setFilter, { st.setFilter = it }, "Buscar ediciones")
            val list = sets
            if (list == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
            } else if (list.isEmpty()) {
                EmptyState("No se han podido cargar las ediciones. Revisa la conexión.")
            } else {
                val f = st.setFilter.trim().lowercase()
                val shown = if (f.isEmpty()) list else list.filter { f in it.name.lowercase() || f in it.code.lowercase() }
                LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    items(shown, key = { it.code }) { s ->
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.open(Route.SetCards(s)) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SetIcon(s, 28)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(s.name, fontWeight = FontWeight.SemiBold)
                                val sub = listOfNotNull(
                                    s.code.substringAfter(':').uppercase(),
                                    s.released.ifBlank { null },
                                    if (s.cardCount > 0) "${s.cardCount} cartas" else null,
                                ).joinToString(" · ")
                                Text(sub, color = Muted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Cuadrícula de cartas (3 columnas) que abre la ficha al pulsar. */
@Composable
fun CardGrid(
    cards: List<Card>, vm: AppViewModel, header: (@Composable () -> Unit)? = null,
    selected: Set<String>? = null, onToggle: ((Card) -> Unit)? = null,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (header != null) item(span = { GridItemSpan(maxLineSpan) }) { header() }
        itemsIndexed(cards, key = { i, c -> c.key + "#" + i }) { _, c ->
            if (selected != null && onToggle != null) CardTile(c, quantity = vm.ownedCount(c), selected = c.key in selected) { onToggle(c) }
            else CardTile(c, quantity = vm.ownedCount(c), onLongClick = onToggle?.let { t -> { t(c) } }) { vm.open(Route.CardDetail(c)) }
        }
    }
}

enum class SetSort(val label: String) { NUMBER("Número"), PRICE("Precio"), NAME("Nombre") }

@Composable
fun SetCardsScreen(vm: AppViewModel, set: SetInfo, startDrop: String? = null) {
    // Secret Lair: elegir el drop (Scryfall los junta todos en una edición)
    val sl = set.game == Game.MTG && SecretLair.isSecretLair(set.code)
    var drop by remember { mutableStateOf(startDrop) }
    var dropPicker by remember { mutableStateOf(false) }
    if (sl) LaunchedEffect(Unit) { SecretLair.load() }
    var cards by remember { mutableStateOf<List<Card>?>(vm.setCardsCache[set.game.name + set.code]) }
    var filter by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(SetSort.NUMBER) }
    // Selección de varias cartas para añadirlas de golpe a una colección o lista
    var picking by remember { mutableStateOf(false) }
    val sel = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var addDialog by remember { mutableStateOf(false) }
    var addedMsg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(set) {
        if (cards == null) {
            val loaded = CardApi.setCards(set)
            if (loaded.isNotEmpty()) vm.setCardsCache[set.game.name + set.code] = loaded
            cards = loaded
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(
            set.name,
            subtitle = listOfNotNull(cards?.let { "${it.size} cartas" }, set.released.ifBlank { null }).joinToString("   "),
            onBack = { vm.back() },
            actions = {
                TextButton(onClick = { picking = !picking; if (!picking) sel.clear() }) {
                    Text(if (picking) "Cancelar" else "Seleccionar", color = Amber)
                }
            },
        )
        SearchBox(filter, { filter = it }, "Buscar cartas")
        if (sl) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedButton(onClick = { dropPicker = true }, modifier = Modifier.weight(1f)) {
                Text("Drop: " + (drop?.let { SecretLair.short(it) } ?: "Todos") + " ▾", maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            if (drop != null) TextButton(onClick = { drop = null }) { Text("Todos") }
        }
        if (sl && dropPicker) DropPickerDialog(set.code, drop, { drop = it; dropPicker = false }) { dropPicker = false }
        if (picking) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (sel.isEmpty()) "Toca las cartas que quieras añadir" else "${sel.size} seleccionadas",
                color = Amber, modifier = Modifier.weight(1f))
            androidx.compose.material3.Button(enabled = sel.isNotEmpty(), onClick = { addDialog = true }) { Text("Añadir a…") }
        }
        addedMsg?.let { Text(it, color = Up, modifier = Modifier.padding(horizontal = 12.dp)) }
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Ordenar:", color = Muted, style = MaterialTheme.typography.bodySmall)
            SetSort.entries.forEach { s ->
                TextButton(onClick = { sort = s }) { Text(s.label, color = if (s == sort) Amber else Muted) }
            }
        }
        val list = cards
        when {
            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
            list.isEmpty() -> EmptyState(
                if (set.game == Game.PALWORLD) "CardTrader todavía no tiene cartas de esta edición (suele pasar con las que aún no han salido). Vuelve a mirar más adelante."
                else "No se han podido cargar las cartas de esta edición."
            )
            else -> {
                val f = filter.trim().lowercase()
                val dropNums = drop?.let { d -> SecretLair.drops.orEmpty().firstOrNull { it.name == d && it.set.equals(set.code, true) }?.numbers }
                // La edición SLD es enorme y no se cargan todas sus cartas: las del drop se piden aparte
                var dropCards by remember(drop, dropNums) { mutableStateOf<List<Card>?>(null) }
                LaunchedEffect(drop, dropNums) {
                    dropCards = null
                    if (dropNums != null) {
                        val have = list.filter { it.number in dropNums }
                        val rest = dropNums - have.map { it.number }.toSet()
                        dropCards = have + (if (rest.isEmpty()) emptyList() else CardApi.mtgByNumbers(set.code, rest))
                    }
                }
                if (dropNums != null && dropCards == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
                val inDrop = if (dropNums == null) list else dropCards.orEmpty()
                val filtered = if (f.isEmpty()) inDrop else inDrop.filter { f in it.name.lowercase() || f in it.typeLine.lowercase() }
                val sorted = when (sort) {
                    SetSort.NUMBER -> filtered.sortedWith(
                        compareBy<Card>({ it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE }, { it.number })
                    )
                    SetSort.PRICE -> filtered.sortedByDescending { it.price ?: it.foilPrice ?: 0.0 }
                    SetSort.NAME -> filtered.sortedBy { it.name }
                }
                CardGrid(sorted, vm, selected = if (picking) sel.toSet() else null,
                    onToggle = { c -> picking = true; if (c.key in sel) sel.remove(c.key) else sel.add(c.key) })
                if (addDialog) AddManyDialog(vm, set.game, list.filter { it.key in sel }, onDismiss = { addDialog = false }) { n, where ->
                    addDialog = false; picking = false; sel.clear(); addedMsg = "✓ $n cartas añadidas a «$where»"
                }
            }
        }
    }
}


/** Elegir colección o lista (o crear una) para añadir varias cartas de una edición. */
@Composable
private fun AddManyDialog(vm: AppViewModel, game: Game, cards: List<Card>, onDismiss: () -> Unit, onDone: (Int, String) -> Unit) {
    var isList by remember { mutableStateOf(false) }
    val options = if (isList) vm.listsFor(game) else vm.collectionsFor(game).filter { !vm.isLocked(it.id) }
    var target by remember(isList) { mutableStateOf(options.firstOrNull()?.id ?: "__new") }
    var newName by remember { mutableStateOf("") }
    var foil by remember { mutableStateOf(false) }
    var lang by remember { mutableStateOf(vm.lastLanguage(game)) }
    var langMenu by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Añadir ${cards.size} cartas") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    androidx.compose.material3.FilterChip(!isList, { isList = false }, { Text("Colección") })
                    androidx.compose.material3.FilterChip(isList, { isList = true }, { Text("Lista") })
                }
                options.forEach { b ->
                    Row(Modifier.fillMaxWidth().clickable { target = b.id }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(target == b.id, { target = b.id })
                        Text(b.name)
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { target = "__new" }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(target == "__new", { target = "__new" })
                    Text(if (isList) "Nueva lista" else "Nueva colección")
                }
                if (target == "__new") androidx.compose.material3.OutlinedTextField(newName, { newName = it }, singleLine = true,
                    label = { Text("Nombre") }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(foil, { foil = it }); Text("Foil")
                    Spacer(Modifier.width(12.dp))
                    Box {
                        TextButton(onClick = { langMenu = true }) { Text("Idioma: " + languageLabel(lang) + " ▾") }
                        androidx.compose.material3.DropdownMenu(langMenu, { langMenu = false }) {
                            languagesFor(game).forEach { (code, label) ->
                                androidx.compose.material3.DropdownMenuItem(text = { Text(label) }, onClick = { lang = code; langMenu = false })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = target != "__new" || newName.isNotBlank(), onClick = {
                val b = if (target == "__new") vm.addBinder(newName.trim(), isList, game) else null
                val id = b?.id ?: target
                val name = b?.name ?: options.firstOrNull { it.id == id }?.name.orEmpty()
                onDone(vm.addCardsToBinder(cards, id, foil, lang, vm.lastCondition()), name)
            }) { Text("Añadir") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}


/** Lista de drops de Secret Lair con buscador, los más nuevos primero. */
@Composable
private fun DropPickerDialog(setCode: String, current: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val all = SecretLair.drops.orEmpty().filter { it.set.equals(setCode, true) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Drops de Secret Lair") },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(q, { q = it }, singleLine = true, label = { Text("Buscar drop") },
                    modifier = Modifier.fillMaxWidth())
                when {
                    SecretLair.loading && all.isEmpty() -> Text("Cargando la lista de drops…", color = Muted)
                    all.isEmpty() -> Text("No se ha podido cargar la lista de drops (sin conexión o aún no publicada).", color = Down)
                }
                TextButton(onClick = { onPick(null) }) { Text("Todos (${all.sumOf { it.numbers.size }} cartas en drops)") }
                val words = q.lowercase().split(" ").filter { it.isNotBlank() }
                val shown = all.filter { d -> words.all { d.name.lowercase().contains(it) } }
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(shown) { d ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(d.name) }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(SecretLair.short(d.name), fontWeight = if (d.name == current) FontWeight.Bold else FontWeight.Normal,
                                    color = if (d.name == current) Amber else Color.Unspecified)
                                Text("${d.date} · ${d.numbers.size} cartas", color = Muted, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}
