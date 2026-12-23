package com.tcgscanner.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

/** Base local de One Piece, Lorcana y Riftbound: un fichero por edición, para descargar solo lo que falta. */
object GamesLocal {
    private lateinit var dir: File
    private lateinit var prefs: android.content.SharedPreferences
    val games = listOf(Game.ONE_PIECE, Game.LORCANA, Game.RIFTBOUND)

    var busy by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var count by mutableStateOf(0)
        private set

    /** Juegos cuyo servidor no respondió en la última descarga. */
    val unreachable = androidx.compose.runtime.mutableStateListOf<Game>()

    /** Por juego: cartas guardadas y ediciones guardadas. */
    var summary by mutableStateOf<Map<Game, Pair<Int, Int>>>(emptyMap())
        private set

    @Volatile private var index: Map<String, List<Card>> = emptyMap()

    fun init(ctx: Context) {
        dir = File(ctx.noBackupFilesDir, "games").also { it.mkdirs() }
        prefs = ctx.getSharedPreferences("games_local", Context.MODE_PRIVATE)
        // Formato antiguo (un fichero por juego): se vuelve a bajar por ediciones
        ctx.noBackupFilesDir.listFiles { f -> f.name.startsWith("cards_") && f.name.endsWith(".json") }?.forEach { it.delete() }
        Thread { load() }.start()
    }

    private fun file(g: Game, code: String) = File(dir, "${g.name}__${code.replace(':', '_').replace('/', '_')}.json")

    private fun keyOf(c: Card): String = when (c.game) {
        Game.LORCANA -> "LORCANA|${c.setCode.lowercase()}|${c.number.lowercase()}"
        else -> "${c.game.name}|${c.number.lowercase()}"
    }

    fun totalSets(g: Game): Int = prefs.getInt("total_${g.name}", 0)
    val savedAt: Long get() = prefs.getLong("savedAt", 0L)

    private fun load() {
        try {
            val map = HashMap<String, MutableList<Card>>()
            val cards = HashMap<Game, Int>()
            val sets = HashMap<Game, Int>()
            dir.listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
                val g = games.firstOrNull { f.name.startsWith(it.name + "__") } ?: return@forEach
                val arr = JSONArray(f.readText())
                sets[g] = (sets[g] ?: 0) + 1
                for (i in 0 until arr.length()) {
                    val c = Card.fromJson(arr.getJSONObject(i))
                    map.getOrPut(keyOf(c)) { mutableListOf() }.add(c)
                    cards[g] = (cards[g] ?: 0) + 1
                }
            }
            index = map
            count = map.values.sumOf { it.size }
            summary = games.associateWith { (cards[it] ?: 0) to (sets[it] ?: 0) }
        } catch (e: Exception) {
            index = emptyMap()
            AppLog.i("juegos", "Error al cargar la base: ${e.message}")
        }
    }

    val ready: Boolean get() = index.isNotEmpty()

    /** Lorcana: número + edición. One Piece y Riftbound: solo el código. */
    fun byCode(g: Game, code: String, set: String = ""): List<Card> {
        val k = if (g == Game.LORCANA) "LORCANA|${set.lowercase()}|${code.lowercase()}" else "${g.name}|${code.lowercase()}"
        return index[k].orEmpty()
    }

    /** Ediciones que todavía no están guardadas, por juego (solo mira las listas, no descarga cartas). */
    suspend fun pending(): Map<Game, Int> = withContext(Dispatchers.IO) {
        val out = LinkedHashMap<Game, Int>()
        for (g in games) {
            val sets = CardApi.sets(g)
            if (sets.isEmpty()) continue
            prefs.edit().putInt("total_${g.name}", sets.size).apply()
            val n = sets.count { !file(g, it.code).exists() }
            if (n > 0) out[g] = n
        }
        out
    }

    /** Baja solo las ediciones que faltan, y vuelve a bajar las dos más nuevas de cada juego (se completan con el tiempo). */
    suspend fun update() = withContext(Dispatchers.IO) {
        if (busy) return@withContext
        busy = true
        try {
            var downloaded = 0
            for (g in games) {
                status = "${g.label}: buscando ediciones…"
                val sets = CardApi.sets(g)
                if (sets.isEmpty()) {
                    AppLog.i("juegos", "${g.short}: no se pudo leer la lista de ediciones")
                    if (g !in unreachable) unreachable += g
                    continue
                }
                unreachable -= g
                prefs.edit().putInt("total_${g.name}", sets.size).apply()
                sets.forEachIndexed { i, set ->
                    val f = file(g, set.code)
                    if (f.exists() && i >= 2) return@forEachIndexed
                    status = "${g.label}: edición ${i + 1}/${sets.size}"
                    val cards = CardApi.rawSetCards(set)
                    if (cards.isNotEmpty()) {
                        val arr = JSONArray()
                        cards.forEach { arr.put(it.toJson()) }
                        val tmp = File(dir, "tmp.json")
                        tmp.writeText(arr.toString())
                        f.delete(); tmp.renameTo(f)
                        downloaded += cards.size
                    } else {
                        // La API no da cartas de esta edición: se apunta en el registro y se guarda vacía para que no
                        // quede siempre como «falta» (se vuelve a intentar al actualizar si es de las dos más nuevas)
                        AppLog.i("juegos", "${g.short}: ${set.name} (${set.code}) sin cartas en la API")
                        if (!f.exists()) f.writeText("[]")
                    }
                    Thread.sleep(120)
                }
                load()
            }
            prefs.edit().putLong("savedAt", System.currentTimeMillis()).apply()
            AppLog.i("juegos", "Actualización terminada: $downloaded cartas descargadas/revisadas, base total $count")
            status = ""
        } catch (e: Exception) {
            status = "Error: ${e.message ?: e.javaClass.simpleName}"
            AppLog.i("juegos", status)
        } finally {
            busy = false
        }
    }
}
