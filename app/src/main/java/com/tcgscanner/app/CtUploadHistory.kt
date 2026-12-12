package com.tcgscanner.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Una carta subida a CardTrader desde la app. */
data class CtUpload(
    val time: Long, val name: String, val set: String, val number: String, val qty: Int,
    val price: Double, val language: String, val condition: String, val foil: Boolean, val note: String,
)

/** Historial de lo que se ha subido a CardTrader (se guarda en el móvil, una línea por carta). */
object CtUploadHistory {
    private var file: File? = null

    fun init(ctx: Context) { file = File(ctx.filesDir, "ct_uploads.jsonl") }

    @Synchronized
    fun add(e: CtUpload) {
        try {
            val o = JSONObject().put("t", e.time).put("n", e.name).put("s", e.set).put("c", e.number).put("q", e.qty)
                .put("p", e.price).put("l", e.language).put("k", e.condition).put("f", e.foil).put("w", e.note)
            file?.appendText(o.toString() + "\n")
        } catch (_: Exception) {}
    }

    @Synchronized
    fun all(): List<CtUpload> = try {
        file?.takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { line ->
            runCatching {
                val o = JSONObject(line)
                CtUpload(o.getLong("t"), o.optString("n"), o.optString("s"), o.optString("c"), o.optInt("q", 1),
                    o.optDouble("p"), o.optString("l"), o.optString("k"), o.optBoolean("f"), o.optString("w"))
            }.getOrNull()
        }.sortedByDescending { it.time }
    } catch (_: Exception) { emptyList() }

    @Synchronized
    fun clear() { try { file?.delete() } catch (_: Exception) {} }
}

@Composable
fun CtUploadHistoryDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var items by remember { mutableStateOf(CtUploadHistory.all()) }
    val dayFmt = remember { SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    fun csv(): String = buildString {
        append("fecha,hora,cantidad,nombre,edicion,numero,idioma,estado,foil,precio\n")
        for (i in items) append(
            "${dayFmt.format(Date(i.time))},${timeFmt.format(Date(i.time))},${i.qty},\"${i.name.replace("\"", "'")}\",${i.set},${i.number}," +
                "${i.language},${i.condition},${if (i.foil) "si" else "no"},${String.format(Locale.US, "%.2f", i.price)}\n",
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Historial de subidas a CardTrader") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (items.isEmpty()) Text("Todavía no has subido ninguna carta desde la app.")
                else {
                    val total = items.sumOf { it.qty * it.price }
                    Text("${items.size} subidas · ${items.sumOf { it.qty }} cartas · ${formatPrice(total, "EUR")} en total", fontWeight = FontWeight.Bold)
                    var lastDay = ""
                    for (i in items) {
                        val d = dayFmt.format(Date(i.time))
                        if (d != lastDay) {
                            lastDay = d
                            Text(d, color = Accent.color, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("${i.qty}× ${i.name}", fontWeight = FontWeight.SemiBold)
                                Text(
                                    listOf(timeFmt.format(Date(i.time)), i.set.uppercase(), i.number, languageLabel(i.language), i.condition, if (i.foil) "Foil" else "")
                                        .filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall, color = Muted,
                                )
                            }
                            Text(formatPrice(i.price, "EUR"), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = items.isNotEmpty(), onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/csv")
                    .putExtra(android.content.Intent.EXTRA_TEXT, csv())
                context.startActivity(android.content.Intent.createChooser(send, "Compartir historial"))
            }) { Text("Compartir") }
        },
        dismissButton = {
            Row {
                TextButton(enabled = items.isNotEmpty(), onClick = { CtUploadHistory.clear(); items = emptyList() }) { Text("Borrar") }
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }
        },
    )
}
