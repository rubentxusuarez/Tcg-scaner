package com.tcgscanner.app

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Abre el selector de carpeta del sistema; devuelve la carpeta elegida a [onPicked]. */
@Composable
fun rememberFolderPicker(onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onPicked(uri)
    }
    return { launcher.launch(null) }
}

/** Diálogos globales: aviso de actualización y bienvenida (copia automática). */
@Composable
fun AppDialogs(vm: AppViewModel) {
    val u = vm.update
    val inc = vm.incoming
    val news = vm.whatsNew
    vm.lastCrash?.let { CrashDialog(it) { vm.clearCrash() } }
    if (vm.showCt) CtConnectDialog(vm) { vm.showCt = false }
    if (vm.showLog) LogDialog { vm.showLog = false }
    if (vm.showUploads) CtUploadHistoryDialog(vm) { vm.showUploads = false }
    if (vm.showLook) LookDialog { vm.showLook = false }
    if (vm.showBase) CardBaseDialog(vm) { vm.showBase = false }
    if (vm.showHelp) HelpDialog { vm.showHelp = false }
    if (vm.showAbout) AboutDialog { vm.showAbout = false }
    if (vm.showSuggest) SuggestDialog { vm.showSuggest = false }
    if (vm.showShareApp) ShareAppDialog { vm.showShareApp = false }
    if (vm.showPrecon) PreconDialog(vm) { vm.showPrecon = false }
    if (vm.showCtAuto) CtAutoPriceDialog(vm) { vm.showCtAuto = false }
    if (inc != null) IncomingDialog(vm, inc.first, inc.second)
    else if (news != null) WhatsNewDialog(news) { vm.whatsNew = null }
    else if (u != null && !vm.updateDismissed) UpdateDialog(vm, u)
    else if (vm.basePending != null) AlertDialog(
        onDismissRequest = { vm.basePending = null },
        title = { Text("Cartas nuevas disponibles") },
        text = { Text(vm.basePending ?: "") },
        confirmButton = { TextButton(onClick = { vm.basePending = null; vm.downloadCardBase() }) { Text("Descargar ahora") } },
        dismissButton = { TextButton(onClick = { vm.basePending = null }) { Text("Más tarde") } },
    )
    else if (vm.showWelcome) WelcomeDialog(vm)
}

@Composable
private fun UpdateDialog(vm: AppViewModel, u: Updater.Update) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun start() {
        if (!Updater.canInstall(context)) {
            Toast.makeText(context, "Activa «Permitir de esta fuente» y vuelve a pulsar Actualizar", Toast.LENGTH_LONG).show()
            Updater.openInstallPermission(context)
            return
        }
        error = null
        progress = 0f
        scope.launch {
            val apk = Updater.download(context, u) { p -> progress = p }
            if (apk == null) {
                progress = null
                error = "No se ha podido descargar. Revisa la conexión."
            } else {
                progress = null
                Updater.install(context, apk)
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (progress == null) vm.updateDismissed = true },
        title = { Text("Nueva versión disponible") },
        text = {
            Column {
                Text("Tienes la build ${Updater.currentBuild}. Hay una nueva: build ${u.build}" + (if (u.sizeMb > 0) " (${String.format("%.0f", u.sizeMb)} MB)." else "."))
                if (u.changes.isNotEmpty()) {
                    Pad(8)
                    Text("Qué cambia", fontWeight = FontWeight.Bold)
                    ChangeList(u.changes, Modifier.heightIn(max = 260.dp))
                }
                Pad(6)
                Text("Tus cartas se conservan al actualizar.", style = MaterialTheme.typography.bodySmall)
                progress?.let {
                    Pad(8)
                    LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth(), color = Amber)
                    Text("Descargando… ${(it * 100).toInt()} %", style = MaterialTheme.typography.bodySmall)
                }
                error?.let { Text(it, color = Down) }
            }
        },
        confirmButton = {
            TextButton(enabled = progress == null, onClick = { start() }) { Text("Actualizar") }
        },
        dismissButton = {
            TextButton(enabled = progress == null, onClick = { vm.updateDismissed = true }) { Text("Más tarde") }
        },
    )
}

/** Pide el permiso para la copia automática (Android 11+: ajuste del sistema; antes: permiso normal). */
@Composable
fun rememberBackupAccessRequest(vm: AppViewModel): () -> Unit {
    val context = LocalContext.current
    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.onResume() }
    return {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            Toast.makeText(context, "Activa «Permitir acceso para gestionar todos los archivos» y vuelve atrás", Toast.LENGTH_LONG).show()
            AutoBackup.openAccessSettings(context)
        } else legacy.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
}

