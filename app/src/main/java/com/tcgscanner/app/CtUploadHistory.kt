package com.tcgscanner.app

import android.content.Context
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.aspectRatio
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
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
    val session: Long = 0L,          // inicio de la subida (todas las cartas de una misma subida)
    val productId: Long = 0L,        // id del producto en CardTrader (para poder deshacer)
    val blueprintId: Long = 0L,
    val bpName: String = "",         // nombre de la versión de CardTrader que se usó
    val binderId: String = "",       // colección o lista de la que salió
    val card: String = "",           // la carta (JSON) para devolverla a su colección al deshacer
    val undone: Boolean = false,
    val notFound: Boolean = false,   // se intentó deshacer y no estaba en CardTrader (vendida, cambiada…)
)

/** Historial de lo que se ha subido a CardTrader (se guarda en el móvil, una línea por carta). */
object CtUploadHistory {
    private var file: File? = null

    fun init(ctx: Context) { file = File(ctx.filesDir, "ct_uploads.jsonl") }

    @Synchronized
    fun add(e: CtUpload) {
        try {
            file?.appendText(toJson(e).toString() + "\n")
        } catch (_: Exception) {}
    }

    private fun toJson(e: CtUpload) = JSONObject().put("t", e.time).put("n", e.name).put("s", e.set).put("c", e.number).put("q", e.qty)
        .put("p", e.price).put("l", e.language).put("k", e.condition).put("f", e.foil).put("w", e.note)
        .put("ss", e.session).put("pid", e.productId).put("b", e.blueprintId).put("bn", e.bpName)
        .put("bi", e.binderId).put("cj", e.card).put("u", e.undone).put("nf", e.notFound)

    /** Marca como deshechas (borradas de CardTrader) las subidas indicadas. */
    @Synchronized
    fun markUndone(done: Set<Long>, notFound: Set<Long> = emptySet()) {
        val all = all().map {
            when (it.time) { in done -> it.copy(undone = true); in notFound -> it.copy(notFound = true); else -> it }
        }.sortedBy { it.time }
        try { file?.writeText(all.joinToString("") { toJson(it).toString() + "\n" }) } catch (_: Exception) {}
    }

    /** Subidas agrupadas por sesión (las antiguas, sin sesión, se agrupan si van seguidas: menos de 3 min entre una y otra). */
    fun sessions(): List<List<CtUpload>> {
        val list = all().sortedBy { it.time }
        val out = mutableListOf<MutableList<CtUpload>>()
        for (u in list) {
            val last = out.lastOrNull()?.lastOrNull()
            val same = last != null && (if (u.session > 0 || last.session > 0) u.session == last.session else u.time - last.time < 3 * 60_000)
            if (same) out.last().add(u) else out.add(mutableListOf(u))
        }
        return out.reversed()
    }

    @Synchronized
    fun all(): List<CtUpload> = try {
        file?.takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { line ->
            runCatching {
                val o = JSONObject(line)
                CtUpload(o.getLong("t"), o.optString("n"), o.optString("s"), o.optString("c"), o.optInt("q", 1),
                    o.optDouble("p"), o.optString("l"), o.optString("k"), o.optBoolean("f"), o.optString("w"),
                    o.optLong("ss"), o.optLong("pid"), o.optLong("b"), o.optString("bn"), o.optString("bi"),
                    o.optString("cj"), o.optBoolean("u"), o.optBoolean("nf"))
            }.getOrNull()
        }.sortedByDescending { it.time }
    } catch (_: Exception) { emptyList() }

    @Synchronized
    fun clear() { try { file?.delete() } catch (_: Exception) {} }
}

