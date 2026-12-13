package com.tcgscanner.app

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import androidx.lifecycle.viewModelScope

/** Valor actual y valor al añadir, en la moneda principal de la lista. */
private data class Value(val now: Double, val before: Double, val currency: String)

private fun valueOf(entries: List<CollectionEntry>): Value {
    val cur = entries.groupBy { it.card.currency }.filterKeys { it.isNotBlank() }
        .maxByOrNull { g -> g.value.sumOf { it.total } }?.key ?: "EUR"
    val same = entries.filter { it.card.currency == cur }
    return Value(same.sumOf { it.total }, same.sumOf { it.addedTotal }, cur)
}

private fun safeFileName(s: String) = s.replace(Regex("""[^\p{L}\p{N}_-]+"""), "_").trim('_').ifBlank { "coleccion" }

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

/** Lanza el selector de archivo para guardar un CSV (formato Cardmarket o, con [cardTrader], el de CardTrader). */
@Composable
fun rememberCsvExporter(vm: AppViewModel, cardTrader: Boolean = false): (String?, String) -> Unit {
    val context = LocalContext.current
    val target = remember { arrayOfNulls<String>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    if (cardTrader) vm.exportCardTrader(it, target[0]) else vm.exportCsv(it, target[0])
                }
            }
                .onSuccess { Toast.makeText(context, "CSV exportado", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "Error al exportar", Toast.LENGTH_SHORT).show() }
        }
    }
    return { id, name -> target[0] = id; launcher.launch(safeFileName(name) + (if (cardTrader) " CardTrader" else "") + ".csv") }
}

