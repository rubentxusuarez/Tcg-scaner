package com.tcgscanner.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.Locale
import java.util.UUID

/** Pantallas que se apilan encima de las pestañas. */
sealed class Route {
    data class CardDetail(val card: Card, val entry: CollectionEntry? = null) : Route()
    data class SetCards(val set: SetInfo) : Route()
    data class BinderView(val binderId: String?) : Route()   // null = toda la colección
    data class DeckView(val deckId: String) : Route()
}

enum class Tab(val label: String) { HOME("Inicio"), SEARCH("Buscar"), COLLECTION("Colección"), DECKS("Mazos"), SCAN("Escanear") }

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val file = File(app.filesDir, "collection.json")
    private val dataFile = File(app.filesDir, "data_v2.json")

    // ------------------------------------------------------------ Navegación
    var tab by mutableStateOf(Tab.HOME)
    val stack = mutableStateListOf<Route>()

    fun open(r: Route) { stack.add(r) }
    fun back(): Boolean = if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); true } else false
    fun selectTab(t: Tab) { stack.clear(); tab = t }

    // ------------------------------------------------------------ Ajustes
    var game by mutableStateOf(
        runCatching { Game.valueOf(prefs.getString("game", Game.MTG.name)!!) }.getOrDefault(Game.MTG)
    )
        private set

    var autoAdd by mutableStateOf(prefs.getBoolean("autoAdd", false))
        private set

    var scanBinder by mutableStateOf(prefs.getString("scanBinder", Binder.MAIN) ?: Binder.MAIN)
        private set

    fun selectGame(g: Game) { game = g; prefs.edit().putString("game", g.name).apply() }
    fun changeAutoAdd(v: Boolean) { autoAdd = v; prefs.edit().putBoolean("autoAdd", v).apply() }
    fun changeScanBinder(id: String) { scanBinder = id; prefs.edit().putString("scanBinder", id).apply() }

    // ------------------------------------------------------------ Datos
    val binders = mutableStateListOf<Binder>()
    val collection = mutableStateListOf<CollectionEntry>()
    val decks = mutableStateListOf<Deck>()

    /** Cartas añadidas desde el escáner en esta sesión. */
    val session = mutableStateListOf<CollectionEntry>()

    var refreshing by mutableStateOf<String?>(null)
        private set

    /** Ediciones ya descargadas, por juego (caché en memoria). */
    val setsCache = mutableMapOf<Game, List<SetInfo>>()
    val setCardsCache = mutableMapOf<String, List<Card>>()
    val search = SearchState()

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { load() }
            binders.clear(); binders.addAll(loaded.first)
            collection.clear(); collection.addAll(loaded.second)
            decks.clear(); decks.addAll(loaded.third)
            if (binders.none { it.id == Binder.MAIN }) binders.add(0, Binder(Binder.MAIN, "Colección general", 0))
        }
    }

    fun binderName(id: String) = binders.firstOrNull { it.id == id }?.name ?: "Colección general"

    // ------------------------------------------------------------ Colección

    fun add(card: Card, foil: Boolean, qty: Int = 1, binderId: String = Binder.MAIN, fromScan: Boolean = false) {
        val price = if (foil) (card.foilPrice ?: card.price) else card.price
        val entry = CollectionEntry(card, qty, foil, System.currentTimeMillis(), binderId, price)
        val idx = collection.indexOfFirst { it.id == entry.id }
        if (idx >= 0) {
            val old = collection[idx]
            collection[idx] = old.copy(quantity = old.quantity + qty, card = card)
        } else {
            collection.add(0, entry)
        }
        if (fromScan) session.add(0, entry)
        save()
    }

    fun changeQuantity(entry: CollectionEntry, delta: Int) {
        val idx = collection.indexOfFirst { it.id == entry.id }
        if (idx < 0) return
        val q = collection[idx].quantity + delta
        if (q <= 0) collection.removeAt(idx) else collection[idx] = collection[idx].copy(quantity = q)
        save()
    }

    fun remove(entry: CollectionEntry) {
        collection.removeAll { it.id == entry.id }
        save()
    }

    fun move(entry: CollectionEntry, toBinder: String) {
        if (entry.binderId == toBinder) return
        collection.removeAll { it.id == entry.id }
        val moved = entry.copy(binderId = toBinder)
        val idx = collection.indexOfFirst { it.id == moved.id }
        if (idx >= 0) collection[idx] = collection[idx].copy(quantity = collection[idx].quantity + moved.quantity)
        else collection.add(0, moved)
        save()
    }

    fun undoLastSession() {
        val last = session.firstOrNull() ?: return
        session.removeAt(0)
        changeQuantity(last, -last.quantity)
    }

    fun entriesOf(binderId: String?) =
        if (binderId == null) collection.toList() else collection.filter { it.binderId == binderId }

    fun ownedCount(card: Card) = collection.filter { it.card.key == card.key }.sumOf { it.quantity }

    // ------------------------------------------------------------ Carpetas

    fun addBinder(name: String): Binder {
        val b = Binder.new(name.ifBlank { "Carpeta" }, binders.size % BINDER_COLORS.size)
        binders.add(b); save(); return b
    }

    fun renameBinder(id: String, name: String) {
        val i = binders.indexOfFirst { it.id == id }
        if (i >= 0) { binders[i] = binders[i].copy(name = name); save() }
    }

    /** Borra la carpeta; sus cartas pasan a la colección general. */
    fun deleteBinder(id: String) {
        if (id == Binder.MAIN) return
        collection.filter { it.binderId == id }.forEach { move(it, Binder.MAIN) }
        binders.removeAll { it.id == id }
        if (scanBinder == id) changeScanBinder(Binder.MAIN)
        save()
    }

    // ------------------------------------------------------------ Mazos

    fun addDeck(name: String, game: Game, format: String): Deck {
        val d = Deck(UUID.randomUUID().toString(), name.ifBlank { "Mazo nuevo" }, game, format)
        decks.add(0, d); save(); return d
    }

    fun deck(id: String) = decks.firstOrNull { it.id == id }

    private fun updateDeck(id: String, f: (Deck) -> Deck) {
        val i = decks.indexOfFirst { it.id == id }
        if (i >= 0) { decks[i] = f(decks[i]); save() }
    }

    fun renameDeck(id: String, name: String) = updateDeck(id) { it.copy(name = name) }
    fun deleteDeck(id: String) { decks.removeAll { it.id == id }; save() }

    fun addToDeck(id: String, card: Card, qty: Int = 1, board: Board = Board.MAIN) = updateDeck(id) { d ->
        val dc = DeckCard(card, qty, board)
        val existing = d.cards.indexOfFirst { it.id == dc.id }
        val cards = d.cards.toMutableList()
        if (existing >= 0) cards[existing] = cards[existing].copy(quantity = cards[existing].quantity + qty)
        else cards.add(dc)
        d.copy(cards = cards)
    }

    fun changeDeckQuantity(id: String, dc: DeckCard, delta: Int) = updateDeck(id) { d ->
        d.copy(cards = d.cards.mapNotNull {
            if (it.id != dc.id) it else (it.quantity + delta).takeIf { q -> q > 0 }?.let { q -> it.copy(quantity = q) }
        })
    }

    fun moveDeckCard(id: String, dc: DeckCard, board: Board) = updateDeck(id) { d ->
        d.copy(cards = d.cards.map { if (it.id == dc.id) it.copy(board = board) else it })
    }

    fun deckAsText(d: Deck): String = buildString {
        for (b in Board.entries) {
            val list = d.cards.filter { it.board == b }
            if (list.isEmpty()) continue
            if (b != Board.MAIN) append("\n").append(b.label).append("\n")
            list.forEach { append(it.quantity).append(' ').append(it.card.oracleName.ifBlank { it.card.name }).append('\n') }
        }
    }

    // ------------------------------------------------------------ Precios

    /** Vuelve a pedir el precio de todas las cartas (colección y mazos). */
    fun refreshPrices() {
        if (refreshing != null) return
        viewModelScope.launch {
            val unique = (collection.map { it.card } + decks.flatMap { d -> d.cards.map { it.card } })
                .distinctBy { it.key }
            val fresh = mutableMapOf<String, Card>()
            unique.forEachIndexed { i, c ->
                refreshing = "Actualizando precios ${i + 1}/${unique.size}"
                CardApi.refresh(c)?.let { fresh[c.key] = it }
                delay(if (c.game == Game.MTG) 110 else 50)
            }
            for (i in collection.indices) fresh[collection[i].card.key]?.let { collection[i] = collection[i].copy(card = it) }
            for (i in decks.indices) {
                val d = decks[i]
                decks[i] = d.copy(cards = d.cards.map { dc -> fresh[dc.card.key]?.let { dc.copy(card = it) } ?: dc })
            }
            refreshing = null
            save()
        }
    }

    // ------------------------------------------------------------ Disco

    private fun load(): Triple<List<Binder>, List<CollectionEntry>, List<Deck>> = try {
        if (dataFile.exists()) {
            val o = JSONObject(dataFile.readText())
            fun <T> arr(k: String, f: (JSONObject) -> T): List<T> = o.optJSONArray(k)?.let { a ->
                (0 until a.length()).mapNotNull { runCatching { f(a.getJSONObject(it)) }.getOrNull() }
            } ?: emptyList()
            Triple(arr("binders") { Binder.fromJson(it) }, arr("collection") { CollectionEntry.fromJson(it) }, arr("decks") { Deck.fromJson(it) })
        } else if (file.exists()) {
            // Migración desde la versión 1
            val a = JSONArray(file.readText())
            val entries = (0 until a.length()).mapNotNull { runCatching { CollectionEntry.fromJson(a.getJSONObject(it)) }.getOrNull() }
            Triple(emptyList(), entries, emptyList())
        } else Triple(emptyList(), emptyList(), emptyList())
    } catch (e: Exception) {
        Triple(emptyList(), emptyList(), emptyList())
    }

    private fun save() {
        val b = binders.toList(); val c = collection.toList(); val d = decks.toList()
        viewModelScope.launch(Dispatchers.IO) {
            val o = JSONObject()
            o.put("binders", JSONArray().also { a -> b.forEach { a.put(it.toJson()) } })
            o.put("collection", JSONArray().also { a -> c.forEach { a.put(it.toJson()) } })
            o.put("decks", JSONArray().also { a -> d.forEach { a.put(it.toJson()) } })
            synchronized(this@AppViewModel) {
                val tmp = File(dataFile.parentFile, "data_v2.json.tmp")
                tmp.writeText(o.toString())
                tmp.renameTo(dataFile)
            }
        }
    }

    /** CSV con columnas parecidas a las de otros gestores de colección. */
    fun exportCsv(out: OutputStream) {
        val sb = StringBuilder()
        sb.append("Binder,Game,Name,Set code,Set name,Collector number,Rarity,Foil,Quantity,Price,Currency\n")
        for (e in collection) {
            val c = e.card
            sb.append(listOf(
                binderName(e.binderId), c.game.label, c.oracleName.ifBlank { c.name }, c.setCode, c.setName, c.number,
                c.rarity, if (e.foil) "foil" else "normal", e.quantity.toString(),
                e.unitPrice?.let { String.format(Locale.US, "%.2f", it) } ?: "", c.currency,
            ).joinToString(",") { csv(it) })
            sb.append('\n')
        }
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
    }

    private fun csv(s: String) =
        if (s.contains(',') || s.contains('"') || s.contains('\n')) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
