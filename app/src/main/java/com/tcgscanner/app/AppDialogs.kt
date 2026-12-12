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
    if (vm.showBase) CardBaseDialog(vm) { vm.showBase = false }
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
                Text("Tienes la build ${Updater.currentBuild}. Hay una nueva: build ${u.build} (${String.format("%.0f", u.sizeMb)} MB).")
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
    var checking by remember { mutableStateOf(false) }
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
                Pad(8)
                Text("Versión", fontWeight = FontWeight.Bold)
                Text("Build ${Updater.currentBuild} · ${BuildConfig.VERSION_NAME}", color = Muted)
                TextButton(enabled = !checking, onClick = {
                    checking = true
                    vm.checkUpdates { found ->
                        checking = false
                        if (found) onDismiss()
                        else Toast.makeText(context, "Ya tienes la última versión", Toast.LENGTH_SHORT).show()
                    }
                }) { Text(if (checking) "Comprobando…" else "Buscar actualizaciones") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/** Importar un CSV recibido (WhatsApp, correo...) en una colección, lista o mazo. */
@Composable
private fun IncomingDialog(vm: AppViewModel, name: String, text: String) {
    val rows = remember(text) { CsvImport.parse(text) }
    var kind by remember { mutableStateOf(0) }           // 0 colección, 1 lista, 2 mazo
    var target by remember { mutableStateOf("__new") }
    var newName by remember { mutableStateOf(name) }

    AlertDialog(
        onDismissRequest = { vm.incoming = null },
        title = { Text("Importar «$name»") },
        text = {
            Column {
                Text("${rows.size} cartas distintas · ${rows.sumOf { it.quantity }} copias")
                Pad(6)
                Text("¿Dónde lo guardas?", color = Muted, style = MaterialTheme.typography.labelMedium)
                ChipRow(listOf("0" to "Colección", "1" to "Lista", "2" to "Mazo"), kind.toString()) {
                    kind = it.toInt(); target = "__new"
                }
                val options = when (kind) {
                    0 -> vm.collections.map { it.id to it.name }
                    1 -> vm.lists.map { it.id to it.name }
                    else -> vm.decks.map { it.id to it.name }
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
                        val id = if (target == "__new") vm.addBinder(nm, kind == 1).id else target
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
    val busy = MtgLocal.busy || GamesLocal.busy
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
                    if (PreconDecks.storedCount > 0) "✓ ${PreconDecks.storedCount} mazos en la lista" else "✗ Lista no descargada",
                    color = if (PreconDecks.storedCount > 0) Color.Unspecified else Down,
                )
                GamesLocal.games.forEach { g ->
                    Pad(8)
                    Text(g.label, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    val (cards, sets) = GamesLocal.summary[g] ?: (0 to 0)
                    val total = GamesLocal.totalSets(g)
                    Text(
                        if (cards > 0) "✓ $cards cartas · $sets" + (if (total > 0) "/$total" else "") + " ediciones"
                        else "✗ No descargada",
                        color = if (cards > 0 && (total == 0 || sets >= total)) Color.Unspecified else Down,
                    )
                }
                Pad(8)
                val st = MtgLocal.status.ifBlank { GamesLocal.status }
                if (busy) Text("⬇ " + st.ifBlank { "Descargando…" }, color = Amber)
                else if (st.isNotBlank()) Text(st, color = Muted, style = MaterialTheme.typography.bodySmall)
                Pad(4)
                Text("Al pulsar «Descargar lo que falta» solo se bajan las ediciones que no están guardadas.",
                    color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = { vm.downloadCardBase() }) { Text("Descargar lo que falta") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}
