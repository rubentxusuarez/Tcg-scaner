package com.tcgscanner.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Mazos preconstruidos (Commander...) desde MTGJSON: se eligen por nombre y se añaden enteros. */
object PreconDecks {
    class DeckInfo(val fileName: String, val name: String, val code: String, val date: String, val type: String)
    class Ref(val name: String, val set: String, val number: String, val count: Int, val foil: Boolean)

    private var cache: List<DeckInfo>? = null

    suspend fun list(): List<DeckInfo> = withContext(Dispatchers.IO) {
        cache?.let { return@withContext it }
        val body = CardApi.httpGet("https://mtgjson.com/api/v5/DeckList.json") ?: return@withContext emptyList()
        val arr = JSONObject(body).optJSONArray("data") ?: return@withContext emptyList()
        val out = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
            DeckInfo(it.optString("fileName"), it.optString("name"), it.optString("code"), it.optString("releaseDate"), it.optString("type"))
        }.filter { it.fileName.isNotBlank() && it.type.contains("Commander", ignoreCase = true) }
            .sortedByDescending { it.date }
        cache = out
        out
    }

    /** Las cartas del mazo (comandante y mazo principal; sin fichas ni banquillo). */
    suspend fun refs(d: DeckInfo): List<Ref> = withContext(Dispatchers.IO) {
        val body = CardApi.httpGet("https://mtgjson.com/api/v5/decks/${d.fileName}.json") ?: return@withContext emptyList()
        val data = JSONObject(body).optJSONObject("data") ?: return@withContext emptyList()
        val out = mutableListOf<Ref>()
        for (section in listOf("commander", "mainBoard")) {
            val a = data.optJSONArray(section) ?: continue
            for (i in 0 until a.length()) {
                val c = a.optJSONObject(i) ?: continue
                out += Ref(c.optString("name"), c.optString("setCode"), c.optString("number"), c.optInt("count", 1), c.optBoolean("isFoil"))
            }
        }
        out
    }

    suspend fun resolve(r: Ref): Card? {
        if (r.set.isBlank() || r.number.isBlank()) return null
        val q = ScanQuery.ByCode(Game.MTG, code = "${r.set} ${r.number}", set = r.set, number = r.number)
        return CardApi.lookup(q).firstOrNull()
    }
}

@Composable
fun PreconDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var decks by remember { mutableStateOf<List<PreconDecks.DeckInfo>?>(null) }
    var filter by remember { mutableStateOf("") }
    var working by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { decks = PreconDecks.list() }

    AlertDialog(
        onDismissRequest = { if (working == null) onDismiss() },
        title = { Text("Añadir mazo precon (Commander)") },
        text = {
            Column {
                if (working != null) {
                    Text(working!!, color = Amber)
                } else {
                    OutlinedTextField(filter, { filter = it }, singleLine = true, placeholder = { Text("Buscar mazo…") },
                        modifier = Modifier.fillMaxWidth())
                    val list = decks
                    when {
                        list == null -> Text("Cargando mazos…", color = Muted, modifier = Modifier.padding(top = 8.dp))
                        list.isEmpty() -> Text("No se pudo cargar la lista de mazos. Revisa la conexión.", color = Down, modifier = Modifier.padding(top = 8.dp))
                        else -> {
                            val f = filter.trim().lowercase()
                            val shown = list.filter { f.isEmpty() || f in it.name.lowercase() || f in it.code.lowercase() }
                            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                                items(shown.take(200)) { d ->
                                    Column(
                                        Modifier.fillMaxWidth().clickable {
                                            scope.launch {
                                                working = "Cargando ${d.name}…"
                                                val refs = PreconDecks.refs(d)
                                                if (refs.isEmpty()) { working = null; vm.message = "No se pudo leer ese mazo"; return@launch }
                                                var added = 0; var missed = 0
                                                refs.forEachIndexed { i, r ->
                                                    working = "Añadiendo cartas… ${i + 1}/${refs.size}"
                                                    val card = PreconDecks.resolve(r)
                                                    if (card == null) missed++ else {
                                                        vm.addPending(CollectionEntry(card, r.count, r.foil, 0L, "", null, "English", vm.lastCondition()))
                                                        added += r.count
                                                    }
                                                }
                                                AppLog.i("mazos", "${d.name}: $added cartas añadidas, $missed sin encontrar")
                                                working = null
                                                vm.message = "${d.name}: $added cartas en el lote" + if (missed > 0) " ($missed no se encontraron)" else ""
                                                onDismiss()
                                                vm.selectTab(Tab.SCAN)
                                            }
                                        }.padding(vertical = 8.dp),
                                    ) {
                                        Text(d.name, maxLines = 2)
                                        Text("${d.code} · ${d.date.take(4)}", color = Muted, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(enabled = working == null, onClick = onDismiss) { Text("Cerrar") } },
    )
}
