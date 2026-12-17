package com.tcgscanner.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Combos de Commander con la API pública de Commander Spellbook (la misma base de combos que usan
 * EDHREC y Moxfield): buscar combos, ver cuáles puedes montar con tu colección y estimar el
 * bracket de un mazo.
 */
object Spellbook {
    private const val BASE = "https://backend.commanderspellbook.com"

    data class ComboCard(val name: String, val image: String?)
    data class Combo(
        val id: String, val cards: List<ComboCard>, val produces: List<String>, val steps: String,
        val mana: String, val prereq: String, val bracket: String, val identity: String, val popularity: Int,
        val priceEur: String?,
    ) {
        val url get() = "https://commanderspellbook.com/combo/$id/"
    }
    data class MyCombos(val included: List<Combo>, val almost: List<Combo>, val almostColors: List<Combo>)
    data class Bracket(val tag: String, val combos: List<Combo>)

    private fun combo(v: JSONObject): Combo {
        val uses = v.optJSONArray("uses") ?: JSONArray()
        val cards = (0 until uses.length()).mapNotNull { uses.optJSONObject(it)?.optJSONObject("card") }.map {
            ComboCard(it.optString("name"), it.optString("imageUriFrontNormal").ifBlank { null })
        }
        val prod = v.optJSONArray("produces") ?: JSONArray()
        val produces = (0 until prod.length()).mapNotNull { prod.optJSONObject(it)?.optJSONObject("feature")?.optString("name") }
        val prereq = listOf(v.optString("easyPrerequisites"), v.optString("notablePrerequisites")).filter { it.isNotBlank() }.joinToString("\n")
        return Combo(
            v.optString("id"), cards, produces, v.optString("description"), v.optString("manaNeeded"), prereq,
            v.optString("bracketTag"), v.optString("identity"), v.optInt("popularity"),
            v.optJSONObject("prices")?.optString("cardmarket")?.ifBlank { null },
        )
    }

    private fun list(a: JSONArray?): List<Combo> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { combo(it) }

    private fun get(url: String): String? {
        val req = Request.Builder().url(url).header("User-Agent", "TCGScanner/2.0 (Android)").header("Accept", "application/json").build()
        CardApi.downloadClient.newCall(req).execute().use { r -> return if (r.isSuccessful) r.body?.string() else null }
    }

    private fun post(path: String, body: JSONObject): String? {
        val req = Request.Builder().url(BASE + path).header("User-Agent", "TCGScanner/2.0 (Android)")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        CardApi.downloadClient.newCall(req).execute().use { r -> return if (r.isSuccessful) r.body?.string() else null }
    }

    private fun deckBody(main: List<String>, commanders: List<String>) = JSONObject()
        .put("main", JSONArray().also { a -> main.distinct().forEach { a.put(JSONObject().put("card", it).put("quantity", 1)) } })
        .put("commanders", JSONArray().also { a -> commanders.distinct().forEach { a.put(JSONObject().put("card", it).put("quantity", 1)) } })