@Composable
fun CtUploadHistoryDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var sessions by remember { mutableStateOf(CtUploadHistory.sessions()) }
    var open by remember { mutableStateOf<Long?>(sessions.firstOrNull()?.first()?.time) }
    var undo by remember { mutableStateOf<List<CtUpload>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var gallery by remember { mutableStateOf<List<CtUpload>?>(null) }
    val dayFmt = remember { SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    fun csv(): String = buildString {
        append("sesion,fecha,hora,cantidad,nombre,edicion,numero,idioma,estado,foil,precio,version_cardtrader,deshecha\n")
        sessions.forEachIndexed { si, ses ->
            for (i in ses) append(
                "${sessions.size - si},${dayFmt.format(Date(i.time))},${timeFmt.format(Date(i.time))},${i.qty},\"${i.name.replace("\"", "'")}\",${i.set},${i.number}," +
                    "${i.language},${i.condition},${if (i.foil) "si" else "no"},${String.format(Locale.US, "%.2f", i.price)}," +
                    "\"${i.bpName.replace("\"", "'")}\",${if (i.undone) "si" else "no"}\n",
            )
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Historial de subidas a CardTrader") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                if (sessions.isEmpty()) Text("Todavía no has subido ninguna carta desde la app.")
                busy?.let { Text(it, color = Accent.color, fontWeight = FontWeight.Bold) }
                sessions.forEachIndexed { si, ses ->
                    val first = ses.first()
                    val live = ses.filter { !it.undone && !it.notFound }
                    val expanded = open == first.time
                    // Cabecera de la subida: fecha, hora, cartas, total y botón de deshacer
                    Column(
                        Modifier.fillMaxWidth().padding(top = 10.dp)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(Panel)
                            .clickable { open = if (expanded) null else first.time }.padding(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Subida ${sessions.size - si} · ${dayFmt.format(Date(first.time))} ${timeFmt.format(Date(first.time))}",
                                    fontWeight = FontWeight.Bold, color = Accent.color)
                                Text("${ses.size} cartas distintas · ${ses.sumOf { it.qty }} en total · ${formatPrice(ses.sumOf { it.qty * it.price }, "EUR")}" +
                                    (if (ses.any { it.undone }) " · ${ses.count { it.undone }} deshechas" else "") +
                                    (if (ses.any { it.notFound }) " · ${ses.count { it.notFound }} no encontradas" else ""),
                                    style = MaterialTheme.typography.labelSmall, color = Muted)
                            }
                            Text(if (expanded) "▲" else "▼", color = Muted)
                        }
                        if (expanded) {
                            for (i in ses) Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text("${i.qty}× ${i.name}", fontWeight = FontWeight.SemiBold,
                                        textDecoration = if (i.undone) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                                    Text(listOf(timeFmt.format(Date(i.time)), i.set.uppercase(), i.number, languageLabel(i.language), i.condition,
                                        if (i.foil) "Foil" else "", if (i.undone) "deshecha" else "", if (i.notFound) "no encontrada en CardTrader: quítala a mano" else "")
                                        .filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = Muted)
                                    if (i.bpName.isNotBlank() && i.bpName != i.name)
                                        Text("En CardTrader: ${i.bpName}", style = MaterialTheme.typography.labelSmall, color = Muted)
                                }
                                Text(formatPrice(i.price, "EUR"), fontWeight = FontWeight.Bold)
                            }
                            TextButton(onClick = { gallery = ses }) { Text("🖼 Ver las cartas en imágenes") }
                            if (live.isNotEmpty()) TextButton(enabled = busy == null, onClick = { undo = live }) {
                                Text("↩ Deshacer esta subida (borrar de CardTrader)", color = Down)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = sessions.isNotEmpty(), onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/csv")
                    .putExtra(android.content.Intent.EXTRA_TEXT, csv())
                context.startActivity(android.content.Intent.createChooser(send, "Compartir historial"))
            }) { Text("Compartir") }
        },
        dismissButton = {
            Row {
                TextButton(enabled = sessions.isNotEmpty() && busy == null, onClick = { CtUploadHistory.clear(); sessions = emptyList() }) { Text("Borrar") }
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }
        },
    )
    gallery?.let { UploadGallery(it) { gallery = null } }
    undo?.let { list ->
        var giveBack by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { undo = null },
            title = { Text("¿Deshacer la subida?") },
            text = {
                Column {
                    Text("Se borrarán de tu stock de CardTrader estas ${list.size} cartas (${list.sumOf { it.qty }} en total). " +
                        "Si alguna ya se ha vendido o la has cambiado, puede que no se encuentre: te lo dirá.")
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { giveBack = !giveBack }) {
                        androidx.compose.material3.Checkbox(giveBack, { giveBack = it })
                        Text("Guardar las cartas en una lista nueva («Deshecho CardTrader …») para corregirlas y volver a subirlas sin escanear")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    undo = null
                    scope.launch {
                        busy = "Buscando las cartas en tu stock…"
                        val first = list.minOf { it.time }
                        val listName = "Deshecho CardTrader " + SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(first))
                        var target: String? = null
                        val stock = runCatching { CardTrader.stock(vm.ctToken) }.getOrElse { busy = "No se pudo leer el stock: ${it.message}"; return@launch }
                        val used = HashSet<Long>()
                        val done = HashSet<Long>()
                        var missing = 0
                        val notFound = HashSet<Long>()
                        for ((n, u) in list.withIndex()) {
                            busy = "Borrando ${n + 1}/${list.size}…"
                            val cents = Math.round(u.price * 100)
                            val hit = stock.firstOrNull { it.id == u.productId && u.productId > 0 }
                                ?: stock.firstOrNull { it.id !in used && u.blueprintId > 0 && it.blueprintId == u.blueprintId && it.priceCents == cents && it.foil == u.foil }
                                ?: stock.firstOrNull { it.id !in used && it.name.equals(u.name, true) && it.priceCents == cents && it.foil == u.foil && it.quantity == u.qty }
                            if (hit == null) { missing++; notFound += u.time; continue }
                            try {
                                // Si el producto tiene más cantidad (se juntó con otro), solo se quita lo que se subió
                                if (hit.quantity > u.qty) CardTrader.update(vm.ctToken, hit.id, null, hit.quantity - u.qty)
                                else CardTrader.delete(vm.ctToken, hit.id)
                                used += hit.id; done += u.time
                                if (giveBack) {
                                    // La carta: guardada en el historial o, en subidas antiguas, buscada por edición y número
                                    val c = runCatching { Card.fromJson(org.json.JSONObject(u.card)) }.getOrNull()
                                        ?: CardApi.lookup(ScanQuery.ByCode(Game.MTG, "${u.set} ${u.number}", u.set, u.number, "en", u.foil)).firstOrNull()
                                        ?: CardApi.lookup(ScanQuery.ByCode(Game.ONE_PIECE, u.number)).firstOrNull()
                                    if (c != null) {
                                        val id = target ?: vm.addBinder(listName, isList = true, inGame = c.game).id.also { target = it }
                                        vm.restoreFromCardTrader(c, u.qty, u.foil, id, u.language, u.condition)
                                    }
                                }
                            } catch (e: Exception) { missing++; notFound += u.time }
                            kotlinx.coroutines.delay(150)
                        }
                        CtUploadHistory.markUndone(done, notFound)
                        vm.ctStock = null
                        sessions = CtUploadHistory.sessions()
                        busy = "✓ Borradas ${done.size} de ${list.size}" + (if (missing > 0) " · $missing no encontradas (mira tu stock en CardTrader)" else "") +
                            (if (target != null) " · guardadas en la lista «$listName»" else "")
                    }
                }) { Text("Deshacer", color = Down) }
            },
            dismissButton = { TextButton(onClick = { undo = null }) { Text("Cancelar") } },
        )
    }
}