@Composable
fun CollectionScreen(vm: AppViewModel) {
    var settings by remember { mutableStateOf(false) }
    if (settings) BackupDialog(vm) { settings = false }
    var creating by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val listsTab = vm.collectionTabLists
    val export = rememberCsvExporter(vm)
    val exportCt = rememberCsvExporter(vm, cardTrader = true)
    // Importar un CSV (Cardmarket o ManaBox): luego se elige colección, lista o una nueva
    val ctx = LocalContext.current
    val csvPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.reader().readText() } }.getOrNull()
            val name = runCatching {
                ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()?.substringBeforeLast('.') ?: "Importación"
            if (text == null) Toast.makeText(ctx, "No se ha podido leer el archivo", Toast.LENGTH_SHORT).show()
            else vm.incoming = name to text
        }
    }
    fun pickCsv() = csvPicker.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "*/*"))

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 90.dp)) {
            item {
                TopBar("Colección", actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Actualizar precios") }, onClick = { menu = false; vm.refreshPrices() })
                            DropdownMenuItem(text = { Text("Importar CSV (Cardmarket o ManaBox)…") }, onClick = { menu = false; pickCsv() })
                            DropdownMenuItem(text = { Text("Añadir mazo precon (Commander)…") },
                                onClick = { menu = false; vm.showPrecon = true })
                            DropdownMenuItem(text = { Text("Exportar todas las colecciones (CSV)") },
                                onClick = { menu = false; export(null, "coleccion_completa") })
                            DropdownMenuItem(text = { Text("Exportar todo para CardTrader (CSV)") },
                                onClick = { menu = false; exportCt(null, "coleccion_completa") })
                            DropdownMenuItem(text = { Text("CardTrader: mi stock") },
                                onClick = { menu = false; vm.open(Route.CtStock) })
                        }
                    }
                })
            }
            item {
                val owned = vm.ownedHere
                val v = valueOf(owned)
                val segments = vm.collections.map { b ->
                    owned.filter { it.binderId == b.id }.sumOf { it.total }.toFloat() to binderColor(b.color)
                }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    ValueRing(segments, Modifier.size(190.dp)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ChangeText(v.now, v.before, v.currency)
                            Text(formatPrice(v.now, v.currency), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("${owned.sumOf { it.quantity }} cartas", color = Muted)
                        }
                    }
                    val others = formatTotals(owned.map { it.total to it.card.currency })
                    if (others.contains("+")) Text(others, color = Muted, style = MaterialTheme.typography.bodySmall)
                    vm.refreshing?.let { Text(it, color = Amber, style = MaterialTheme.typography.bodySmall) }
                }
                Pad(8)
                TabRow(selectedTabIndex = if (listsTab) 1 else 0, containerColor = BgTop, contentColor = Amber) {
                    Tab(selected = !listsTab, onClick = { vm.collectionTabLists = false },
                        text = { Text("Colecciones (${vm.collections.size})") })
                    Tab(selected = listsTab, onClick = { vm.collectionTabLists = true },
                        text = { Text("Listas (${vm.lists.size})") })
                }
                Pad(8)
                if (!listsTab) {
                    BigButton("Ver todas mis cartas de ${vm.game.label}") { vm.open(Route.BinderView(null)) }
                    Pad(4)
                }
                androidx.compose.material3.OutlinedButton(onClick = { pickCsv() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Importar CSV (Cardmarket o ManaBox)")
                }
                Pad(4)
                SearchBox(filter, { filter = it }, if (listsTab) "Buscar listas" else "Buscar colecciones")
            }
            val f = filter.trim().lowercase()
            val shown = (if (listsTab) vm.lists else vm.collections).filter { f.isEmpty() || f in it.name.lowercase() }
            if (shown.isEmpty()) item {
                Box(Modifier.heightIn(min = 160.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        if (listsTab) "No tienes listas.\nPulsa + para crear una (deseos, ventas, cambios…)."
                        else "Pulsa + para crear una colección.",
                        color = Muted,
                    )
                }
            }
            items(shown, key = { it.id }) { b ->
                val entries = vm.entriesIn(b)
                BinderRow(if (b.locked) b.copy(name = "🔒 " + b.name) else b, entries, onColor = { vm.recolorBinder(b.id, it) }) { vm.open(Route.BinderView(b.id)) }
                Pad(8)
            }
        }
        FloatingActionButton(
            onClick = { creating = true }, containerColor = Amber, contentColor = Color.Black,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Default.Add, if (listsTab) "Nueva lista" else "Nueva colección") }
    }

    if (creating) NameDialog(if (listsTab) "Nueva lista" else "Nueva colección", confirm = "Crear", onDismiss = { creating = false }) {
        val b = vm.addBinder(it, listsTab); creating = false
        vm.open(Route.BinderView(b.id))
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
private fun BinderRow(b: Binder, entries: List<CollectionEntry>, onColor: (Int) -> Unit = {}, onClick: () -> Unit) {
    var pickColor by remember { mutableStateOf(false) }
    if (pickColor) ColorPickerDialog(b.color, onDismiss = { pickColor = false }) { onColor(it); pickColor = false }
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
            Box(Modifier.fillMaxHeight().clip(RoundedCornerShape(6.dp)).clickable { pickColor = true }.padding(horizontal = 6.dp)) {
                Box(Modifier.width(8.dp).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(binderColor(b.color)))
            }
            Spacer(Modifier.width(6.dp))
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BinderScreen(vm: AppViewModel, binderId: String?) {
    var filter by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(EntrySort.RECENT) }
    var grid by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var recolor by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var onlyGame by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CollectionEntry?>(null) }
    var importResult by remember { mutableStateOf<String?>(null) }
    // Selección múltiple (se activa dejando pulsada una carta)
    val selected = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val selecting = selected.isNotEmpty()
    var confirmRemove by remember { mutableStateOf(false) }
    var moveMenu by remember { mutableStateOf(false) }
    fun toggle(e: CollectionEntry) { if (e.id in selected) selected.remove(e.id) else selected.add(e.id) }
    androidx.activity.compose.BackHandler(enabled = selecting) { selected.clear() }
    val export = rememberCsvExporter(vm)
    val exportCt = rememberCsvExporter(vm, cardTrader = true)
    var uploadCt by remember { mutableStateOf<List<CollectionEntry>?>(null) }
    uploadCt?.let { up -> CtUploadDialog(vm, up, onUploaded = { done -> vm.removeEntries(done.map { it.id }.toSet()) }) { uploadCt = null } }
    var showImports by remember { mutableStateOf(false) }
    if (showImports) ImportHistoryDialog(vm, binderId) { showImports = false }
    val context = LocalContext.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && binderId != null) {
            val text = runCatching { context.contentResolver.openInputStream(uri)?.use { it.reader().readText() } }.getOrNull()
            if (text == null) Toast.makeText(context, "No se ha podido leer el archivo", Toast.LENGTH_SHORT).show()
            else vm.importCsv(text, binderId) { importResult = it }
        }
    }

    val shownIds = remember { arrayOf(emptyList<String>()) }
    val all = if (binderId == null) vm.ownedHere else vm.entriesOf(binderId)
    // Si alguna carta seleccionada deja de existir (p. ej. se borró), se quita de la selección
    androidx.compose.runtime.LaunchedEffect(all) {
        if (selected.any { id -> all.none { it.id == id } }) selected.removeAll { id -> all.none { it.id == id } }
    }
    val isList = binderId != null && vm.isList(binderId)
    val locked = binderId != null && vm.isLocked(binderId)
    val title = if (binderId == null) "Todas mis cartas" else vm.binderName(binderId)
    val v = valueOf(all)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (selecting) {
                val sel = all.filter { it.id in selected }
                TopBar(
                    "${selected.size} seleccionadas", subtitle = "${sel.sumOf { it.quantity }} copias",
                    onBack = { selected.clear() },
                    actions = {
                        TextButton(onClick = {
                            val ids = shownIds[0]
                            if (ids.all { it in selected }) selected.clear() else { selected.clear(); selected.addAll(ids) }
                        }) { Text("Todas") }
                        if (selected.size == 1) TextButton(onClick = { editing = sel.firstOrNull(); selected.clear() }) { Text("Editar") }
                        Box {
                            TextButton(enabled = sel.none { vm.isLocked(it.binderId) }, onClick = { moveMenu = true }) { Text("Mover") }
                            DropdownMenu(expanded = moveMenu, onDismissRequest = { moveMenu = false }) {
                                vm.binders.filter { it.id != binderId && sel.all { e -> vm.binderIn(it, e.card.game) } }.forEach { b ->
                                    DropdownMenuItem(
                                        text = { Text((if (b.isList) "Lista: " else "") + b.name) },
                                        onClick = {
                                            moveMenu = false
                                            vm.moveEntries(selected.toSet(), b.id)
                                            Toast.makeText(context, "Movidas a «${b.name}»", Toast.LENGTH_SHORT).show()
                                            selected.clear()
                                        },
                                    )
                                }
                            }
                        }
                        val anyLocked = sel.any { vm.isLocked(it.binderId) }
                        TextButton(enabled = !anyLocked, onClick = { confirmRemove = true }) { Text("Quitar", color = if (anyLocked) Muted else Down) }
                        IconButton(onClick = {
                            Share.csv(context, title, vm.csvFor(sel), "Cartas de «$title» desde TCG Lens: ábrelo con la app para importarlo.")
                        }) { Icon(androidx.compose.material.icons.Icons.Default.Share, "Compartir") }
                    },
                )
            } else TopBar(
                (if (locked) "🔒 " else "") + title, subtitle = (if (isList) "Lista · " else "") + "${all.sumOf { it.quantity }} cartas · ${formatPrice(v.now, v.currency)}",
                onBack = { vm.back() },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Compartir (WhatsApp, correo…)") }, onClick = {
                                menu = false
                                Share.csv(context, title, vm.csvFor(all), "«$title» desde TCG Lens: ábrelo con la app para importarlo.")
                            })
                            DropdownMenuItem(text = { Text("Exportar CSV (Cardmarket)") },
                                onClick = { menu = false; export(binderId, title) })
                            DropdownMenuItem(text = { Text("Exportar CSV (CardTrader)") },
                                onClick = { menu = false; exportCt(binderId, title) })
                            DropdownMenuItem(text = { Text(if (locked) "Subir a CardTrader (con candado)" else "Subir a CardTrader") },
                                enabled = !locked,
                                onClick = {
                                    menu = false
                                    val up = all.filter { !vm.isLocked(it.binderId) }
                                    if (up.isEmpty()) Toast.makeText(context, "Todas están bloqueadas con candado", Toast.LENGTH_SHORT).show()
                                    else uploadCt = up
                                })
                            DropdownMenuItem(text = { Text("Historial de importaciones") },
                                onClick = { menu = false; showImports = true })
                            if (binderId != null) DropdownMenuItem(text = { Text("Importar CSV aquí (Cardmarket o ManaBox)") },
                                onClick = { menu = false; importer.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "*/*")) })
                            DropdownMenuItem(text = { Text(if (grid) "Ver como lista" else "Ver como cuadrícula") },
                                onClick = { menu = false; grid = !grid })
                            DropdownMenuItem(text = { Text(if (onlyGame) "Mostrar todos los juegos" else "Solo ${vm.game.short}") },
                                onClick = { menu = false; onlyGame = !onlyGame })
                            if (binderId != null) {
                                DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menu = false; rename = true })
                                DropdownMenuItem(text = { Text("Cambiar color") }, onClick = { menu = false; recolor = true })
                                DropdownMenuItem(
                                    text = { Text(if (locked) "🔓 Quitar candado" else "🔒 Poner candado (no borrar ni subir)") },
                                    onClick = { menu = false; vm.setLocked(binderId, !locked) })
                                if (binderId != Binder.MAIN) {
                                    DropdownMenuItem(
                                        text = { Text(if (isList) "Eliminar lista" else "Eliminar colección", color = if (locked) Muted else Color.Unspecified) },
                                        enabled = !locked, onClick = { menu = false; confirmDelete = true })
                                }
                            }
                        }
                    }
                },
            )
            vm.importing?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
                Text(it, color = Amber, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
            }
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
            shownIds[0] = shown.map { it.id }

            if (shown.isEmpty()) {
                EmptyState(
                    if (all.isEmpty()) "Está vacía.\nPulsa + para añadir cartas a mano, o escanéalas y guárdalas aquí."
                    else "Sin resultados."
                )
            } else if (grid) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 90.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(shown, key = { it.id }) { e ->
                        CardTile(
                            e.card, e.foil, e.quantity,
                            selected = e.id in selected,
                            onLongClick = { toggle(e) },
                        ) { if (selecting) toggle(e) else vm.open(Route.CardDetail(e.card, e)) }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 90.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(shown, key = { it.id }) { e ->
                        EntryRow(vm, e, selected = e.id in selected, onLongClick = { toggle(e) }) {
                            if (selecting) toggle(e) else editing = e
                        }
                    }
                }
            }
        }
        if (binderId != null && !selecting) FloatingActionButton(
            onClick = { adding = true }, containerColor = Amber, contentColor = Color.Black,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Default.Add, "Añadir carta") }
    }

    if (adding && binderId != null) ManualAddDialog(vm, binderId) { adding = false }
    if (confirmRemove) {
        val sel = all.filter { it.id in selected }
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("¿Quitar ${sel.size} cartas?") },
            text = {
                Text(
                    "Se quitarán ${sel.sumOf { it.quantity }} copias de " +
                        (if (binderId == null) "tu colección." else "«${vm.binderName(binderId)}».")
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.removeEntries(selected.toSet()); selected.clear(); confirmRemove = false
                }) { Text("Quitar", color = Down) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancelar") } },
        )
    }
    importResult?.let { msg ->
        AlertDialog(
            onDismissRequest = { importResult = null },
            title = { Text("Importación terminada") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { importResult = null }) { Text("Vale") } },
        )
    }
    editing?.let { e ->
        EntryEditDialog(e, showBinder = true, vm = vm, onDismiss = { editing = null }) { new ->
            vm.updateEntry(e, new); editing = null
        }
    }
    if (recolor && binderId != null) {
        ColorPickerDialog(vm.binders.firstOrNull { it.id == binderId }?.color ?: 0, onDismiss = { recolor = false }) {
            vm.recolorBinder(binderId, it); recolor = false
        }
    }
    if (rename && binderId != null) NameDialog("Renombrar", vm.binderName(binderId), onDismiss = { rename = false }) {
        vm.renameBinder(binderId, it); rename = false
    }
    if (confirmDelete && binderId != null) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("¿Eliminar «${vm.binderName(binderId)}»?") },
        text = { Text(if (isList) "Se borrará la lista con sus cartas." else "Las cartas pasarán a la Colección general.") },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.back(); vm.deleteBinder(binderId) }) { Text("Eliminar") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    vm: AppViewModel, e: CollectionEntry, selected: Boolean = false,
    onLongClick: () -> Unit = {}, onEdit: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0xFF4A3A14) else Panel)
            .combinedClickable(onClick = onEdit, onLongClick = onLongClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            e.card.imageUrl, null, contentScale = ContentScale.Crop,
            modifier = Modifier.width(46.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(4.dp))
                .clickable { vm.open(Route.CardDetail(e.card, e)) },
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(e.card.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(e.card.setCode.ifBlank { e.card.setName }, e.card.number, e.card.versionLabel).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(languageLabel(e.language), e.condition, if (e.foil) "Foil" else "", if (e.signed) "Firmada" else "")
                    .filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = Muted,
            )
            Text(formatPrice(e.unitPrice, e.card.currency), color = Amber, style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { vm.changeQuantity(e, -1) }) { Text("−") }
        Text("${e.quantity}", fontWeight = FontWeight.Bold)
        TextButton(onClick = { vm.changeQuantity(e, 1) }) { Text("+") }
    }
}

