package com.tcgscanner.app

import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(vm: AppViewModel) {
    var settings by remember { mutableStateOf(false) }
    var gear by remember { mutableStateOf(false) }
    if (settings) BackupDialog(vm) { settings = false }
    var sets by remember(vm.game, vm.resumeTick) { mutableStateOf(vm.cachedSets(vm.game)) }
    LaunchedEffect(vm.game, vm.resumeTick) {
        if (sets == null && vm.game.hasSets) {
            val loaded = CardApi.sets(vm.game)
            if (loaded.isNotEmpty()) vm.storeSets(vm.game, loaded)
            sets = loaded
        }
    }

    // Arriba fijo (cabecera, juego, colección y botones); abajo se desplaza la lista con las ediciones en vertical
    var setSearch by remember(vm.game) { mutableStateOf(false) }
    var q by remember(vm.game) { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "TCG Lens", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (vm.update != null) {
                    TextButton(onClick = { vm.updateDismissed = false }) { Text("Actualizar", color = Amber) }
                }
                TextButton(onClick = { vm.openCardTrader() }) { Text("CardTrader", color = Amber) }
                Box {
                    IconButton(onClick = { gear = true }) { Icon(Icons.Default.Settings, "Ajustes") }
                    DropdownMenu(expanded = gear, onDismissRequest = { gear = false }) {
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        DropdownMenuItem(text = { Text("🔄 Buscar actualizaciones (tienes la build ${Updater.currentBuild})") },
                            onClick = {
                                gear = false
                                android.widget.Toast.makeText(ctx, "Comprobando…", android.widget.Toast.LENGTH_SHORT).show()
                                vm.checkUpdates { found ->
                                    if (!found) android.widget.Toast.makeText(ctx,
                                        "No hay una build nueva (o no se pudo comprobar). Si crees que sí, usa «Descargar la última versión».",
                                        android.widget.Toast.LENGTH_LONG).show()
                                }
                            })
                        DropdownMenuItem(text = { Text("⬇ Descargar la última versión (navegador)") },
                            onClick = {
                                gear = false
                                runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(APK_URL))) }
                            })
                        DropdownMenuItem(text = { Text("Copia de seguridad") },
                            onClick = { gear = false; settings = true })
                        DropdownMenuItem(text = { Text("Base de cartas (descargadas)") },
                            onClick = { gear = false; vm.showBase = true })
                        DropdownMenuItem(
                            text = { Text(if (vm.ctPriceRef) "Precios: CardTrader Zero ✓ (pasar a Cardmarket)" else "Precios: Cardmarket ✓ (pasar a CardTrader Zero)") },
                            onClick = {
                                gear = false
                                if (!vm.ctPriceRef && vm.ctToken.isBlank()) vm.showCt = true else vm.setPriceRef(!vm.ctPriceRef)
                            })
                        DropdownMenuItem(text = { Text("CardTrader: conexión y ajustes") },
                            onClick = { gear = false; vm.showCt = true })
                        DropdownMenuItem(text = { Text("Personalizar (fondos y letra)") },
                            onClick = { gear = false; vm.showLook = true })
                        DropdownMenuItem(text = { Text("Historial de subidas a CardTrader") },
                            onClick = { gear = false; vm.showUploads = true })
                        DropdownMenuItem(text = { Text("Manual de la app") },
                            onClick = { gear = false; vm.showHelp = true })
                        DropdownMenuItem(text = { Text("Registro de la app (logs)") },
                            onClick = { gear = false; vm.showLog = true })
                        DropdownMenuItem(text = { Text("Compartir la aplicación (QR)") },
                            onClick = { gear = false; vm.showShareApp = true })
                        DropdownMenuItem(text = { Text("Enviar una sugerencia") },
                            onClick = { gear = false; vm.showSuggest = true })
                        DropdownMenuItem(text = { Text("Acerca de") },
                            onClick = { gear = false; vm.showAbout = true })
                    }
                }
            }
            if (!vm.autoBackupOn && vm.backupFolder == null) {
                Text(
                    "Copia automática desactivada · toca el engranaje",
                    color = Down, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 16.dp).clickable { settings = true },
                )
            }
            GameSelector(vm.game, vm::selectGame)
            if (vm.game == Game.MTG) Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.material3.OutlinedButton(onClick = { vm.open(Route.Rules) }, modifier = Modifier.weight(1f)) {
                    Text("📖 Reglas")
                }
                androidx.compose.material3.OutlinedButton(onClick = { vm.open(Route.Combos) }, modifier = Modifier.weight(1f)) {
                    Text("♾ Commander")
                }
            }
        }

        // Resumen del valor de la colección
        Column {
            val entries = vm.ownedHere
            val segments = vm.collections.map { b ->
                entries.filter { it.binderId == b.id }.sumOf { it.total }.toFloat() to binderColor(b.color)
            }
            val totals = entries.map { it.total to it.card.currency }
            val mainCur = totals.groupBy { it.second }.maxByOrNull { g -> g.value.sumOf { it.first } }?.key ?: "EUR"
            val now = entries.filter { it.card.currency == mainCur }.sumOf { it.total }
            val before = entries.filter { it.card.currency == mainCur }.sumOf { it.addedTotal }
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .clickable { vm.selectTab(Tab.COLLECTION) },
                colors = CardDefaults.cardColors(containerColor = Panel),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    ValueRing(segments, Modifier.size(104.dp)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ChangeText(now, before, mainCur)
                            Text(formatPrice(now, mainCur), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                            Text("${entries.sumOf { it.quantity }} cartas", color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Tu colección", fontWeight = FontWeight.Bold)
                        Text(formatTotals(totals), color = Amber, style = MaterialTheme.typography.bodySmall)
                        Pad(6)
                        Game.entries.forEach { g ->
                            val n = entries.filter { it.card.game == g }.sumOf { it.quantity }
                            if (n > 0) Text("${g.short}: $n", style = MaterialTheme.typography.bodySmall, color = Muted)
                        }
                        Pad(6)
                        OutlinedButton(onClick = vm::refreshPrices, enabled = vm.refreshing == null) {
                            Text(vm.refreshing ?: "Actualizar precios", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        Column {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.selectTab(Tab.SCAN) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black),
                ) { Text("Escanear", maxLines = 1, softWrap = false) }
                OutlinedButton(onClick = { vm.selectTab(Tab.SEARCH) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)) {
                    Text("Buscar", maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = { vm.selectTab(Tab.DECKS) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)) {
                    Text("Mazos", maxLines = 1, softWrap = false)
                }
            }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
        // Últimas cartas añadidas
        val recent = vm.collection.sortedByDescending { it.addedAt }.take(15)
        if (recent.isNotEmpty()) {
            item { SectionTitle("Añadidas recientemente", Modifier.padding(start = 16.dp, top = 12.dp)) }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recent, key = { it.id }) { e ->
                        Box(Modifier.width(104.dp)) {
                            CardTile(e.card, e.foil, e.quantity) { vm.open(Route.CardDetail(e.card, e)) }
                        }
                    }
                }
            }
        }

        // Mazos
        if (vm.decks.isNotEmpty()) {
            item { SectionTitle("Tus mazos", Modifier.padding(start = 16.dp, top = 12.dp)) }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(vm.decks, key = { it.id }) { d ->
                        Box(Modifier.width(200.dp).height(110.dp)) { DeckTile(d) { vm.open(Route.DeckView(d.id)) } }
                    }
                }
            }
        }

        // Ediciones del juego seleccionado, en vertical; el título (con la lupa) se queda arriba al desplazar
        if (vm.game.hasSets) {
            fun norm(x: String) = java.text.Normalizer.normalize(x.lowercase(), java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^a-z0-9 ]"), "")
            stickyHeader {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                    Row(Modifier.fillMaxWidth().height(40.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("Ediciones de ${vm.game.short}" + (sets?.let { " (${it.size})" } ?: ""), Modifier.weight(1f))
                        IconButton(onClick = { setSearch = !setSearch; if (!setSearch) q = "" }) {
                            Icon(if (setSearch) Icons.Default.Close else Icons.Default.Search, "Buscar edición", tint = Amber)
                        }
                    }
                    // Buscador compacto (una línea fina) para dejar sitio a la lista
                    if (setSearch) {
                        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                        androidx.compose.foundation.text.BasicTextField(
                            q, { q = it }, singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(Amber),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp).height(40.dp)
                                .focusRequester(focus),
                            decorationBox = { inner ->
                                Row(
                                    Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)).background(Panel)
                                        .border(1.dp, Amber.copy(alpha = 0.7f), RoundedCornerShape(20.dp)).padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Default.Search, null, tint = Muted, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Box(Modifier.weight(1f)) {
                                        if (q.isEmpty()) Text("Nombre o código (dominance, OP-12…)", color = Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                        inner()
                                    }
                                }
                            },
                        )
                    }
                }
            }
            val list = sets
            if (vm.game == Game.PALWORLD && vm.ctToken.isBlank()) item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text("Las cartas de Palworld se leen del catálogo de CardTrader: conecta tu cuenta para verlas.", color = Muted)
                    TextButton(onClick = { vm.showCt = true }) { Text("Conectar con CardTrader", color = Amber) }
                }
            }
            else if (list == null) item { Text("Cargando…", color = Muted, modifier = Modifier.padding(horizontal = 16.dp)) }
            else {
                val words = norm(q).split(" ").filter { it.isNotBlank() }
                val found = if (words.isEmpty()) list else list.filter { s ->
                    val hay = norm(s.name) + " " + norm(s.code.substringAfter(':'))
                    words.all { hay.contains(it) }
                }
                if (found.isEmpty()) item { Text("No hay ninguna edición con «$q».", color = Muted, modifier = Modifier.padding(horizontal = 16.dp)) }
                items(found, key = { "set:" + it.code }) { s -> SetRow(s) { vm.open(Route.SetCards(s)) } }
            }
        }
        }
    }
}

@Composable
private fun SetRow(s: SetInfo, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp).clip(RoundedCornerShape(12.dp)).background(Panel)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SetIcon(s, 24)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(s.code.substringAfter(':').uppercase(), s.released, if (s.cardCount > 0) "${s.cardCount} cartas" else "")
                .filter { it.isNotBlank() }.joinToString(" · "), color = Muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun SetChip(s: SetInfo, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).background(Panel).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SetIcon(s, 22)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(150.dp),
                style = MaterialTheme.typography.bodyMedium)
            if (s.released.isNotBlank()) Text(s.released, color = Muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun SetIcon(s: SetInfo, size: Int) {
    if (s.iconUrl != null) {
        AsyncImage(
            model = s.iconUrl, contentDescription = null, modifier = Modifier.size(size.dp),
            colorFilter = ColorFilter.tint(Color.White), contentScale = ContentScale.Fit,
        )
    } else {
        // Sin símbolo: se pone el código completo (OP-18, EB-02, ST-21…)
        Box(
            Modifier.height(size.dp).widthIn(min = size.dp).clip(RoundedCornerShape(4.dp)).background(Panel2).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(s.code.substringAfter(':').uppercase(), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
        }
    }
}
