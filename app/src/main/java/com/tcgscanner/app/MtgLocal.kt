package com.tcgscanner.app

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.util.JsonReader
import android.util.JsonToken
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile

/**
 * Base de cartas de Magic en el móvil (datos masivos de Scryfall "default_cards").
 * El escáner busca aquí y solo va a internet si no encuentra la carta.
 * Se guarda en dos ficheros: las cartas (una por línea, recortadas) y un índice.
 */
object MtgLocal {
    private lateinit var dir: File
    private lateinit var prefs: SharedPreferences
    private lateinit var appCtx: Context

    var busy by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var count by mutableStateOf(0)
        private set

    private class Entry(val off: Long, val len: Int, val released: String)
    private class Index(val byCode: HashMap<String, Entry>, val byName: HashMap<String, MutableList<Entry>>, val sets: Set<String>)

    /** Último escaneo: cuánto tardó y si salió de la base local. */
    var lastMs by mutableStateOf(-1L)
    var lastLocal by mutableStateOf(false)
    @Volatile var hit = false

    @Volatile private var index: Index? = null
    val ready: Boolean get() = index != null

    private val cardsFile get() = File(dir, "mtg_cards.jsonl")
    private val indexFile get() = File(dir, "mtg_index.tsv")

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        dir = ctx.noBackupFilesDir
        prefs = ctx.getSharedPreferences("mtg_local", Context.MODE_PRIVATE)
        Thread { load() }.start()
    }

    private fun load() {
        try {
            if (!cardsFile.exists() || !indexFile.exists()) return
            val code = HashMap<String, Entry>(120_000)
            val name = HashMap<String, MutableList<Entry>>(120_000)
            val sets = HashSet<String>()
            indexFile.bufferedReader().useLines { lines ->
                lines.forEach { l ->
                    val p = l.split('\t')
                    if (p.size < 6) return@forEach
                    val e = Entry(p[4].toLong(), p[5].toInt(), p[3])
                    code[p[0] + "|" + p[1]] = e
                    sets += p[0]
                    name.getOrPut(p[2]) { mutableListOf() }.add(e)
                }
            }
            index = Index(code, name, sets)
            count = code.size
        } catch (e: Exception) {
            index = null
        }
    }

    private fun read(e: Entry): Card? = try {
        RandomAccessFile(cardsFile, "r").use { f ->
            val b = ByteArray(e.len)
            f.seek(e.off)
            f.readFully(b)
            CardApi.mtgCardFrom(JSONObject(String(b, Charsets.UTF_8)))
        }
    } catch (ex: Exception) { null }

    fun byCode(set: String, number: String): Card? {
        val ix = index ?: return null
        val e = ix.byCode[set.lowercase() + "|" + number] ?: return null
        return read(e)?.also { hit = true }
    }

    /** Coincidencia exacta de nombre (inglés). La impresión más reciente. */
    fun byName(name: String): Card? {
        val ix = index ?: return null
        val list = ix.byName[name.trim().lowercase()] ?: return null
        return list.maxByOrNull { it.released }?.let { read(it) }?.also { hit = true }
    }

    // ------------------------------------------------------------ Descarga

    private fun unmetered(): Boolean {
        return try {
            val conn = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            conn.isActiveNetworkMetered.not()
        } catch (e: Exception) {
            true
        }
    }

    private var why = ""

    private fun remoteInfo(): Pair<String, String>? {
        why = ""
        for (u in listOf("https://api.scryfall.com/bulk-data", "https://api.scryfall.com/bulk-data/default-cards")) {
            try {
                val req = Request.Builder().url(u).header("User-Agent", "TCGScanner/2.0 (Android)")
                    .header("Accept", "application/json;q=0.9,*/*;q=0.8").build()
                CardApi.downloadClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) { why += "HTTP ${resp.code} "; return@use }
                    val root = JSONObject(body)
                    val items = root.optJSONArray("data")
                    val o = if (items == null) root else (0 until items.length()).mapNotNull { items.optJSONObject(it) }
                        .firstOrNull { it.optString("type") == "default_cards" }
                    val link = o?.optString("download_uri").orEmpty()
                    if (link.startsWith("http")) return link to o!!.optString("updated_at")
                    why += "sin enlace: " + body.take(80).replace("\n", " ") + " "
                }
            } catch (e: Exception) {
                why += (e.message ?: e.javaClass.simpleName).take(60) + " "
            }
        }
        return null
    }

    /** Descarga automática: solo con Wi-Fi/datos sin límite, sin base, base vieja o edición nueva. */
    suspend fun maybeUpdate(knownSets: Set<String>) {
        if (busy || !unmetered()) return
        val old = (System.currentTimeMillis() - prefs.getLong("savedAt", 0L)) > 7L * 24 * 3600 * 1000
        val ignored = prefs.getStringSet("ignored", emptySet()) ?: emptySet()
        val missing = index?.let { ix -> knownSets.any { it.lowercase() !in ix.sets && it.lowercase() !in ignored } } ?: true
        if (ready && !old && !missing) return
        update(force = false, knownSets = knownSets)
    }

    /** force = desde el botón: descarga aunque Scryfall no tenga datos nuevos. */
    suspend fun update(force: Boolean, knownSets: Set<String> = emptySet()) = withContext(Dispatchers.IO) {
        if (busy) return@withContext
        busy = true
        status = "Buscando datos nuevos…"
        AppLog.i("mtg", "Actualización de la base (forzada=$force)")
        try {
            val (url, updated) = remoteInfo() ?: run { status = "Sin conexión con Scryfall: " + why.trim(); AppLog.i("mtg", status); return@withContext }
            if (!force && ready && updated == prefs.getString("updatedAt", "")) {
                prefs.edit().putLong("savedAt", System.currentTimeMillis()).apply()
                status = ""
                return@withContext
            }
            if (ready && force && updated == prefs.getString("updatedAt", "")) {
                status = "Ya estaba al día"
                return@withContext
            }
            AppLog.i("mtg", "Descargando $url")
            download(url)
            AppLog.i("mtg", "Base guardada: $count cartas")
            index?.let { ix ->
                if (knownSets.isNotEmpty())   // ediciones que Scryfall lista pero no trae cartas de papel (digitales...)
                    prefs.edit().putStringSet("ignored", knownSets.map { it.lowercase() }.filter { it !in ix.sets }.toSet()).apply()
            }
            prefs.edit().putString("updatedAt", updated).putLong("savedAt", System.currentTimeMillis()).apply()
            status = ""
        } catch (e: Exception) {
            status = "Error al descargar: ${e.message ?: e.javaClass.simpleName}"
            AppLog.i("mtg", status)
        } finally {
            busy = false
        }
    }

    private fun download(url: String) {
        val tmpCards = File(dir, "mtg_cards.tmp")
        val tmpIdx = File(dir, "mtg_index.tmp")
        val req = Request.Builder().url(url).header("User-Agent", "TCGScanner/2.0 (Android)").build()
        var n = 0
        CardApi.downloadClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
            val reader = JsonReader(InputStreamReader(resp.body!!.byteStream(), Charsets.UTF_8))
            tmpCards.outputStream().buffered(1 shl 16).use { out ->
                tmpIdx.bufferedWriter().use { idx ->
                    var off = 0L
                    reader.beginArray()
                    while (reader.hasNext()) {
                        val o = readCard(reader, KEEP, true)
                        if (o.optBoolean("digital") || o.optString("layout") == "art_series" || !o.has("collector_number")) continue
                        val bytes = (o.toString() + "\n").toByteArray(Charsets.UTF_8)
                        out.write(bytes)
                        val set = o.optString("set").lowercase()
                        val full = o.optString("name").lowercase()
                        idx.write("$set\t${o.optString("collector_number")}\t$full\t${o.optString("released_at")}\t$off\t${bytes.size - 1}\n")
                        // Cartas de dos caras: también se encuentran por la cara frontal
                        if (" // " in full) idx.write("$set\t${o.optString("collector_number")}\t${full.substringBefore(" // ")}\t${o.optString("released_at")}\t$off\t${bytes.size - 1}\n")
                        off += bytes.size
                        n++
                        if (n % 2000 == 0) { status = "Descargando base de cartas… $n"; if (n % 20000 == 0) AppLog.i("mtg", "…$n cartas") }
                    }
                    reader.endArray()
                }
            }
        }
        if (n < 1000) throw RuntimeException("datos incompletos")
        status = "Guardando…"
        cardsFile.delete(); indexFile.delete()
        if (!tmpCards.renameTo(cardsFile) || !tmpIdx.renameTo(indexFile)) throw RuntimeException("no se pudo guardar")
        load()
    }

    private val KEEP = setOf(
        "id", "name", "printed_name", "set", "set_name", "collector_number", "rarity", "scryfall_uri",
        "type_line", "printed_type_line", "mana_cost", "oracle_text", "printed_text", "flavor_text",
        "power", "toughness", "loyalty", "colors", "color_identity", "artist", "cmc", "cardmarket_id",
        "released_at", "digital", "layout", "lang", "prices",
    )
    private val FACE_KEEP = setOf(
        "name", "printed_name", "mana_cost", "type_line", "printed_type_line", "oracle_text", "printed_text",
        "flavor_text", "power", "toughness", "loyalty", "colors", "artist",
    )

    private fun readCard(r: JsonReader, keep: Set<String>, top: Boolean): JSONObject {
        val o = JSONObject()
        r.beginObject()
        while (r.hasNext()) {
            val k = r.nextName()
            when {
                k in keep -> readAny(r)?.let { o.put(k, it) }
                k == "image_uris" -> o.put(k, readImages(r))
                top && k == "card_faces" -> {
                    val arr = JSONArray()
                    r.beginArray()
                    while (r.hasNext()) arr.put(readCard(r, FACE_KEEP, false))
                    r.endArray()
                    o.put(k, arr)
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        return o
    }

    private fun readImages(r: JsonReader): JSONObject {
        val o = JSONObject()
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return o }
        r.beginObject()
        while (r.hasNext()) {
            val k = r.nextName()
            if ((k == "normal" || k == "art_crop") && r.peek() == JsonToken.STRING) o.put(k, r.nextString()) else r.skipValue()
        }
        r.endObject()
        return o
    }

    private fun readAny(r: JsonReader): Any? = when (r.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            val o = JSONObject()
            r.beginObject()
            while (r.hasNext()) { val k = r.nextName(); readAny(r)?.let { o.put(k, it) } }
            r.endObject(); o
        }
        JsonToken.BEGIN_ARRAY -> {
            val a = JSONArray()
            r.beginArray()
            while (r.hasNext()) a.put(readAny(r) ?: JSONObject.NULL)
            r.endArray(); a
        }
        JsonToken.STRING -> r.nextString()
        JsonToken.NUMBER -> { val s = r.nextString(); if ('.' in s || 'e' in s || 'E' in s) s.toDouble() else s.toLong() }
        JsonToken.BOOLEAN -> r.nextBoolean()
        else -> { r.skipValue(); null }
    }
}
