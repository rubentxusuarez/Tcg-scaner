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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.OutputStream

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val file = File(app.filesDir, "collection.json")

    var game by mutableStateOf(
        runCatching { Game.valueOf(prefs.getString("game", Game.MTG.name)!!) }.getOrDefault(Game.MTG)
    )
        private set

    var autoAdd by mutableStateOf(prefs.getBoolean("autoAdd", false))
        private set

    var foilDefault by mutableStateOf(false)

    val collection = mutableStateListOf<CollectionEntry>()

    /** Cartas añadidas desde que se abrió la pantalla de escaneo. */
    val session = mutableStateListOf<CollectionEntry>()

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { load() }
            collection.clear()
            collection.addAll(loaded)
        }
    }

    fun selectGame(g: Game) {
        game = g
        prefs.edit().putString("game", g.name).apply()
    }

    fun changeAutoAdd(v: Boolean) {
        autoAdd = v
        prefs.edit().putBoolean("autoAdd", v).apply()
    }

    fun add(card: Card, foil: Boolean, qty: Int = 1) {
        val entry = CollectionEntry(card, qty, foil, System.currentTimeMillis())
        val idx = collection.indexOfFirst { it.id == entry.id }
        if (idx >= 0) {
            val old = collection[idx]
            collection[idx] = old.copy(quantity = old.quantity + qty, card = card)
        } else {
            collection.add(0, entry)
        }
        session.add(0, entry)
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

    fun undoLastSession() {
        val last = session.firstOrNull() ?: return
        session.removeAt(0)
        changeQuantity(last, -last.quantity)
    }

    private fun load(): List<CollectionEntry> = try {
        if (!file.exists()) emptyList() else {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull {
                runCatching { CollectionEntry.fromJson(arr.getJSONObject(it)) }.getOrNull()
            }
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun save() {
        val snapshot = collection.toList()
        viewModelScope.launch(Dispatchers.IO) {
            val arr = JSONArray()
            snapshot.forEach { arr.put(it.toJson()) }
            val tmp = File(file.parentFile, "collection.json.tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(file)
        }
    }

    /** CSV compatible con la mayoría de gestores (columnas estilo ManaBox). */
    fun exportCsv(out: OutputStream) {
        val sb = StringBuilder()
        sb.append("Game,Name,Set,Number,Rarity,Foil,Quantity,Price,Currency\n")
        for (e in collection) {
            val c = e.card
            sb.append(listOf(
                c.game.label, c.name, c.setName, c.number, c.rarity,
                if (e.foil) "foil" else "normal", e.quantity.toString(),
                e.unitPrice?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "",
                c.currency,
            ).joinToString(",") { csv(it) })
            sb.append('\n')
        }
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
    }

    private fun csv(s: String) =
        if (s.contains(',') || s.contains('"') || s.contains('\n')) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