    /** Nombres de cartas que encajan con lo escrito (Scryfall; vale en español), para elegir cuál. */
    suspend fun names(query: String): List<String> = withContext(Dispatchers.IO) {
        val body = get("https://api.scryfall.com/cards/autocomplete?include_multilingual=true&q=" + URLEncoder.encode(query.trim(), "UTF-8"))
            ?: return@withContext emptyList()
        val a = JSONObject(body).optJSONArray("data") ?: return@withContext emptyList()
        (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
    }

    /** Imagen pequeña de una carta por su nombre exacto (Scryfall). */
    fun imageOf(name: String) =
        "https://api.scryfall.com/cards/named?format=image&version=normal&exact=" + URLEncoder.encode(name, "UTF-8")

    /** Búsqueda con la sintaxis de Commander Spellbook (nombre de carta, o p. ej. «result:infinite»). */
    suspend fun search(query: String): List<Combo> = withContext(Dispatchers.IO) {
        val q = query.trim().let { if (':' in it || '"' in it) it else "card:\"$it\"" }
        val body = get("$BASE/variants/?q=${URLEncoder.encode(q, "UTF-8")}&limit=40&ordering=-popularity") ?: error("Sin respuesta de Commander Spellbook")
        list(JSONObject(body).optJSONArray("results"))
    }

    suspend fun findMyCombos(main: List<String>, commanders: List<String> = emptyList()): MyCombos = withContext(Dispatchers.IO) {
        val body = post("/find-my-combos", deckBody(main, commanders)) ?: error("Sin respuesta de Commander Spellbook")
        val r = JSONObject(body).optJSONObject("results") ?: JSONObject()
        MyCombos(list(r.optJSONArray("included")), list(r.optJSONArray("almostIncluded")), list(r.optJSONArray("almostIncludedByAddingColors")))
    }

    suspend fun estimateBracket(main: List<String>, commanders: List<String>): Bracket = withContext(Dispatchers.IO) {
        val body = post("/estimate-bracket", deckBody(main, commanders)) ?: error("Sin respuesta de Commander Spellbook")
        val o = JSONObject(body)
        val cv = o.optJSONArray("combos") ?: JSONArray()
        val combos = (0 until cv.length()).mapNotNull { cv.optJSONObject(it) }.map { it.optJSONObject("combo") ?: it.optJSONObject("variant") ?: it }
            .filter { it.has("uses") }.map { combo(it) }
        Bracket(o.optString("bracketTag"), combos)
    }

    /** Etiqueta de bracket de Commander Spellbook en español. */
    fun bracketLabel(tag: String) = when (tag) {
        "E" -> "Exhibición"
        "C" -> "Básico"
        "O" -> "Peculiar"
        "P" -> "Potente"
        "S" -> "Picante"
        "R" -> "Despiadado"
        "B" -> "Prohibido"
        else -> tag
    }

    fun bracketColor(tag: String) = when (tag) {
        "E", "C" -> Color(0xFF4CB963)
        "O", "P" -> Color(0xFF4FA3E0)
        "S" -> Color(0xFFE0B23A)
        "R", "B" -> Color(0xFFE5533D)
        else -> Color(0xFF888888)
    }

    private val RESULTS = mapOf(
        "win the game" to "Ganas la partida",
        "infinite mana" to "Maná infinito",
        "infinite colorless mana" to "Maná incoloro infinito",
        "infinite colored mana" to "Maná de colores infinito",
        "infinite damage" to "Daño infinito",
        "infinite lifegain" to "Vidas infinitas",
        "infinite life" to "Vidas infinitas",
        "infinite lifeloss" to "Pérdida de vidas infinita",
        "infinite draw" to "Robo infinito",
        "infinite card draw" to "Robo infinito",
        "infinite mill" to "Molienda infinita",
        "infinite tokens" to "Fichas infinitas",
        "infinite storm count" to "Tormenta infinita",
        "infinite etb" to "ETB infinitos",
        "infinite ltb" to "LTB infinitos",
        "infinite death triggers" to "Disparos de muerte infinitos",
        "infinite sacrifice triggers" to "Disparos de sacrificio infinitos",
        "infinite untap" to "Enderezar infinito",
        "infinite magnitude" to "Infinito",
        "exile your library" to "Exilias tu biblioteca",
        "each opponent loses the game" to "Cada oponente pierde la partida",
        "infinite combat phases" to "Combates infinitos",
        "infinite turns" to "Turnos infinitos",
    )

    fun result(s: String): String = RESULTS[s.lowercase()] ?: s
}

// ===================================================================== Pantalla «Combos Commander»

@Composable
fun CombosScreen(vm: AppViewModel) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<Spellbook.Combo>?>(null) }
    var choices by remember { mutableStateOf<List<String>?>(null) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var mine by remember { mutableStateOf<Spellbook.MyCombos?>(null) }
    val ownedNames = remember(vm.collection.size) {
        vm.collection.filter { it.card.game == Game.MTG }.map { it.card.oracleName.ifBlank { it.card.name }.lowercase() }.toSet()
    }
    fun run(block: suspend () -> Unit) {
        loading = true; error = null
        scope.launch {
            try { block() } catch (e: Exception) {
                error = "No se ha podido conectar con Commander Spellbook. Prueba más tarde."
                AppLog.i("combos", "Error: ${e.javaClass.simpleName}: ${e.message}")
            } finally { loading = false }
        }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Commander", subtitle = "Combos de Commander Spellbook", onBack = { vm.back() })
        TabRow(selectedTabIndex = tab, containerColor = BgTop, contentColor = Accent.color) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Buscar") })
            Tab(tab == 1, { tab = 1 }, text = { Text("Con mis cartas") })
        }
        if (tab == 0) {
            SearchBox(query, { query = it }, "Carta o comandante (p. ej. Atraxa)", onSearch = {
                if (query.isNotBlank()) run {
                    found = null; chosen = null
                    if (':' in query) { choices = null; found = Spellbook.search(query) }
                    else {
                        val n = Spellbook.names(query)
                        val exact = n.firstOrNull { it.equals(query.trim(), true) }
                        if (exact != null || n.size == 1) {
                            choices = null; chosen = exact ?: n.first(); found = Spellbook.search(chosen!!)
                        } else choices = n
                    }
                }
            })
        } else if (mine == null && !loading) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(
                    "Busca entre tus ${ownedNames.size} cartas de Magic distintas qué combos puedes montar ya y a cuáles te falta una sola carta.",
                    color = Muted,
                )
                Pad(10)
                Button(onClick = {
                    val names = vm.collection.filter { it.card.game == Game.MTG }.map { it.card.oracleName.ifBlank { it.card.name } }
                    run { mine = Spellbook.findMyCombos(names) }
                }, enabled = ownedNames.isNotEmpty(), colors = ButtonDefaults.buttonColors(containerColor = Accent.color)) {
                    Text("Buscar combos en mi colección", color = Color.Black)
                }
            }
        }
        when {
            loading -> Column(Modifier.fillMaxWidth().padding(30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Accent.color); Pad(8); Text("Consultando Commander Spellbook…", color = Muted)
            }
            error != null -> Text(error!!, color = Down, modifier = Modifier.padding(16.dp))
            tab == 0 && choices != null -> {
                val list = choices!!
                if (list.isEmpty()) Text("No hay ninguna carta con ese nombre.", color = Muted, modifier = Modifier.padding(16.dp))
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item { Text("¿Cuál de ellas?", color = Muted, modifier = Modifier.padding(start = 16.dp, top = 8.dp)) }
                    items(list) { n ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                choices = null; chosen = n; run { found = Spellbook.search(n) }
                            }.padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(Spellbook.imageOf(n), n, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(width = 60.dp, height = 84.dp).clip(RoundedCornerShape(4.dp)))
                            Text(n, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
            tab == 0 -> {
                Column {
                    chosen?.let { Text("Combos con $it", fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 16.dp, top = 4.dp)) }
                    ComboList(vm, found ?: emptyList(), ownedNames, empty = if (found == null) "Escribe el nombre de una carta, por ejemplo «Atraxa», pulsa buscar y elige cuál." else "No hay combos con esa carta.")
                }
            }
            else -> mine?.let { m ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item { SectionTitle("Puedes montarlos ya (${m.included.size})") }
                    items(m.included) { ComboItem(it, ownedNames, vm) }
                    item { SectionTitle("Te falta una carta (${m.almost.size})") }
                    items(m.almost) { ComboItem(it, ownedNames, vm) }
                    if (m.almostColors.isNotEmpty()) {
                        item { SectionTitle("Te falta una carta de otros colores (${m.almostColors.size})") }
                        items(m.almostColors) { ComboItem(it, ownedNames, vm) }
                    }
                    item {
                        TextButton(onClick = { mine = null }, modifier = Modifier.padding(start = 8.dp)) { Text("Volver a buscar") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(t: String) {
    Text(t, fontWeight = FontWeight.Bold, color = Accent.color, modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp))
}

@Composable
private fun ComboList(vm: AppViewModel, list: List<Spellbook.Combo>, owned: Set<String>, empty: String) {
    if (list.isEmpty()) { Text(empty, color = Muted, modifier = Modifier.padding(16.dp)); return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        items(list) { ComboItem(it, owned, vm) }
    }
}

/** Tarjeta de un combo: cartas (en gris las que no tienes), resultado, bracket; al tocar, los pasos. */
@Composable
fun ComboItem(c: Spellbook.Combo, owned: Set<String>, vm: AppViewModel? = null) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var big by remember { mutableStateOf<Spellbook.ComboCard?>(null) }
    if (vm != null) big?.let { k -> ComboCardDialog(vm, k) { big = null } }
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).clickable { open = !open },
        colors = CardDefaults.cardColors(containerColor = Panel),
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                c.cards.forEach { k ->
                    val have = owned.isEmpty() || k.name.lowercase() in owned
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.size(width = 122.dp, height = 190.dp)) {
                        Box(
                            Modifier.size(width = 120.dp, height = 167.dp).clip(RoundedCornerShape(7.dp))
                                .clickable(enabled = vm != null) { big = k }
                                .then(if (!have) Modifier.border(2.dp, Down, RoundedCornerShape(5.dp)) else Modifier),
                        ) {
                            AsyncImage(k.image, k.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                                alpha = if (have) 1f else 0.45f)
                        }
                        Text(if (have) k.name else "Falta: ${k.name}", fontSize = 11.sp, maxLines = 1, color = if (have) Muted else Down)
                    }
                }
            }
            Pad(4)
            Text(c.produces.joinToString(" · ") { Spellbook.result(it) }, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (c.bracket.isNotBlank()) Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(Spellbook.bracketColor(c.bracket).copy(alpha = 0.25f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) { Text(Spellbook.bracketLabel(c.bracket), fontSize = 12.sp) }
                if (c.mana.isNotBlank()) Text("Maná: ${c.mana}", color = Muted, fontSize = 12.sp)
                c.priceEur?.let { Text("≈ $it €", color = Muted, fontSize = 12.sp) }
            }
            if (open) {
                Pad(6)
                if (c.prereq.isNotBlank()) {
                    Text("Requisitos", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(c.prereq, style = MaterialTheme.typography.bodySmall)
                    Pad(4)
                }
                Text("Pasos (en inglés)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                c.steps.split("\n").filter { it.isNotBlank() }.forEachIndexed { i, s ->
                    Text("${i + 1}. $s", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(c.url))) }) {
                    Text("Abrir en Commander Spellbook")
                }
            } else Text("Toca para ver los pasos", color = Muted, fontSize = 11.sp)
        }
    }
}

