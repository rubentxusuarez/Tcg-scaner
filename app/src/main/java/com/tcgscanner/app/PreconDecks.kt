package com.tcgscanner.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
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
    class Ref(val name: String, val set: String, val number: String, val count: Int, val foil: Boolean, val commander: Boolean = false)

    /** Comandantes y colores de cada mazo (de la copia diaria en GitHub), para el buscador. */
    class Meta(val commanders: List<String>, val colors: String)
    @Volatile private var meta: Map<String, Meta>? = null

    suspend fun meta(): Map<String, Meta> = withContext(Dispatchers.IO) {
        meta ?: runCatching {
            val a = org.json.JSONArray(Mirror.get("tcglens:precon-index") ?: return@runCatching emptyMap<String, Meta>())
            (0 until a.length()).map { a.getJSONObject(it) }.associate { o ->
                val c = o.optJSONArray("cmd")
                o.optString("f") to Meta((0 until (c?.length() ?: 0)).map { c!!.optString(it) }, o.optString("col"))
            }
        }.getOrDefault(emptyMap()).also { if (it.isNotEmpty()) meta = it }
    }

    private var cache: List<DeckInfo>? = null
    private lateinit var dir: java.io.File
    private val listFile get() = java.io.File(dir, "decks_list.json")

    fun init(ctx: android.content.Context) {
        dir = java.io.File(ctx.noBackupFilesDir, "decks").also { it.mkdirs() }
        Thread { loadStored() }.start()
    }

    private fun loadStored() {
        try {
            if (!listFile.exists()) return
            val arr = org.json.JSONArray(listFile.readText())
            cache = (0 until arr.length()).map { arr.getJSONObject(it) }.map {
                DeckInfo(it.optString("f"), it.optString("n"), it.optString("c"), it.optString("d"), it.optString("t"))
            }
        } catch (_: Exception) {}
    }

    private fun store(list: List<DeckInfo>) {
        try {
            val arr = org.json.JSONArray()
            list.forEach { arr.put(JSONObject().put("f", it.fileName).put("n", it.name).put("c", it.code).put("d", it.date).put("t", it.type)) }
            listFile.writeText(arr.toString())
        } catch (_: Exception) {}
    }

    val storedCount: Int get() = cache?.size ?: 0

    /** Sin conexión o si MTGJSON no responde, devuelve una lista vacía (nunca cierra la app). */
    /** El servidor de MTGJSON no respondió la última vez. */
    var unreachable by androidx.compose.runtime.mutableStateOf(false)

    private fun fetchRemote(): List<DeckInfo> = try {
        fetchRemoteOrThrow().also { unreachable = false }
    } catch (e: Exception) {
        AppLog.i("mazos", "Sin conexión con MTGJSON: ${e.javaClass.simpleName}")
        unreachable = true
        emptyList()
    }

    private fun fetchRemoteOrThrow(): List<DeckInfo> {
        val body = CardApi.httpGet("https://mtgjson.com/api/v5/DeckList.json") ?: return emptyList()
        val arr = JSONObject(body).optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
            DeckInfo(it.optString("fileName"), it.optString("name"), it.optString("code"), it.optString("releaseDate"), it.optString("type"))
        }.filter { it.fileName.isNotBlank() && it.type.contains("Commander", ignoreCase = true) }
            .sortedByDescending { it.date }
    }

    /** Mazos nuevos desde la última vez que se guardó la lista (solo mira la lista, pesa muy poco). */
    suspend fun pendingNew(): Int = withContext(Dispatchers.IO) {
        val remote = fetchRemote()
        if (remote.isEmpty()) return@withContext 0
        val known = cache?.map { it.fileName }?.toSet() ?: emptySet()
        remote.count { it.fileName !in known }
    }

    /** Guarda la lista actual de mazos. */
    suspend fun sync() = withContext(Dispatchers.IO) {
        val remote = fetchRemote()
        if (remote.isNotEmpty()) { cache = remote; store(remote); AppLog.i("mazos", "Lista de mazos: ${remote.size}") }
    }

    /** Siempre intenta la lista al día; sin conexión usa la guardada. */
    suspend fun list(): List<DeckInfo> {
        sync()
        return cache ?: emptyList()
    }

    /** Las cartas del mazo (comandante y mazo principal; sin fichas ni banquillo). */
    suspend fun refs(d: DeckInfo): List<Ref> = withContext(Dispatchers.IO) {
        val f = java.io.File(dir, d.fileName.replace('/', '_') + ".json")
        val body = (if (f.exists()) f.readText() else null)
            ?: runCatching { CardApi.httpGet("https://mtgjson.com/api/v5/decks/${d.fileName}.json") }.getOrNull()?.also { runCatching { f.writeText(it) } }
            ?: return@withContext emptyList()
        val data = JSONObject(body).optJSONObject("data") ?: return@withContext emptyList()
        val out = mutableListOf<Ref>()
        for (section in listOf("commander", "mainBoard")) {
            val a = data.optJSONArray(section) ?: continue
            for (i in 0 until a.length()) {
                val c = a.optJSONObject(i) ?: continue
                out += Ref(c.optString("name"), c.optString("setCode"), c.optString("number"), c.optInt("count", 1), c.optBoolean("isFoil"),
                    commander = section == "commander")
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

/** Resultado de leer un mazo, para comprobarlo antes de añadirlo. */
class DeckReview(
    val deck: PreconDecks.DeckInfo,
    val entries: List<CollectionEntry>,
    val missing: List<String>,
) {
    val cards: Int get() = entries.sumOf { it.quantity }
    val currency: String get() = entries.firstOrNull()?.card?.currency ?: "EUR"
    val total: Double get() = entries.sumOf { it.total }
    val noPrice: List<CollectionEntry> get() = entries.filter { it.unitPrice == null || it.unitPrice == 0.0 }
    val pricey: List<CollectionEntry> get() = entries.filter { (it.unitPrice ?: 0.0) >= 40.0 }
    val duplicates: Int get() = entries.size - entries.map { it.card.key + it.foil }.distinct().size
    val ok: Boolean get() = cards == 100 && missing.isEmpty()
}

@Composable
fun PreconDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var decks by remember { mutableStateOf<List<PreconDecks.DeckInfo>?>(null) }
    var filter by remember { mutableStateOf("") }
    var working by remember { mutableStateOf<String?>(null) }
    var review by remember { mutableStateOf<DeckReview?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { decks = PreconDecks.list() }

    fun load(d: PreconDecks.DeckInfo) {
        scope.launch {
            working = "Cargando ${d.name}…"
            val refs = PreconDecks.refs(d)
            if (refs.isEmpty()) { working = null; vm.message = "No se pudo leer ese mazo"; return@launch }
            val entries = mutableListOf<CollectionEntry>()
            val missing = mutableListOf<String>()
            refs.forEachIndexed { i, r ->
                working = "Buscando cartas… ${i + 1}/${refs.size}"
                val card = PreconDecks.resolve(r)
                if (card == null) missing += (if (r.count > 1) "${r.count}× " else "") + r.name
                else entries += CollectionEntry(card, r.count, r.foil, 0L, "", null, "English", vm.lastCondition())
            }
            val rv = DeckReview(d, entries, missing)
            AppLog.i("mazos", "${d.name}: ${rv.cards} cartas, ${missing.size} sin encontrar, total ${"%.2f".format(rv.total)}, sin precio ${rv.noPrice.size}, caras ${rv.pricey.size}")
            working = null
            review = rv
        }
    }

    val rv = review
    AlertDialog(
        onDismissRequest = { if (working == null) onDismiss() },
        title = { Text(if (rv != null) rv.deck.name else "Añadir mazo precon (Commander)") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                if (working != null) {
                    Text(working!!, color = Amber)
                } else if (rv != null) {
                    Text(
                        (if (rv.cards == 100) "✓ " else "⚠ ") + "${rv.cards} cartas (se esperan 100)",
                        color = if (rv.cards == 100) androidx.compose.ui.graphics.Color.Unspecified else Down,
                    )
                    Text("Valor del mazo: " + formatPrice(rv.total, rv.currency), color = Amber)
                    if (rv.missing.isNotEmpty()) {
                        Text("⚠ No encontradas (${rv.missing.size}): " + rv.missing.joinToString(", "), color = Down,
                            modifier = Modifier.padding(top = 6.dp))
                    }
                    if (rv.noPrice.isNotEmpty()) {
                        Text("⚠ Sin precio (${rv.noPrice.size}): " + rv.noPrice.joinToString(", ") { it.card.name }.take(300),
                            color = Down, modifier = Modifier.padding(top = 6.dp))
                    }
                    if (rv.pricey.isNotEmpty()) {
                        Text("Cartas caras, revisa que el precio sea razonable:", color = Muted, modifier = Modifier.padding(top = 6.dp))
                        rv.pricey.sortedByDescending { it.unitPrice }.take(10).forEach {
                            Text("• ${it.card.name} (${it.card.setCode} ${it.card.number}): " + formatPrice(it.unitPrice, it.card.currency),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (rv.ok && rv.noPrice.isEmpty()) Text("Todo correcto.", color = Muted, modifier = Modifier.padding(top = 6.dp))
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
                                    Column(Modifier.fillMaxWidth().clickable { load(d) }.padding(vertical = 8.dp)) {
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
        confirmButton = {
            if (rv != null && working == null) TextButton(onClick = {
                rv.entries.forEach { vm.addPending(it) }
                AppLog.i("mazos", "${rv.deck.name}: añadidas ${rv.cards} cartas al lote")
                vm.message = "${rv.deck.name}: ${rv.cards} cartas en el lote"
                onDismiss()
                vm.selectTab(Tab.SCAN)
            }) { Text("Añadir al lote") }
        },
        dismissButton = {
            TextButton(enabled = working == null, onClick = { if (review != null) review = null else onDismiss() }) {
                Text(if (review != null) "Atrás" else "Cerrar")
            }
        },
    )
}
