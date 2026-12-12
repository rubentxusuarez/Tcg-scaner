package com.tcgscanner.app

import androidx.compose.foundation.clickable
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
fun CardGrid(cards: List<Card>, vm: AppViewModel, header: (@Composable () -> Unit)? = null) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (header != null) item(span = { GridItemSpan(maxLineSpan) }) { header() }
        itemsIndexed(cards, key = { i, c -> c.key + "#" + i }) { _, c ->
            CardTile(c, quantity = vm.ownedCount(c)) { vm.open(Route.CardDetail(c)) }
        }
    }
}

enum class SetSort(val label: String) { NUMBER("Número"), PRICE("Precio"), NAME("Nombre") }

@Composable
fun SetCardsScreen(vm: AppViewModel, set: SetInfo) {
    var cards by remember { mutableStateOf<List<Card>?>(vm.setCardsCache[set.game.name + set.code]) }
    var filter by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(SetSort.NUMBER) }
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
        )
        SearchBox(filter, { filter = it }, "Buscar cartas")
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Ordenar:", color = Muted, style = MaterialTheme.typography.bodySmall)
            SetSort.entries.forEach { s ->
                TextButton(onClick = { sort = s }) { Text(s.label, color = if (s == sort) Amber else Muted) }
            }
        }
        val list = cards
        when {
            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
            list.isEmpty() -> EmptyState("No se han podido cargar las cartas de esta edición.")
            else -> {
                val f = filter.trim().lowercase()
                val filtered = if (f.isEmpty()) list else list.filter { f in it.name.lowercase() || f in it.typeLine.lowercase() }
                val sorted = when (sort) {
                    SetSort.NUMBER -> filtered.sortedWith(
                        compareBy<Card>({ it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE }, { it.number })
                    )
                    SetSort.PRICE -> filtered.sortedByDescending { it.price ?: it.foilPrice ?: 0.0 }
                    SetSort.NAME -> filtered.sortedBy { it.name }
                }
                CardGrid(sorted, vm)
            }
        }
    }
}