@Composable
private fun WelcomeDialog(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val request = rememberBackupAccessRequest(vm)
    val pick = rememberFolderPicker { uri ->
        scope.launch {
            val msg = vm.setBackupFolder(uri, restore = true)
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Copia automática") },
        text = {
            Column {
                Text("Para no perder nunca tus cartas, la app guarda sola una copia en ${AutoBackup.FOLDER_LABEL} cada vez que cambias algo.")
                Pad(6)
                Text("Si reinstalas la app o actualizas, la copia se carga sola.")
                Pad(6)
                Text("Solo hay que dar un permiso una vez: en la pantalla que se abre, activa «Permitir acceso para gestionar todos los archivos» y vuelve atrás.",
                    fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = { TextButton(onClick = request) { Text("Activar") } },
        dismissButton = {
            Row {
                TextButton(onClick = pick) { Text("Otra carpeta") }
                TextButton(onClick = { vm.dismissWelcome() }) { Text("Ahora no") }
            }
        },
    )
}

/** Ajustes de copia de seguridad y actualizaciones. */
@Composable
fun BackupDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val request = rememberBackupAccessRequest(vm)
    val scope = rememberCoroutineScope()
    val pickNew = rememberFolderPicker { uri ->
        scope.launch { Toast.makeText(context, vm.setBackupFolder(uri, restore = false), Toast.LENGTH_LONG).show() }
    }
    val pickRestore = rememberFolderPicker { uri ->
        scope.launch { Toast.makeText(context, vm.setBackupFolder(uri, restore = true), Toast.LENGTH_LONG).show() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Copia y actualizaciones") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Copia automática", fontWeight = FontWeight.Bold)
                if (vm.autoBackupOn) {
                    Text("Activada en ${AutoBackup.FOLDER_LABEL}", color = Up)
                } else {
                    Text("Desactivada", color = Down)
                    TextButton(onClick = request) { Text("Activar (dar permiso de archivos)") }
                }
                vm.backupFolder?.let { Text("También en: $it", color = Muted, style = MaterialTheme.typography.bodySmall) }
                if (vm.lastBackup > 0) Text(
                    "Última copia: " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(vm.lastBackup)),
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = pickNew) { Text(if (vm.backupFolder == null) "Copiar también en otra carpeta" else "Cambiar la otra carpeta") }
                TextButton(onClick = pickRestore) { Text("Cargar una copia de una carpeta (sustituye lo actual)") }
                Pad(8)
                Text("CardTrader", fontWeight = FontWeight.Bold)
                TextButton(onClick = { vm.showCt = true; onDismiss() }) {
                    Text(if (vm.ctToken.isBlank()) "Conectar con CardTrader" else "CardTrader: conexión (${vm.ctAccount.ifBlank { "conectado" }})")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/** Importar un CSV recibido (WhatsApp, correo...) en una colección, lista o mazo. */
@Composable
private fun IncomingDialog(vm: AppViewModel, name: String, text: String) {
    val rows = remember(text) { CsvImport.parse(text) }
    // ManaBox es siempre Magic; si no, el juego elegido en la app
    val g = remember(text) { CsvImport.detectGame(text) ?: vm.game }
    var kind by remember { mutableStateOf(0) }           // 0 colección, 1 lista, 2 mazo
    var target by remember { mutableStateOf("__new") }
    var newName by remember { mutableStateOf(name) }

    AlertDialog(
        onDismissRequest = { vm.incoming = null },
        title = { Text("Importar «$name»") },
        text = {
            Column {
                Text("${rows.size} cartas distintas · ${rows.sumOf { it.quantity }} copias")
                Text(
                    (if (CsvImport.detectGame(text) != null) "Formato ManaBox" else "Formato Cardmarket") + " · ${g.label}",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                Pad(6)
                Text("¿Dónde lo guardas?", color = Muted, style = MaterialTheme.typography.labelMedium)
                ChipRow(listOf("0" to "Colección", "1" to "Lista", "2" to "Mazo"), kind.toString()) {
                    kind = it.toInt(); target = "__new"
                }
                val options = when (kind) {
                    0 -> vm.collectionsFor(g).map { it.id to it.name }
                    1 -> vm.listsFor(g).map { it.id to it.name }
                    else -> vm.decks.filter { it.game == g }.map { it.id to it.name }
                }
                ChipRow(listOf("__new" to "+ Nueva") + options, target) { target = it }
                if (target == "__new") {
                    androidx.compose.material3.OutlinedTextField(
                        newName, { newName = it }, singleLine = true, label = { Text("Nombre") },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val done: (String) -> Unit = { msg -> vm.message = msg }
                val nm = newName.trim().ifBlank { name }
                when (kind) {
                    2 -> vm.importCsvToDeck(text, target.takeIf { it != "__new" }, nm, null, done)
                    else -> {
                        val id = if (target == "__new") vm.addBinder(nm, kind == 1, g).id else target
                        vm.importCsv(text, id, done)
                    }
                }
                vm.incoming = null
                vm.message = "Importando… te aviso al terminar"
            }) { Text("Importar") }
        },
        dismissButton = { TextButton(onClick = { vm.incoming = null }) { Text("Cancelar") } },
    )
}

/** Lista de novedades por build, con viñetas. */
@Composable
fun ChangeList(changes: List<Pair<Int, List<String>>>, modifier: Modifier = Modifier) {
    androidx.compose.foundation.lazy.LazyColumn(modifier) {
        changes.forEach { (build, lines) ->
            if (changes.size > 1) item {
                Text("Build $build", color = Amber, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 6.dp))
            }
            items(lines.size) { i ->
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text("•  ", color = Amber)
                    Text(lines[i], style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun WhatsNewDialog(changes: List<Pair<Int, List<String>>>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Novedades de TCG Lens") },
        text = {
            Column {
                Text("Versión ${BuildConfig.VERSION_NAME}", color = Muted, style = MaterialTheme.typography.bodySmall)
                Pad(6)
                ChangeList(changes, Modifier.heightIn(max = 380.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Entendido") } },
    )
}


/** Aviso tras un cierre inesperado, con el detalle para poder enviarlo. */
@Composable
fun CrashDialog(text: String, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("La app se cerró por un error") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Si quieres que se arregle, comparte este detalle (por ejemplo copiándolo en el chat).", color = Muted)
                Pad(8)
                Text(text.take(3000), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, text)
                context.startActivity(android.content.Intent.createChooser(send, "Compartir error"))
                onDismiss()
            }) { Text("Compartir") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
fun LogDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(AppLog.text()) }
    val shown = text.lines().takeLast(200).joinToString("\n").ifBlank { "El registro está vacío." }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Registro de la app") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(shown, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, AppLog.text().takeLast(60_000))
                context.startActivity(android.content.Intent.createChooser(send, "Compartir registro"))
            }) { Text("Compartir") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { AppLog.clear(); text = "" }) { Text("Borrar") }
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }
        },
    )
}

@Composable
fun CardBaseDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val fmt = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
    fun date(t: Long) = if (t > 0) fmt.format(java.util.Date(t)) else "nunca"
    val busy = vm.baseWorking || MtgLocal.busy || GamesLocal.busy
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Base de cartas en el móvil") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Magic", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(
                    if (MtgLocal.ready) "✓ ${MtgLocal.count} cartas · ${MtgLocal.setCount} ediciones · actualizada ${date(MtgLocal.savedAt)}"
                    else "✗ No descargada",
                    color = if (MtgLocal.ready) Color.Unspecified else Down,
                )
                Pad(8)
                Text("Mazos Commander", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(
                    if (PreconDecks.storedCount > 0) "✓ ${PreconDecks.storedCount} mazos en la lista"
                    else if (PreconDecks.unreachable) "✗ Lista no descargada: MTGJSON no responde desde tu conexión. Prueba más tarde o con otra red (Wi-Fi o datos)."
                    else "✗ Lista no descargada",
                    color = if (PreconDecks.storedCount > 0) Color.Unspecified else Down,
                )
                GamesLocal.games.forEach { g ->
                    Pad(8)
                    Text(g.label, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    val (cards, sets) = GamesLocal.summary[g] ?: (0 to 0)
                    val total = GamesLocal.totalSets(g)
                    Text(
                        if (cards > 0) "✓ $cards cartas · $sets" + (if (total > 0) "/$total" else "") + " ediciones"
                        else if (g in GamesLocal.unreachable) "✗ No descargada: su servidor no responde desde tu conexión. Prueba más tarde o con otra red (Wi-Fi o datos)."
                        else "✗ No descargada",
                        color = if (cards > 0 && (total == 0 || sets >= total)) Color.Unspecified else Down,
                    )
                }
                Pad(8)
                val st = MtgLocal.status.ifBlank { GamesLocal.status }
                if (Mirror.used) Text(
                    "Mazos Commander o Riftbound se han bajado de la copia de GitHub (sus servidores no respondían).",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                if (vm.baseStep.isNotBlank()) Text(
                    (if (busy) "⬇ " else "") + vm.baseStep, color = if (busy) Amber else Muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (busy) {
                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp), color = Amber)
                    if (st.isNotBlank()) Text(st, color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                else if (st.isNotBlank()) Text(st, color = Muted, style = MaterialTheme.typography.bodySmall)
                Pad(4)
                Text("Al pulsar «Descargar lo que falta» solo se bajan las ediciones que no están guardadas.",
                    color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = { vm.downloadCardBase() }) { Text(if (busy) "Descargando…" else "Descargar lo que falta") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

private val HELP: List<Pair<String, String>> = listOf(
    "Moverte por la app" to
        "Abajo tienes las pestañas: Inicio, Buscar, Colección, Mazos, Partida y Escanear. Cada pestaña tiene un color de maná de Magic.\n\n" +
        "Secret Lair: Scryfall junta todos los drops en una sola edición; la app los separa (lista diaria sacada de MTGJSON). En la edición «Secret Lair Drop» sale «Drop: Todos ▾» para elegir un drop con buscador y ver solo sus cartas. En la ficha de una carta de Secret Lair sale «🗝 Drop: …» para abrir directamente ese drop.\n\n" +
        "Ficha de una carta: «📦 Ver la edición» abre todas las cartas de su edición. Ahí «Seleccionar» (o dejar pulsada una carta) permite marcar varias y «Añadir a…» las mete de golpe en una colección o lista (o en una nueva), con foil e idioma.\n\n" +
        "Ficha de una carta de Magic: debajo de Añadir / A un mazo / Web salen los idiomas en los que se imprimió esa misma versión (EN, ES, FR, DE, JA…), sin abrir la web.\n\n" +
        "Palworld: las cartas, el sellado, las imágenes y los precios salen del catálogo de CardTrader, así que hace falta tener conectado tu token (⚙ → «CardTrader: conexión»). Escanea el código de abajo («EBP01-001», «ETD01-012»…); si hay varias versiones (normal, paralelas SSP/SP…) eliges la tuya. El precio que se ve es el más bajo de CardTrader. Se sube a CardTrader como el resto, y también se puede descargar en ⚙ → «Base de cartas».\n\n" +
        "Actualizaciones: la app mira si hay build nueva al abrirse y cada vez que vuelves a ella. A mano: ⚙ → «Buscar actualizaciones»; y si eso falla, ⚙ → «Descargar la última versión» la baja con el navegador (luego ábrela para instalarla). Si la API de GitHub no responde (pasa con datos móviles), lo comprueba por la página de descargas.\n\n" +
        "Pokémon: escanea la línea de abajo a la izquierda («PAL EN 123/193», o solo «123/193» en las antiguas). Cartas, ediciones, imágenes y precio de Cardmarket salen de TCGdex. Se puede buscar por nombre o por código («PAL 123») y subir a CardTrader como el resto. Pokémon se descarga en ⚙ → «Base de cartas» como los demás juegos (unos 10–20 MB): así el escáner encuentra la carta al momento por abreviatura, número y total, y al abrir la app avisa si hay ediciones nuevas. El precio se pide por internet al escanear o al abrir una edición (la primera vez tarda unos segundos). Las ediciones de Pokémon TCG Pocket (el juego de móvil) no salen. La reverse holo cuenta como foil.\n\n" +
        "Inicio: eliges el juego, ves las ediciones y el valor de tu colección. La parte de arriba se queda fija y debajo se desplaza la lista: añadidas recientemente, tus mazos y las ediciones en vertical (con su código completo, fecha y número de cartas). La lupa amarilla junto a «Ediciones de…» abre un buscador: escribe parte del nombre o el código (p. ej. «dominance», «OP-12», «EB02», «lorwyn»). La ruedita ⚙ (arriba a la derecha) guarda los ajustes de toda la app.",
    "Escanear cartas" to
        "Apunta la cámara a la carta: la app lee el código o el nombre y la busca.\n\n" +
        "• Auto: añade la carta al lote sin preguntar.\n" +
        "• Rápida: al tocar una versión (la miniatura grande) se añade al momento con el idioma, estado y foil que tengas marcados.\n" +
        "• Flash: enciende la linterna.\n" +
        "• Si no es Auto, sale un panel: elige versión, idioma, estado, foil y cantidad, y pulsa «Confirmar carta». «Descartar» la ignora.\n" +
        "• Tras añadir o descartar, la carta no se vuelve a leer hasta que la retires. Para leerla otra vez, toca el centro de la pantalla.\n" +
        "• El aviso de arriba dice si la carta se buscó en la base local (⚡, rápido) o en internet (☁).",
    "El lote escaneado" to
        "Abajo aparece «N cartas escaneadas»: toca para ver el lote en pantalla completa. Arriba a la derecha, «🗑 Eliminar todo» vacía el lote entero (pide confirmación). Desliza de lado para ver las cartas grandes, con nombre, edición, versión y precio. Toca la imagen para editarla; − y + cambian la cantidad y ✕ la quita.\n\n" +
        "«Guardar…» te deja elegir una colección o lista. «CardTrader» sube las cartas que elijas a tu stock.",
    "Colección y listas" to
        "Una colección es lo que tienes; una lista es lo que buscas. Cada una tiene un color que puedes cambiar.\n\n" +
        "Cada colección y lista es de un juego: el que tengas elegido arriba en Inicio. Al cambiar de juego solo ves las suyas, y las nuevas se crean en el juego elegido. La «Colección general» se ve en todos los juegos, pero mostrando solo las cartas de ese juego. Las que ya tenías se han repartido según el juego de sus cartas (las vacías, en Magic).\n\n" +
        "Menú ⋮ de Colección: actualizar precios, añadir un mazo precon, exportar todo en CSV (Cardmarket o CardTrader) y ver tu stock de CardTrader.\n" +
        "Exportar o pasar un mazo: dentro del mazo, ⋮ › «Exportar CSV (Cardmarket / CardTrader)» o «Pasar a una colección o lista…» (copia sus cartas a una existente o nueva del mismo juego; el banquillo es opcional). También «Copiar lista», «Compartir como texto» y «Compartir archivo».\n" +
        "Mazo precon: en Mazos, botón + › «Importar mazo preconstruido (Commander)». Busca por nombre, edición o comandante y filtra por colores (toca W U B R G; «Exactos» = solo esos colores). Al tocar uno se crea el mazo con sus 100 cartas y el comandante ya marcado.\n" +
        "Combos de Commander: en Inicio (con Magic elegido), botón «♾ Commander». «Buscar» encuentra combos de una carta o comandante (nombre en inglés); «Con mis cartas» mira tu colección de Magic y te dice qué combos puedes montar ya y a cuáles te falta una carta (en rojo la que falta). Toca un combo para ver requisitos y pasos (en inglés); toca una carta del combo para verla en grande, leer qué hace y añadirla a una de tus listas (o a una nueva). En un mazo de Magic, ⋮ › «Combos y nivel (bracket)» dice sus combos y su bracket estimado. En la ficha de una carta de Magic, «Ver en EDHREC» abre su página de EDHREC y «Sus combos» la de Commander Spellbook. Datos de Commander Spellbook (la misma base de combos que usan EDHREC y Moxfield).\n" +
        "Reglas de Magic: botón «📖 Reglas» en Inicio (con Magic elegido). Las Reglas Completas en español (traducción de Magic Judges), por capítulos y secciones, con glosario y una lupa arriba para buscar conceptos (arrollar, maná, pila… da igual con o sin tildes) o números (702.19): salen primero los conceptos del glosario y las secciones, y al tocar una regla se abre su sección justo en ella. Se descargan una vez y funcionan sin conexión; se actualizan solas cuando sale una traducción nueva.\n" +
        "Escáner, opciones fijas: arriba puedes fijar para las siguientes cartas el idioma (🌐, no sale en Lorcana ni Riftbound porque solo van en inglés), si son foil (✨) y la edición (📦, con buscador, en todos los juegos). Auto, Rápida y Flash están abajo, debajo del recuadro. Se aplican solas en la ventana de confirmación y al añadir en automático, y se conservan hasta que las cambies (vuelve a «auto» para que se detecten).\n" +
        "Compartir la app: ⚙ → «Compartir la aplicación (QR)». Quien escanee el QR con la cámara se baja directamente la última versión (TCGLens.apk) y al terminar pulsa «Abrir» para instalarla (Android pedirá permitir instalar desde el navegador la primera vez). También puedes mandar el enlace o el propio APK (por Quick Share, WhatsApp…, sin internet).\n" +
        "Sugerencias: ⚙ → «Enviar una sugerencia». Escribes la idea o el fallo y se abre tu app de correo con el mensaje para el autor ya preparado.\n" +
        "Mazos Commander y Riftbound: si sus servidores no responden (en España pasa a menudo cuando hay fútbol), la app los baja de una copia diaria guardada en GitHub.\n" +
        "Importar CSV: botón «Importar CSV» en Colección (o en ⋮). Vale el CSV de Cardmarket y el que exporta ManaBox (con foil, idioma, estado y precio de compra). Al abrirlo eliges si va a una colección, a una lista, a un mazo o a una nueva; un CSV de ManaBox va siempre a Magic. Se puede deshacer en ⋮ › Historial de importaciones de esa colección.\n" +
        "Dentro de una colección, su propio ⋮: compartir, exportar, importar CSV, historial de importaciones (con deshacer), renombrar, cambiar color, candado y eliminar.\n\n" +
        "Candado 🔒: en el ⋮ de cada colección o lista, «Poner candado». Mientras lo tenga, no se puede eliminar la colección, ni quitar o mover sus cartas, ni subirlas a CardTrader. Esas opciones salen en gris y no hacen nada. Exportar y compartir en CSV sí siguen funcionando. Con «Quitar candado» vuelve todo a la normalidad.",
    "Mazos precon de Commander" to
        "Colección ⋮ → «Añadir mazo precon (Commander)». Busca el mazo por nombre; antes de añadirlo ves cuántas cartas son (deben ser 100), su valor, las que no se encuentran o no tienen precio y las más caras. Si todo cuadra, «Añadir al lote».",
    "CardTrader" to
        "⚙ → «CardTrader: conexión y ajustes»: pega tu token (cada persona usa el suyo; solo se guarda en este móvil) y pulsa «Probar conexión».\n\n" +
        "Subir cartas: desde el lote («CardTrader») o desde el ⋮ de una colección o lista («Subir a CardTrader»). Se buscan en CardTrader por su id de Cardmarket y se muestran las ofertas más baratas. Marca las que quieras (hay un botón «Marcar todo / Desmarcar todo»), elige el precio tocando una posición o escribiéndolo, y pulsa «Subir». Las cartas subidas se quitan del lote o de la colección o lista de donde salieron, salvo que tenga candado.\n" +
        "Si una carta sale como «No encontrada sola en CardTrader» (pasa con reimpresiones nuevas o versiones con varios números), toca «Elegir la versión a mano…»: aparecen las versiones de CardTrader con ese nombre, con imagen, edición y número; al elegir una se cargan sus precios y ya se puede subir.\n" +
        "Pedidos: en la pantalla de CardTrader, arriba, «📦 Pedidos». Arriba eliges «CardTrader Zero» o «Individuales» (cada uno con su número de pedidos). En Zero, como en la web, cada día es un envío: todas las cartas de los pedidos de ese día juntas, numeradas, con las filas iguales unidas y ordenadas por edición, rareza y número (se puede cambiar a rareza, número o nombre). Al final pones el seguimiento del paquete y se marcan enviados todos los pedidos de ese día. Los individuales salen uno a uno, los más recientes primero. Filtros: Por enviar, Enviados y Todos. Toca un pedido para ver sus cartas (con imagen, edición, estado, idioma y precio), la dirección o el nº de paquete de Zero y el envío. Ve tocando cada carta al prepararla (queda tachada y en verde; se recuerda aunque cierres la app). Puedes guardar el código de seguimiento (en Zero es obligatorio antes de enviar) y «Marcar enviado», que avisa al comprador en CardTrader.\n" +
        "Con qué se compara el precio: solo con ofertas del mismo idioma y del mismo acabado (foil con foil, no foil con no foil), sin contar las tuyas. Si nadie vende tu carta en tu idioma, el autoprecio no la toca.\n" +
        "Tendencia de Cardmarket: en Ajustes del autoprecio puedes activar «No bajar de la tendencia de Cardmarket» con un % (100 = la tendencia). El suelo es el MAYOR entre ese % de la tendencia y el precio típico en CardTrader (mediana de los precios normales de tu idioma, estado y acabado), para que una tendencia baja nunca te haga bajar y perder. Si el precio nuevo queda por debajo del suelo, esa carta no se modifica (las subidas se hacen igual). Al editar una carta se ven la tendencia, el precio típico en CardTrader y el suelo.\n" +
        "Subir a CardTrader: cada carta sale con su imagen grande y debajo «En CardTrader: …» con la versión que se va a usar (en amarillo si es una versión especial, p. ej. Promo Pack). Toca la imagen para verla al lado de la de CardTrader; desde ahí puedes quitarla de la subida o elegir «Otra versión…».\n" +
        "Precios absurdos: si entre un precio y el siguiente hay un salto de más del doble (p. ej. 0,82 · 0,84 · 18.630 €), ese precio y los de encima se ignoran (salen en rojo como «⚠ absurdo»). Si pides una posición y no hay tantos precios normales, el autoprecio iguala el último precio normal.\n" +
        "Subidas separadas y deshacer: en el historial cada subida sale aparte (fecha, hora, cartas y total; las antiguas se agrupan si van seguidas). Al abrir una se ven sus cartas y con qué versión de CardTrader se subieron. «↩ Deshacer esta subida» las borra de tu stock de CardTrader y, si quieres, las guarda en una lista nueva «Deshecho CardTrader fecha hora» para corregir idioma, versión o precio y volver a subirlas sin escanear.\n" +
        "Pedidos: cada carta muestra su precio de venta y su foto, también las que ya no tienes en stock porque las has vendido (la foto se busca en el catálogo de CardTrader la primera vez).\n\n" +
        "Si se corta la conexión: en el autoprecio del stock sale un aviso con «🔄 Reintentar esas N» que vuelve a mirar (o a cambiar) solo las cartas que fallaron y las junta con la revisión. Al subir cartas, «🔄 Reintentar las que dieron error» vuelve a buscar solo esas.\n\n" +
        "Historial: ⚙ → «Historial de subidas a CardTrader» guarda día y hora, carta, edición, cantidad y precio de cada subida; se puede compartir como CSV.\n\n" +
        "Botón «CardTrader» de Inicio: tu stock por juego y edición. Mantén pulsada o toca una carta para cambiar precio y cantidad o borrarla.\n" +
        "Autoprecio: eliges posición (1.ª–4.ª), si comparas solo con CardTrader Zero, el idioma y reglas por tramos de precio. «Revisar» te enseña cada cambio (precio viejo → nuevo) antes de aplicarlo; los cambios muy grandes ⚠ vienen sin marcar.",
    "Base de cartas en el móvil" to
        "⚙ → «Base de cartas (descargadas)»: muestra qué juegos tienes descargados. Con la base el escaneo es mucho más rápido y funciona sin internet. Al abrir la app te avisa si hay cartas, ediciones o mazos nuevos, y tú eliges «Descargar ahora» o «Más tarde». Solo se baja lo que falta.",
    "Copia de seguridad y actualizaciones" to
        "⚙ → «Copia de seguridad»: activa la copia automática en Documentos/TCGScanner (sobrevive a desinstalar).",
    "Precios" to
        "⚙ → «Precios»: elige si el precio de referencia es el de Cardmarket o el mínimo de CardTrader Zero.",
    "Partida (contador de vida y puntos)" to
        "Botón «Partida» de abajo. En ⚙ eliges el juego: Commander (4 jugadores a 40, con daño de comandante y veneno), Magic 1 vs 1 (20), Lorcana (Lore, meta 20), Riftbound (puntos, meta 8), Naruto Mythos (arriba los puntos de misión y abajo el chakra de cada jugador) o Libre. También el número de jugadores o cuadrados y la vida inicial.\n\n" +
        "• Toca la mitad izquierda de un cuadrado para restar 1 y la derecha para sumar 1. Dejando pulsado va de 5 en 5, cada medio segundo, hasta que sueltes.\n" +
        "• Toca el nombre de un cuadrado para cambiar nombre, color, valor inicial o meta.\n" +
        "• Naruto Mythos, crono y mejor de 3: encima de la barra hay «J1 · Pasar», el reloj y «J2 · Pasar». Toca el reloj para ponerlo en marcha o pararlo; dejándolo pulsado eliges los minutos (0 = contar hacia arriba). Cuando un jugador termina toca su «Pasar» (si vuelve a jugar, tócalo otra vez). Al pasar los dos se va a la siguiente misión y el chakra vuelve a su valor. En la misión 4 los botones pasan a ser «Terminar»: se apuntan los puntos de la última misión y, cuando los dos pulsan «Terminar», gana quien tenga más puntos (si empatan, quien tenga el Edge), se suma al mejor de 3 (las partidas ganadas se ven con 🏆 al lado de «J1 · Puntos» y «J2 · Puntos»), el crono vuelve a cero y empieza la siguiente partida. Al llegar a 2 victorias se anuncia el ganador y el marcador vuelve a 0–0. «Reiniciar» pone también a cero el crono y el marcador.\n" +
        "• Dados, moneda y jugador al azar tienen una animación de unos 3 segundos: los valores pasan rápido y se van frenando hasta pararse en el resultado.\n" +
        "• Cada cuadrado lleva un pequeño adorno del juego en la esquina (en Commander y Magic uno por color de maná; en Naruto un remolino en los puntos y una gota en el chakra). Es solo decorativo.\n" +
        "• Magic: ☠ es el veneno y ⚔ el daño de comandante que recibes de cada rival. Al tocarlos sale un panel con − y + para subir y bajar rápido; se cierra solo o con ✕. Con vida 0, 10 de veneno o 21 de un mismo comandante, el cuadrado se oscurece y pone «Eliminado» (se puede seguir corrigiendo).\n" +
        "• Naruto Mythos: el chakra se sube y baja a mano en sus cuadrados azules. «Pasar Edge» cambia quién tiene la ventaja: sale en grande y en naranja en los puntos de ese jugador (también se cambia tocándolo). En Naruto los cuatro cuadrados van girados hacia el mismo lado, con botones grandes como en Commander: pon el móvil de lado en la mesa y quedan arriba los puntos de cada jugador y abajo su chakra. En ⚙ «Pantalla en horizontal» puedes girar la app entera si lo prefieres (en cualquier juego).\n" +
        "• Barra del centro: ↻ reinicia (eligiendo ganador o empate, se guarda en el historial 🕑), 💧 maná y tormenta (Magic), 🎲 moneda, dados y jugador al azar, 🔍 «Ver carta»: escanea una carta para leer sus reglas sin añadirla al lote (al salir, con «Volver» o el botón atrás, vuelves a la partida), y ⚙ ajustes (pantalla encendida, vibración, ocultar barras). Cada botón lleva debajo una leyenda con lo que hace.",
    "Personalizar" to
        "⚙ → «Personalizar (fondos y letra)»: eliges el tipo de letra de toda la app (cada opción se ve con su propia letra; Cursiva, A mano, Fantasía, Lobster, Cómic e Infantil van incluidas en la app y se ven igual en cualquier móvil) y, para Inicio, Buscar, Colección y Mazos, una imagen de tu galería como fondo. «Cambiar» pone otra y «Quitar» vuelve al fondo normal. El deslizador «Oscurecer el fondo» hace que se lea mejor el texto. Escanear no lleva fondo porque usa la cámara.",
    "Si algo falla" to
        "⚙ → «Registro de la app (logs)»: muestra lo que ha hecho la app (descargas, búsquedas, errores). Con «Compartir» puedes enviar el texto para que se pueda revisar.",
)

@Composable
fun HelpDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manual de la app") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                HELP.forEachIndexed { i, (title, body) ->
                    if (i > 0) Pad(12)
                    Text(title, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = Amber)
                    Pad(2)
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
fun AboutDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    fun open(i: android.content.Intent) { try { context.startActivity(i) } catch (_: Exception) {} }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Acerca de TCG Lens") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("TCG Lens", style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = Amber)
                Text("Escáner y gestor de cartas de Magic, One Piece, Lorcana y Riftbound.", color = Muted)
                Pad(12)
                Text("Versión", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(BuildConfig.VERSION_NAME)
                Pad(10)
                Text("Creador", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text("Rubén (Rubentxu)")
                Pad(10)
                Text("Contacto", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                TextButton(onClick = {
                    open(android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:rubentxusuarez@gmail.com"))
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, "TCG Lens"))
                }) { Text("rubentxusuarez@gmail.com") }
                Text("Código y novedades", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                TextButton(onClick = {
                    open(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/rubentxusuarez/Tcg-scaner")))
                }) { Text("github.com/rubentxusuarez/Tcg-scaner") }
                Pad(10)
                Text("Datos de cartas y precios", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text("Scryfall, MTGJSON, Cardmarket, CardTrader, Lorcast, Riftcodex y optcgapi.", style = MaterialTheme.typography.bodySmall)
                Text("Tipos de letra: Dancing Script, Caveat, Cinzel, Lobster, Bangers y Comic Neue (Google Fonts, SIL Open Font License).", style = MaterialTheme.typography.bodySmall)
                Pad(10)
                Text(
                    "TCG Lens es un proyecto personal no oficial. No está afiliado ni respaldado por Wizards of the Coast, " +
                        "Bandai, Ravensburger, Riot Games, Cardmarket ni CardTrader. Los nombres e imágenes de las cartas " +
                        "pertenecen a sus respectivos propietarios.",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                Pad(12)
                Text("© 2026 Rubén (Rubentxu). Todos los derechos reservados.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}


/** Sugerencias: se escriben aquí y se envían por correo al autor con la app de correo del móvil. */
@Composable
private fun SuggestDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var kind by remember { mutableStateOf("Idea") }
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enviar una sugerencia") },
        text = {
            Column {
                Text("¿Qué cambiarías o añadirías? Le llega directamente al autor por correo.", color = Muted,
                    style = MaterialTheme.typography.bodySmall)
                Pad(6)
                ChipRow(listOf("Idea" to "Idea", "Fallo" to "Fallo", "Otro" to "Otro"), kind) { kind = it }
                Pad(6)
                androidx.compose.material3.OutlinedTextField(
                    text, { text = it }, label = { Text("Tu sugerencia") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                )
                Pad(4)
                Text("Se abrirá tu app de correo con el mensaje preparado; solo tienes que pulsar Enviar.",
                    color = Muted, style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                val body = text.trim() + "\n\n—\nTCG Lens build ${BuildConfig.VERSION_CODE} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}"
                val intent = android.content.Intent(android.content.Intent.ACTION_SENDTO).apply {
                    data = android.net.Uri.parse("mailto:")
                    putExtra(android.content.Intent.EXTRA_EMAIL, arrayOf("rubentxusuarez@gmail.com"))
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "TCG Lens · $kind")
                    putExtra(android.content.Intent.EXTRA_TEXT, body)
                }
                try {
                    context.startActivity(android.content.Intent.createChooser(intent, "Enviar con…"))
                    onDismiss()
                } catch (_: Exception) {
                    Toast.makeText(context, "No hay app de correo. Escribe a rubentxusuarez@gmail.com", Toast.LENGTH_LONG).show()
                }
            }) { Text("Enviar por correo") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