/** Combos y bracket estimado de un mazo (desde la pantalla del mazo). */
@Composable
fun DeckCombosDialog(vm: AppViewModel, deck: Deck, onDismiss: () -> Unit) {
    var state by remember { mutableStateOf<Pair<Spellbook.Bracket, Spellbook.MyCombos>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(deck.id) {
        try {
            val commanders = deck.cards.filter { it.board == Board.COMMANDER }.map { it.card.oracleName.ifBlank { it.card.name } }
            val main = deck.cards.filter { it.board != Board.COMMANDER && it.board != Board.SIDE }.map { it.card.oracleName.ifBlank { it.card.name } }
            state = Spellbook.estimateBracket(main, commanders) to Spellbook.findMyCombos(main, commanders)
        } catch (e: Exception) {
            error = "No se ha podido conectar con Commander Spellbook. Prueba más tarde."
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Combos y nivel del mazo") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                when {
                    error != null -> Text(error!!, color = Down)
                    state == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Accent.color); Text("  Consultando…", color = Muted)
                    }
                    else -> {
                        val (b, m) = state!!
                        Text("Bracket estimado: ${Spellbook.bracketLabel(b.tag)}", fontWeight = FontWeight.Bold,
                            color = Spellbook.bracketColor(b.tag))
                        Text("Estimación de Commander Spellbook según las cartas y combos del mazo.", color = Muted,
                            style = MaterialTheme.typography.labelSmall)
                        Pad(8)
                        Text("Combos en el mazo (${m.included.size})", fontWeight = FontWeight.Bold)
                        m.included.forEach { ComboItem(it, emptySet(), vm) }
                        if (m.almost.isNotEmpty()) {
                            Pad(6)
                            Text("A una carta (${m.almost.size})", fontWeight = FontWeight.Bold)
                            val have = deck.cards.map { it.card.oracleName.ifBlank { it.card.name }.lowercase() }.toSet()
                            m.almost.take(30).forEach { ComboItem(it, have, vm) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}


/** Carta de un combo en grande: imagen, qué hace y añadirla a una lista (para conseguirla). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ComboCardDialog(vm: AppViewModel, k: Spellbook.ComboCard, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val card = remember(k.name) { runCatching { MtgLocal.byName(k.name) }.getOrNull() }
    val lists = vm.listsFor(Game.MTG)
    var target by remember { mutableStateOf(lists.firstOrNull()?.id ?: "__new") }
    var newName by remember { mutableStateOf("Me faltan (Commander)") }
    var qty by remember { mutableStateOf(1) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(k.name) },
        text = {
            Column(Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState())) {
                AsyncImage(
                    card?.imageUrl ?: k.image, k.name, contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)),
                )
                Pad(8)
                if (card != null) {
                    if (card.typeLine.isNotBlank()) Text(card.typeLine, fontWeight = FontWeight.Bold)
                    if (card.text.isNotBlank()) Text(card.text, style = MaterialTheme.typography.bodyMedium)
                    card.price?.let { Text("Precio: " + formatPrice(it, card.currency), color = Muted) }
                } else Text("Texto no disponible: descarga la base de Magic en ⚙ › Base de cartas.", color = Muted,
                    style = MaterialTheme.typography.bodySmall)
                Pad(12)
                Text("Añadir a una lista", fontWeight = FontWeight.Bold, color = Accent.color)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    lists.forEach { b ->
                        androidx.compose.material3.FilterChip(target == b.id, { target = b.id }, { Text(b.name) })
                    }
                    androidx.compose.material3.FilterChip(target == "__new", { target = "__new" }, { Text("+ Nueva lista") })
                }
                if (target == "__new") androidx.compose.material3.OutlinedTextField(
                    newName, { newName = it }, label = { Text("Nombre de la lista") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Cantidad", Modifier.weight(1f))
                    TextButton(onClick = { if (qty > 1) qty-- }) { Text("−") }
                    Text("$qty", fontWeight = FontWeight.Bold)
                    TextButton(onClick = { qty++ }) { Text("+") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = card != null, onClick = {
                val c = card ?: return@TextButton
                val id = if (target == "__new") vm.addBinder(newName.ifBlank { "Me faltan" }, isList = true, inGame = Game.MTG).id else target
                vm.add(c, foil = false, qty = qty, binderId = id)
                android.widget.Toast.makeText(ctx, "Añadida a «${vm.binderName(id)}»", android.widget.Toast.LENGTH_SHORT).show()
                onDismiss()
            }) { Text("Añadir a la lista") }
        },
        dismissButton = {
            Row {
                if (card != null) TextButton(onClick = { onDismiss(); vm.open(Route.CardDetail(card)) }) { Text("Ficha") }
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }
        },
    )
}