/** Editar una carta guardada: cantidad, idioma, estado, foil, firmada, precio de compra, comentario y destino. */
@Composable
fun EntryEditDialog(
    e: CollectionEntry, showBinder: Boolean, vm: AppViewModel,
    onDismiss: () -> Unit, onSave: (CollectionEntry) -> Unit,
) {
    var qty by remember { mutableIntStateOf(e.quantity) }
    var language by remember { mutableStateOf(e.language) }
    var condition by remember { mutableStateOf(e.condition) }
    var foil by remember { mutableStateOf(e.foil) }
    var signed by remember { mutableStateOf(e.signed) }
    var buy by remember { mutableStateOf(e.buyPrice?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "") }
    var comment by remember { mutableStateOf(e.comment) }
    var binder by remember { mutableStateOf(e.binderId) }
    var card by remember { mutableStateOf(e.card) }
    var versions by remember { mutableStateOf(listOf(e.card)) }
    androidx.compose.runtime.LaunchedEffect(e.card.key) {
        versions = (listOf(e.card) + CardApi.versions(e.card)).distinctBy { it.key }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(card.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                item {
                    Text(
                        listOf(card.setName, card.number, card.versionLabel, formatPrice(if (foil) card.foilPrice ?: card.price else card.price, card.currency))
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        color = Muted, style = MaterialTheme.typography.bodySmall,
                    )
                    if (versions.size > 1) {
                        Pad(4)
                        Text("Versión (${versions.size})", color = Muted, style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(versions, key = { it.key }) { v ->
                                Column(
                                    Modifier.width(110.dp).clip(RoundedCornerShape(6.dp))
                                        .background(if (v.key == card.key) Color(0xFF4A3A14) else Color.Transparent)
                                        .clickable { card = v }.padding(3.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    AsyncImage(v.imageUrl, null, contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f).clip(RoundedCornerShape(3.dp)))
                                    Text(
                                        listOf(v.setCode.ifBlank { v.setName }, v.versionLabel).filter { it.isNotBlank() }.joinToString(" "),
                                        style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(formatPrice(v.price, v.currency), style = MaterialTheme.typography.labelSmall, color = Amber, maxLines = 1)
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Cantidad", Modifier.weight(1f))
                        TextButton(onClick = { if (qty > (if (vm.isLocked(e.binderId)) 1 else 0)) qty-- }) { Text("−") }
                        Text("$qty", fontWeight = FontWeight.Bold)
                        TextButton(onClick = { qty++ }) { Text("+") }
                    }
                    Text("Idioma", color = Muted, style = MaterialTheme.typography.labelMedium)
                    ChipRow(languagesFor(e.card.game), language) { language = it }
                    Text("Estado", color = Muted, style = MaterialTheme.typography.labelMedium)
                    ChipRow(CONDITIONS.map { it.first to it.first + " · " + it.second }, condition) { condition = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(foil, { foil = it })
                        Text("Foil")
                        Spacer(Modifier.width(12.dp))
                        Checkbox(signed, { signed = it })
                        Text("Firmada")
                    }
                    OutlinedTextField(
                        buy, { buy = it.replace(',', '.') }, singleLine = true,
                        label = { Text("Precio de compra (€)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    OutlinedTextField(comment, { comment = it }, label = { Text("Comentario") })
                    if (showBinder) {
                        Pad(6)
                        Text("Guardada en", color = Muted, style = MaterialTheme.typography.labelMedium)
                        if (vm.isLocked(e.binderId)) Text("🔒 «${vm.binderName(e.binderId)}» tiene candado: no se puede mover ni quitar.", color = Muted, style = MaterialTheme.typography.bodySmall)
                        else ChipRow(vm.binders.map { it.id to (if (it.isList) "Lista: " else "") + it.name }, binder) { binder = it }
                    }
                    if (qty == 0) Text("Con cantidad 0 se elimina.", color = Down, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    e.copy(
                        card = card,
                        quantity = qty, language = language, condition = condition, foil = foil, signed = signed,
                        buyPrice = buy.trim().toDoubleOrNull(), comment = comment.trim(),
                        binderId = if (showBinder) binder else e.binderId,
                    )
                )
            }) { Text("Guardar") }
        },
        dismissButton = {
            Row {
                TextButton(enabled = !vm.isLocked(e.binderId), onClick = { onSave(e.copy(quantity = 0)) }) { Text("Eliminar", color = if (vm.isLocked(e.binderId)) Muted else Down) }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

/** Añadir cartas a mano a una colección o lista: buscar y elegir versión, idioma, estado... */
@Composable
private fun ManualAddDialog(vm: AppViewModel, binderId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var game by remember { mutableStateOf(vm.game) }
    var text by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Card>?>(null) }
    var chosen by remember { mutableStateOf<Card?>(null) }

    fun run() {
        if (text.isBlank()) return
        loading = true
        val g = game
        scope.launch { results = CardApi.search(g, text); loading = false }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Añadir a ${vm.binderName(binderId)}") },
        text = {
            Column {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(Game.visible) { g ->
                        FilterChip(g == game, { game = g; results = null }, { Text(g.short) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Amber, selectedLabelColor = Color.Black))
                    }
                }
                OutlinedTextField(
                    text, { text = it }, singleLine = true,
                    label = { Text(if (game == Game.ONE_PIECE) "Nombre o código (don zoro, OP01-013)" else "Nombre o código") },
                    trailingIcon = { TextButton(onClick = { run() }) { Text("Buscar") } },
                )
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Amber)
                val list = results
                if (list != null && list.isEmpty() && !loading) Text("Sin resultados.", color = Muted)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(list ?: emptyList()) { c ->
                        Row(
                            Modifier.fillMaxWidth().clickable { chosen = c }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(c.imageUrl, null, contentScale = ContentScale.Crop,
                                modifier = Modifier.width(36.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(3.dp)))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOf(c.setCode, c.number, c.versionLabel).filter { it.isNotBlank() }.joinToString(" · "),
                                    color = Muted, style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(formatPrice(c.price, c.currency), color = Amber, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Hecho") } },
    )

    chosen?.let { c ->
        AddToCollectionDialog(vm, c, fixedBinder = binderId, onDismiss = { chosen = null }) { entry ->
            vm.addEntry(entry)
            chosen = null
            Toast.makeText(context, "Añadida: ${entry.card.name}", Toast.LENGTH_SHORT).show()
        }
    }
}
