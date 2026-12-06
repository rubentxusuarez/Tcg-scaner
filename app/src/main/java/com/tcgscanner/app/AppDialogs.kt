package com.tcgscanner.app

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
    if (u != null && !vm.updateDismissed) UpdateDialog(vm, u)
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
                if (u.notes.isNotBlank()) {
                    Pad(6)
                    Text(u.notes, color = Muted, style = MaterialTheme.typography.bodySmall)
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

@Composable
private fun WelcomeDialog(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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
                Text("Elige una carpeta del móvil (por ejemplo, Documentos/TCGScanner).")
                Pad(6)
                Text("• La app guardará ahí una copia de tus colecciones, listas y mazos cada vez que cambies algo.")
                Text("• Si reinstalas la app o la pasas a otro móvil, elige la misma carpeta y se cargará sola.")
                Pad(6)
                Text("Si ya tenías una copia, elige su carpeta.", fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = { TextButton(onClick = pick) { Text("Elegir carpeta") } },
        dismissButton = { TextButton(onClick = { vm.dismissWelcome() }) { Text("Ahora no") } },
    )
}

/** Ajustes de copia de seguridad y actualizaciones. */
@Composable
fun BackupDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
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
            Column {
                Text("Copia automática", fontWeight = FontWeight.Bold)
                val folder = vm.backupFolder
                if (folder == null) {
                    Text("Desactivada. Elige una carpeta para activarla.", color = Down)
                } else {
                    Text("Carpeta: $folder")
                    if (vm.lastBackup > 0) Text(
                        "Última copia: " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(vm.lastBackup)),
                        color = Muted, style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = pickNew) { Text(if (folder == null) "Elegir carpeta" else "Cambiar carpeta") }
                TextButton(onClick = pickRestore) { Text("Cargar una copia (sustituye lo actual)") }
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
