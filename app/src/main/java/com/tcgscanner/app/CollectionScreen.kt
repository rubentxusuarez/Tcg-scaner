package com.tcgscanner.app

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import coil.compose.AsyncImage

/** Valor actual y valor al añadir, en la moneda principal de la lista. */
private data class Value(val now: Double, val before: Double, val currency: String)

private fun valueOf(entries: List<CollectionEntry>): Value {
    val cur = entries.groupBy { it.card.currency }.filterKeys { it.isNotBlank() }
        .maxByOrNull { g -> g.value.sumOf { it.total } }?.key ?: "EUR"
    val same = entries.filter { it.card.currency == cur }
    return Value(same.sumOf { it.total }, same.sumOf { it.addedTotal }, cur)
}

@Composable
fun NameDialog(title: String, initial: String = "", confirm: String = "Guardar", onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Nombre") }) },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
fun CollectionScreen(vm: AppViewModel) {
    val context = LocalContext.current
    var newBinder by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.openOutputStream(uri)?.use { vm.exportCsv(it) } }
                .onSuccess { Toast.makeText(context, "Colección exportada", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "Error al exportar", Toast.LENGTH_SHORT).show() }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 90.dp)) {
            item {
                TopBar("Colección", actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Actualizar precios") }, onClick = { menu = false; vm.refreshPrices() })
                            DropdownMenuItem(text = { Text("Exportar CSV") }, onClick = { menu = false; exporter.launch("coleccion_tcg.csv") })
                        }
                    }
                })
            }
            item {
                val v = valueOf(vm.collection)
                val segments = vm.binders.map { b ->
                    vm.collection.filter { it.binderId == b.id }.sumOf { it.total }.toFloat() to binderColor(b.color)
                }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    ValueRing(segments, Modifier.size(190.dp)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ChangeText(v.now, v.before, v.currency)
                            Text(formatPrice(v.now, v.currency), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("${vm.collection.sumOf { it.quantity }} cartas", color = Muted)
                        }
                    }
                    val others = formatTotals(vm.collection.map { it.total to it.card.currency })
                    if (others.contains("+")) Text(others, color = Muted, style = MaterialTheme.typography.bodySmall)
                    vm.refreshing?.let { Text(it, color = Amber, style = MaterialTheme.typography.bodySmall) }
                }
                Pad(12)
                BigButton("Toda la colección") { vm.open(Route.BinderView(null)) }
                Pad(8)
                BigButton("Mazos") { vm.selectTab(Tab.DECKS) }
                SearchBox(filter, { filter = it }, "Buscar carpetas")
            }
            val f = filter.trim().lowercase()
            items(vm.binders.filter { f.isEmpty() || f in it.name.lowercase() }, key = { it.id }) { b ->
                val entries = vm.collection.filter { it.binderId == b.id }
                BinderRow(b, entries) { vm.open(Route.BinderView(b.id)) }
                Pad(8)
            }
        }
        FloatingActionButton(
            onClick = { newBinder = true }, containerColor = Amber, contentColor = Color.Black,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Default.Add, "Nueva carpeta") }
    }

    if (newBinder) NameDialog("Nueva carpeta", confirm = "Crear", onDismiss = { newBinder = false }) {
        vm.addBinder(it); newBinder = false
    }
}

@Composable
private fun BigButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).clickable(onClick = onClick)
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun BinderRow(b: Binder, entries: List<CollectionEntry>, onClick: () -> Unit) {
    val v = valueOf(entries)
    val art = entries.maxByOrNull { it.unitPrice ?: 0.0 }?.card?.let { it.artUrl ?: it.imageUrl }
    Box(
        Modifier.fillMaxWidth().height(92.dp).clip(RoundedCornerShape(12.dp)).background(Panel)
            .clickable(onClick = onClick),
    ) {
        if (art != null) {
            AsyncImage(art, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.45f)
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent))))
        Row(Modifier.fillMaxSize().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(6.dp).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(binderColor(b.color)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(b.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${entries.sumOf { it.quantity }} cartas", color = Color.White.copy(alpha = 0.8f))
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(formatPrice(v.now, v.currency), fontWeight = FontWeight.Bold)
                ChangeText(v.now, v.before, v.currency)
            }
        }
    }
}

