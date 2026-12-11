package com.tcgscanner.app

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

/** Importaciones de CSV hechas en la app, para revisarlas y deshacer solo una de ellas. */
@Composable
fun ImportHistoryDialog(vm: AppViewModel, binderId: String?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val logs = vm.imports.filter { binderId == null || it.binderId == binderId }
    var confirm by remember { mutableStateOf<ImportLog?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Importaciones de CSV") },
        text = {
            if (logs.isEmpty()) Text("Todavía no has importado ningún CSV.", color = Muted)
            else Column {
                Text(
                    "Deshacer quita solo las cartas que sumó esa importación; lo demás de la colección no se toca.",
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(logs, key = { it.id }) { log ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(log.at)),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "${log.items.size} cartas · ${log.copies} copias · ${vm.binderName(log.binderId)}",
                                    color = Muted, style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(onClick = { confirm = log }) { Text("Deshacer", color = Down) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )

    confirm?.let { log ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("¿Deshacer esta importación?") },
            text = { Text("Se quitarán ${log.copies} copias (${log.items.size} cartas) que sumó el CSV de ${vm.binderName(log.binderId)}.") },
            confirmButton = {
                TextButton(onClick = {
                    val msg = vm.undoImport(log)
                    confirm = null
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }) { Text("Deshacer", color = Down) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar") } },
        )
    }
}
