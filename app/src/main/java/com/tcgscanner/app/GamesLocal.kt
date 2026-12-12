package com.tcgscanner.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

/** Base local de One Piece, Lorcana y Riftbound: todas las cartas de todas las ediciones, en un fichero por juego. */
object GamesLocal {
    private lateinit var dir: File
    private val games = listOf(Game.ONE_PIECE, Game.LORCANA, Game.RIFTBOUND)

    var busy by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var count by mutableStateOf(0)
        private set

    @Volatile private var index: Map<String, List<Card>> = emptyMap()
    private lateinit var prefs: android.content.SharedPreferences

    fun init(ctx: Context) {
        dir = ctx.noBackupFilesDir
        prefs = ctx.getSharedPreferences("games_local", Context.MODE_PRIVATE)
        Thread { load() }.start()
    }

    private fun file(g: Game) = File(dir, "cards_${g.name}.json")

    private fun keyOf(c: Card): String = when (c.game) {
        Game.LORCANA -> "LORCANA|${c.setCode.lowercase()}|${c.number.lowercase()}"
        else -> "${c.game.name}|${c.number.lowercase()}"
    }

    private fun load() {
        try {
            val map = HashMap<String, MutableList<Card>>()
            for (g in games) {
                val f = file(g)
                if (!f.exists()) continue
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val c = Card.fromJson(arr.getJSONObject(i))
                    map.getOrPut(keyOf(c)) { mutableListOf() }.add(c)
                }
            }
            index = map
            count = map.values.sumOf { it.size }
        } catch (e: Exception) {
            index = emptyMap()
        }
    }

    val ready: Boolean get() = index.isNotEmpty()

    /** Lorcana: número + edición. One Piece y Riftbound: solo el código. */
    fun byCode(g: Game, code: String, set: String = ""): List<Card> {
        val k = if (g == Game.LORCANA) "LORCANA|${set.lowercase()}|${code.lowercase()}" else "${g.name}|${code.lowercase()}"
        return index[k].orEmpty()
    }

    suspend fun maybeUpdate() {
        val old = (System.currentTimeMillis() - prefs.getLong("savedAt", 0L)) > 3L * 24 * 3600 * 1000
        if (busy || (ready && !old)) return
        update()
    }

    suspend fun update() = withContext(Dispatchers.IO) {
        if (busy) return@withContext
        busy = true
        try {
            for (g in games) {
                status = "Descargando ${g.short}…"
                val sets = CardApi.sets(g)
                val all = JSONArray()
                sets.forEachIndexed { i, set ->
                    status = "Descargando ${g.short}… ${i + 1}/${sets.size}"
                    CardApi.rawSetCards(set).forEach { all.put(it.toJson()) }
                    Thread.sleep(120)
                }
                if (all.length() == 0) AppLog.i("juegos", "${g.short}: sin cartas (${sets.size} ediciones)")
                // Si falla un juego, se conserva lo que había
                if (all.length() > 0) {
                    val tmp = File(dir, "cards_${g.name}.tmp")
                    tmp.writeText(all.toString())
                    AppLog.i("juegos", "${g.short}: ${all.length()} cartas en ${sets.size} ediciones")
                    file(g).delete(); tmp.renameTo(file(g))
                }
            }
            load()
            prefs.edit().putLong("savedAt", System.currentTimeMillis()).apply()
            status = ""
        } catch (e: Exception) {
            status = "Error: ${e.message ?: e.javaClass.simpleName}"
            AppLog.i("juegos", status)
        } finally {
            busy = false
        }
    }
}