enum class EntrySort(val label: String) { RECENT("Recientes"), PRICE("Precio"), NAME("Nombre"), SET("Edición") }

@Composable
fun BinderScreen(vm: AppViewModel, binderId: String?) {
    var filter by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(EntrySort.RECENT) }
    var grid by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var onlyGame by remember { mutableStateOf(false) }

    val all = vm.entriesOf(binderId)
    val title = if (binderId == null) "Toda la colección" else vm.binderName(binderId)
    val v = valueOf(all)

    Column(Modifier.fillMaxSize()) {
        TopBar(
            title, subtitle = "${all.sumOf { it.quantity }} cartas · ${formatPrice(v.now, v.currency)}",
            onBack = { vm.back() },
            actions = {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(if (grid) "Ver como lista" else "Ver como cuadrícula") },
                            onClick = { menu = false; grid = !grid })
                        DropdownMenuItem(text = { Text(if (onlyGame) "Mostrar todos los juegos" else "Solo ${vm.game.short}") },
                            onClick = { menu = false; onlyGame = !onlyGame })
                        if (binderId != null) {
                            DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menu = false; rename = true })
                            if (binderId != Binder.MAIN) {
                                DropdownMenuItem(text = { Text("Eliminar carpeta") }, onClick = { menu = false; confirmDelete = true })
                            }
                        }
                    }
                }
            },
        )
        SearchBox(filter, { filter = it }, "Buscar en ${title.lowercase()}")
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            EntrySort.entries.forEach { s ->
                TextButton(onClick = { sort = s }) { Text(s.label, color = if (s == sort) Amber else Muted) }
            }
        }
        val f = filter.trim().lowercase()
        val shown = all
            .filter { !onlyGame || it.card.game == vm.game }
            .filter { f.isEmpty() || f in it.card.name.lowercase() || f in it.card.setName.lowercase() || f in it.card.number.lowercase() }
            .let { l ->
                when (sort) {
                    EntrySort.RECENT -> l.sortedByDescending { it.addedAt }
                    EntrySort.PRICE -> l.sortedByDescending { it.unitPrice ?: 0.0 }
                    EntrySort.NAME -> l.sortedBy { it.card.name }
                    EntrySort.SET -> l.sortedWith(compareBy({ it.card.setName }, { it.card.number }))
                }
            }

        if (shown.isEmpty()) {
            EmptyState(if (all.isEmpty()) "Esta carpeta está vacía.\nEscanea o busca cartas para añadirlas." else "Sin resultados.")
        } else if (grid) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3), contentPadding = PaddingValues(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shown, key = { it.id }) { e ->
                    CardTile(e.card, e.foil, e.quantity) { vm.open(Route.CardDetail(e.card, e)) }
                }
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(shown, key = { it.id }) { e -> EntryRow(vm, e) }
            }
        }
    }

    if (rename && binderId != null) NameDialog("Renombrar carpeta", vm.binderName(binderId), onDismiss = { rename = false }) {
        vm.renameBinder(binderId, it); rename = false
    }
    if (confirmDelete && binderId != null) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("¿Eliminar «${vm.binderName(binderId)}»?") },
        text = { Text("Las cartas pasarán a la Colección general.") },
        confirmButton = { TextButton(onClick = { vm.deleteBinder(binderId); confirmDelete = false; vm.back() }) { Text("Eliminar") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun EntryRow(vm: AppViewModel, e: CollectionEntry) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel)
            .clickable { vm.open(Route.CardDetail(e.card, e)) }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            e.card.imageUrl, null, contentScale = ContentScale.Crop,
            modifier = Modifier.width(46.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(4.dp)),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(e.card.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${e.card.setName} · ${e.card.number}" + if (e.foil) " · FOIL" else "",
                style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(formatPrice(e.unitPrice, e.card.currency), color = Amber, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { vm.changeQuantity(e, -1) }) { Text("−") }
        Text("${e.quantity}", fontWeight = FontWeight.Bold)
        TextButton(onClick = { vm.changeQuantity(e, 1) }) { Text("+") }
    }
}
