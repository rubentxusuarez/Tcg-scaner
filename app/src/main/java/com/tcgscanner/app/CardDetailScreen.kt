package com.tcgscanner.app

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

@Composable
fun CardDetailScreen(vm: AppViewModel, card: Card, fromEntry: CollectionEntry?) {
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var versions by remember { mutableStateOf<List<Card>?>(null) }
    var extras by remember { mutableStateOf<CardExtras?>(null) }
    var addDialog by remember { mutableStateOf(false) }
    var deckDialog by remember { mutableStateOf(false) }
    var versionFilter by remember { mutableStateOf("") }
    var zoom by remember { mutableStateOf(false) }

    LaunchedEffect(card.key) { versions = CardApi.versions(card) }
    LaunchedEffect(card.key) { if (card.game == Game.MTG) extras = CardApi.extras(card) }

    val tabs = if (card.game == Game.MTG) listOf("Versiones", "Reglas") else listOf("Versiones")
    val owned = vm.collection.filter { it.card.key == card.key }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        // Cabecera con la ilustración de fondo y la carta delante
        item {
            Box(Modifier.fillMaxWidth().height(380.dp)) {
                AsyncImage(card.artUrl ?: card.imageUrl, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(), alpha = 0.35f)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Bg))))
                AsyncImage(
                    card.imageUrl, card.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.align(Alignment.Center).padding(top = 24.dp).height(330.dp)
                        .aspectRatio(63f / 88f).clip(RoundedCornerShape(14.dp)).clickable { zoom = true },
                )
                IconButton(
                    onClick = { vm.back() },
                    modifier = Modifier.padding(8.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
                ) { Icon(Icons.Default.ArrowBack, "Atrás") }
            }
        }

        // Nombre, tipo, coste, estadísticas y texto
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(card.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    if (card.game == Game.MTG) ManaCost(card.cost) else if (card.cost.isNotBlank()) Text(card.cost, color = Amber)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(card.typeLine, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (card.stats.isNotBlank()) Text(card.stats, fontWeight = FontWeight.Bold)
                }
                if (card.text.isNotBlank() || card.flavor.isNotBlank()) {
                    Pad(8)
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).padding(12.dp)) {
                        if (card.text.isNotBlank()) Text(card.text)
                        if (card.flavor.isNotBlank()) {
                            if (card.text.isNotBlank()) Pad(8)
                            Text(card.flavor, fontStyle = FontStyle.Italic, color = Muted)
                        }
                    }
                }
                Pad(6)
                Text(
                    listOfNotNull(
                        card.setName.ifBlank { null }, card.number.ifBlank { null }, card.rarity.ifBlank { null },
                        card.artist.ifBlank { null }?.let { "Ilus. $it" },
                    ).joinToString(" · "),
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        // Acciones
        item {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { addDialog = true }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black),
                ) { Text("Añadir") }
                OutlinedButton(onClick = { deckDialog = true }, modifier = Modifier.weight(1f)) { Text("A un mazo") }
                card.url?.let { url ->
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }) { Text("Web") }
                }
            }
        }

        // Lo que tienes de esta carta
        if (owned.isNotEmpty()) {
            item { SectionTitle("En tu colección", Modifier.padding(start = 16.dp)) }
            items(owned, key = { "own-" + it.id }) { e ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(8.dp)).background(Panel).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(vm.binderName(e.binderId) + if (e.foil) " · Foil" else "")
                        Text(formatPrice(e.unitPrice, card.currency), color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { vm.changeQuantity(e, -1) }) { Text("−") }
                    Text("${e.quantity}", fontWeight = FontWeight.Bold)
                    TextButton(onClick = { vm.changeQuantity(e, 1) }) { Text("+") }
                    MoveMenu(vm, e)
                }
            }
        }

        // Precios
        if (card.prices.isNotEmpty()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    SectionTitle("Precios")
                    PriceTable(card.prices)
                }
            }
        }

        // Pestañas Versiones / Reglas
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                tabs.forEachIndexed { i, t ->
                    val sel = i == tab
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(50))
                            .background(if (sel) Amber else Color.Transparent)
                            .border(1.dp, if (sel) Amber else Muted, RoundedCornerShape(50))
                            .clickable { tab = i }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(t, color = if (sel) Color.Black else Amber, fontWeight = FontWeight.Bold) }
                }
            }
        }

        if (tab == 0) {
            val list = versions
            if (list == null) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = Amber) }
            } else {
                if (list.size > 6) item { SearchBox(versionFilter, { versionFilter = it }, "Filtrar ediciones") }
                val f = versionFilter.trim().lowercase()
                val shown = list.filter { f.isEmpty() || f in it.setName.lowercase() || f in it.setCode.lowercase() }
                items(shown) { v ->
                    VersionRow(v, current = v.key == card.key) { if (v.key != card.key) vm.open(Route.CardDetail(v)) }
                }
            }
        } else {
            val ex = extras
            if (ex == null) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = Amber) }
            } else {
                item { Legalities(ex.legalities) }
                item { SectionTitle("Reglas", Modifier.padding(start = 16.dp, top = 8.dp)) }
                if (ex.rulings.isEmpty()) item { Text("No hay aclaraciones para esta carta.", color = Muted, modifier = Modifier.padding(horizontal = 16.dp)) }
                items(ex.rulings) { r ->
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text(r.text)
                        Text(r.date, color = Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    if (zoom) AlertDialog(
        onDismissRequest = { zoom = false },
        confirmButton = { TextButton(onClick = { zoom = false }) { Text("Cerrar") } },
        text = {
            AsyncImage(card.imageUrl, card.name, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f).clip(RoundedCornerShape(12.dp)))
        },
    )

    if (addDialog) AddToCollectionDialog(vm, card, onDismiss = { addDialog = false }) { binder, foil, qty ->
        vm.add(card, foil, qty, binder)
        addDialog = false
        Toast.makeText(context, "Añadida a ${vm.binderName(binder)}", Toast.LENGTH_SHORT).show()
    }
    if (deckDialog) PickDeckDialog(vm, card, onDismiss = { deckDialog = false }) { deck, board ->
        vm.addToDeck(deck.id, card, 1, board)
        deckDialog = false
        Toast.makeText(context, "Añadida a ${deck.name}", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun PriceTable(rows: List<PriceRow>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).padding(12.dp)) {
        Row {
            Spacer(Modifier.weight(1.2f))
            Text("Normal", Modifier.weight(1f), fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
            Text("Foil", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = Amber, textAlign = TextAlign.End)
        }
        rows.forEach { r ->
            Row(Modifier.padding(top = 4.dp)) {
                Text(r.source, Modifier.weight(1.2f), color = Muted)
                Text(formatPrice(r.normal, r.currency), Modifier.weight(1f), textAlign = TextAlign.End)
                Text(formatPrice(r.foil, r.currency), Modifier.weight(1f), textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun VersionRow(v: Card, current: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp)).background(if (current) Panel2 else Panel)
            .clickable(onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(v.imageUrl, null, contentScale = ContentScale.Crop,
            modifier = Modifier.width(54.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(4.dp)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                v.setName + if (v.setCode.isNotBlank()) " (${v.setCode})" else "",
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text("#${v.number}" + if (v.rarity.isNotBlank()) " · ${v.rarity}" else "", color = Muted,
                style = MaterialTheme.typography.bodySmall)
            v.prices.firstOrNull()?.let { p ->
                Row {
                    Text("Normal " + formatPrice(p.normal, p.currency), style = MaterialTheme.typography.bodySmall)
                    if (p.foil != null) {
                        Spacer(Modifier.width(10.dp))
                        Text("Foil " + formatPrice(p.foil, p.currency), style = MaterialTheme.typography.bodySmall, color = Amber)
                    }
                }
            }
        }
        if (current) Text("Esta", color = Amber, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Legalities(list: List<Pair<String, String>>) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        SectionTitle("Legalidades")
        list.chunked(2).forEach { pair ->
            Row(Modifier.padding(vertical = 3.dp)) {
                pair.forEach { (format, status) ->
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        val (label, bg) = when (status) {
                            "legal" -> "Legal" to Up
                            "banned" -> "Prohibida" to Down
                            "restricted" -> "Restringida" to Color(0xFFFFA726)
                            else -> "No legal" to Panel2
                        }
                        Box(
                            Modifier.width(84.dp).clip(RoundedCornerShape(4.dp)).background(bg).padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White) }
                        Spacer(Modifier.width(8.dp))
                        Text(format, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MoveMenu(vm: AppViewModel, e: CollectionEntry) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("Mover") }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            vm.binders.filter { it.id != e.binderId }.forEach { b ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(b.name) }, onClick = { open = false; vm.move(e, b.id) })
            }
        }
    }
}

@Composable
fun AddToCollectionDialog(vm: AppViewModel, card: Card, onDismiss: () -> Unit, onAdd: (String, Boolean, Int) -> Unit) {
    var binder by remember { mutableStateOf(vm.scanBinder.takeIf { id -> vm.binders.any { it.id == id } } ?: Binder.MAIN) }
    var foil by remember { mutableStateOf(false) }
    var qty by remember { mutableIntStateOf(1) }
    var newBinder by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Añadir a la colección") },
        text = {
            Column {
                Text(card.name, fontWeight = FontWeight.Bold)
                Text("${card.setName} · ${card.number}", color = Muted, style = MaterialTheme.typography.bodySmall)
                Pad(8)
                Text("Carpeta", color = Muted, style = MaterialTheme.typography.bodySmall)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(vm.binders, key = { it.id }) { b ->
                        FilterChip(b.id == binder, { binder = b.id }, { Text(b.name) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Amber, selectedLabelColor = Color.Black))
                    }
                    item { FilterChip(false, { newBinder = true }, { Text("+ Nueva") }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(foil, { foil = it })
                    Text("Foil")
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { if (qty > 1) qty-- }) { Text("−") }
                    Text("$qty", fontWeight = FontWeight.Bold)
                    TextButton(onClick = { qty++ }) { Text("+") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(binder, foil, qty) }) { Text("Añadir") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
    if (newBinder) NameDialog("Nueva carpeta", confirm = "Crear", onDismiss = { newBinder = false }) {
        binder = vm.addBinder(it).id; newBinder = false
    }
}

@Composable
private fun PickDeckDialog(vm: AppViewModel, card: Card, onDismiss: () -> Unit, onPick: (Deck, Board) -> Unit) {
    val decks = vm.decks.filter { it.game == card.game }
    var board by remember { mutableStateOf(Board.MAIN) }
    var create by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Añadir a un mazo") },
        text = {
            Column {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(Board.entries) { b ->
                        FilterChip(b == board, { board = b }, { Text(b.label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Amber, selectedLabelColor = Color.Black))
                    }
                }
                if (decks.isEmpty()) Text("No tienes mazos de ${card.game.short}.", color = Muted)
                decks.forEach { d ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(d, board) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name, fontWeight = FontWeight.SemiBold)
                            Text("${d.format} · ${d.count} cartas", color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        ColorDots(d.colors)
                    }
                }
                TextButton(onClick = { create = true }) { Text("+ Crear mazo nuevo") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
    if (create) NameDialog("Nuevo mazo de ${card.game.short}", confirm = "Crear", onDismiss = { create = false }) {
        val d = vm.addDeck(it, card.game, formatsFor(card.game).first())
        create = false
        onPick(d, board)
    }
}