/** Imagen de una carta subida: la guardada, la de CardTrader o (Magic) la de Scryfall por edición y número. */
private fun uploadImage(u: CtUpload): String? =
    runCatching { Card.fromJson(org.json.JSONObject(u.card)).imageUrl }.getOrNull()?.ifBlank { null }
        ?: CardTrader.meta[u.blueprintId]?.image?.ifBlank { null }
        ?: if (u.set.isNotBlank() && u.number.isNotBlank() && !u.number.contains("-"))
            "https://api.scryfall.com/cards/${u.set.lowercase()}/${u.number}?format=image&version=normal" else null

/** Las cartas de una subida en cuadrícula, con su cantidad y precio. Tocar una la amplía. */
@Composable
private fun UploadGallery(list: List<CtUpload>, onDismiss: () -> Unit) {
    var big by remember { mutableStateOf<CtUpload?>(null) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxWidth().padding(8.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${list.size} cartas · ${list.sumOf { it.qty }} en total", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Cerrar") }
                }
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    androidx.compose.foundation.lazy.grid.GridCells.Fixed(3), Modifier.heightIn(max = 620.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                ) {
                    items(list.size) { idx ->
                        val u = list[idx]
                        Column(Modifier.clickable { big = u }) {
                            androidx.compose.foundation.layout.Box {
                                coil.compose.AsyncImage(uploadImage(u), u.name,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f)
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).background(Panel)
                                        .alpha(if (u.undone) 0.35f else 1f))
                                Text("${u.qty}×", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                                        .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.7f)).padding(horizontal = 6.dp))
                            }
                            Text(u.name, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(listOf(u.set.uppercase() + " " + u.number, if (u.foil) "Foil" else "", formatPrice(u.price, "EUR"))
                                .filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = Muted, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
    big?.let { u ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { big = null }) {
            Column(Modifier.clickable { big = null }, horizontalAlignment = Alignment.CenterHorizontally) {
                coil.compose.AsyncImage(uploadImage(u), u.name, modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)))
                Text("${u.qty}× ${u.name}" + if (u.bpName.isNotBlank() && u.bpName != u.name) "\nEn CardTrader: ${u.bpName}" else "",
                    color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
            }
        }
    }
}
