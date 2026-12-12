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
                    var link = o?.optString("download_uri").orEmpty()
                    if (!link.startsWith("http") && o != null) {
                        // Por si Scryfall cambia el nombre del campo: cualquier texto que sea un enlace al fichero
                        val ks = o.keys().asSequence().toList()
                        link = ks.map { o.optString(it) }.firstOrNull { it.startsWith("http") && it.contains(".json") }.orEmpty()
                        if (link.isBlank()) why += "campos: ${ks.joinToString(",")} · " +
                            ks.joinToString(" ") { k -> k + "=" + o.optString(k).take(40) } + " "
                    }
                    if (link.startsWith("http")) return link to o!!.optString("updated_at")
                    if (o == null) why += "sin default_cards en la lista "
                }
            } catch (e: Exception) {
                why += (e.message ?: e.javaClass.simpleName).take(60) + " "
            }
        }
        return null
    }

    private fun ignoredSets(): Set<String> = prefs.getStringSet("ignored", emptySet()) ?: emptySet()

    /** Ediciones que Scryfall lista y la base local todavía no tiene. */
    fun missingSets(knownSets: Set<String>): List<String> {
        val ix = index ?: return emptyList()
        val ign = ignoredSets()
        return knownSets.map { it.lowercase() }.filter { it !in ix.sets && it !in ign }
    }

    val savedAt: Long get() = prefs.getLong("savedAt", 0L)
    val setCount: Int get() = index?.sets?.size ?: 0

    fun onWifi(): Boolean = unmetered()

    /** Qué falta de Magic: null = nada; -1 = la base entera; n = ediciones nuevas. */
    fun pending(knownSets: Set<String>): Int? {
        if (!ready) return -1
        val n = missingSets(knownSets).size
        return n.takeIf { it > 0 }
    }

    /**
     * Completa lo que falta: sin base → todo; con base → solo las ediciones nuevas (o todo otra vez si faltan muchas,
     * o si tiene más de 7 días y es automático, para refrescar precios).
     */
    suspend fun sync(knownSets: Set<String>, manual: Boolean) {
        if (busy) return
        if (!ready) { update(force = true, knownSets = knownSets); return }
        val miss = missingSets(knownSets)
        val old = (System.currentTimeMillis() - savedAt) > 7L * 24 * 3600 * 1000
        when {
            miss.isNotEmpty() && miss.size <= 30 -> addMissing(miss)
            miss.isNotEmpty() || (!manual && old) -> update(force = false, knownSets = knownSets)
            manual -> status = "Magic: nada nuevo que descargar"
        }
    }

    private suspend fun addMissing(codes: List<String>) = withContext(Dispatchers.IO) {
        if (busy) return@withContext
        busy = true
        AppLog.i("mtg", "Completando ${codes.size} ediciones: ${codes.joinToString(",")}")
        try {
            var added = 0
            val noCards = mutableSetOf<String>()
            var off = cardsFile.length()
            java.io.FileOutputStream(cardsFile, true).buffered().use { out ->
                java.io.FileWriter(indexFile, true).buffered().use { idx ->
                    codes.forEachIndexed { i, code ->
                        status = "Magic: edición nueva ${code.uppercase()} (${i + 1}/${codes.size})"
                        var url: String? = "https://api.scryfall.com/cards/search?q=${java.net.URLEncoder.encode("e:$code", "UTF-8")}&unique=prints&order=set"
                        var got = 0
                        while (url != null) {
                            val body = CardApi.httpGet(url!!)
                            if (body == null) { url = null; continue }
                            val root = JSONObject(body)
                            val data = root.optJSONArray("data")
                            for (k in 0 until (data?.length() ?: 0)) {
                                val o = trim(data!!.getJSONObject(k), KEEP, true)
                                if (o.optBoolean("digital") || o.optString("layout") == "art_series" || !o.has("collector_number")) continue
                                off += emit(out, idx, off, o); got++
                            }
                            url = if (root.optBoolean("has_more")) root.optString("next_page").takeIf { it.startsWith("http") } else null
                            if (url != null) Thread.sleep(110)
                        }
                        if (got == 0) noCards += code else added += got
                        Thread.sleep(110)
                    }
                }
            }
            if (noCards.isNotEmpty())
                prefs.edit().putStringSet("ignored", ignoredSets() + noCards).apply()
            load()
            prefs.edit().putLong("savedAt", System.currentTimeMillis()).apply()
            AppLog.i("mtg", "Añadidas $added cartas (${noCards.size} ediciones sin cartas de papel)")
            status = if (added > 0) "Magic: añadidas $added cartas" else "Magic: nada nuevo que descargar"
        } catch (e: Exception) {
            status = "Error al completar Magic: ${e.message ?: e.javaClass.simpleName}"
            AppLog.i("mtg", status)
        } finally {
            busy = false
        }
    }

    private fun emit(out: java.io.OutputStream, idx: java.io.Writer, off: Long, o: JSONObject): Int {
        val bytes = (o.toString() + "\n").toByteArray(Charsets.UTF_8)
        out.write(bytes)
        val set = o.optString("set").lowercase()
        val full = o.optString("name").lowercase()
        val num = o.optString("collector_number")
        val rel = o.optString("released_at")
        idx.write("$set\t$num\t$full\t$rel\t$off\t${bytes.size - 1}\n")
        // Cartas de dos caras: también se encuentran por la cara frontal
        if (" // " in full) idx.write("$set\t$num\t${full.substringBefore(" // ")}\t$rel\t$off\t${bytes.size - 1}\n")
        return bytes.size
    }

    private fun trimImages(o: JSONObject): JSONObject? {
        val im = o.optJSONObject("image_uris") ?: return null
        val r = JSONObject()
        for (k in listOf("normal", "art_crop")) im.optString(k).takeIf { it.isNotBlank() }?.let { r.put(k, it) }
        return r
    }

    private fun trim(o: JSONObject, keep: Set<String>, top: Boolean): JSONObject {
        val r = JSONObject()
        for (k in keep) if (o.has(k) && !o.isNull(k)) r.put(k, o.get(k))
        trimImages(o)?.let { r.put("image_uris", it) }
        if (top) o.optJSONArray("card_faces")?.let { fa ->
            val arr = JSONArray()
            for (i in 0 until fa.length()) arr.put(trim(fa.getJSONObject(i), FACE_KEEP, false))
            r.put("card_faces", arr)
        }
        return r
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
            // Scryfall ahora sirve un .jsonl.gz (una carta por línea, comprimido); antes era un array JSON
            var raw = java.io.BufferedInputStream(resp.body!!.byteStream(), 1 shl 16)
            raw.mark(4)
            val b0 = raw.read(); val b1 = raw.read()
            raw.reset()
            if (b0 == 0x1f && b1 == 0x8b) raw = java.io.BufferedInputStream(java.util.zip.GZIPInputStream(raw, 1 shl 16), 1 shl 16)
            raw.mark(8)
            var first = raw.read()
            while (first == ' '.code || first == '\n'.code || first == '\r'.code || first == '\t'.code) first = raw.read()
            raw.reset()
            val reader = JsonReader(InputStreamReader(raw, Charsets.UTF_8))
            reader.isLenient = true
            val arrayMode = first == '['.code
            tmpCards.outputStream().buffered(1 shl 16).use { out ->
                tmpIdx.bufferedWriter().use { idx ->
                    var off = 0L
                    if (arrayMode) reader.beginArray()
                    while (if (arrayMode) reader.hasNext() else reader.peek() != JsonToken.END_DOCUMENT) {
                        val o = readCard(reader, KEEP, true)
                        if (o.optBoolean("digital") || o.optString("layout") == "art_series" || !o.has("collector_number")) continue
                        off += emit(out, idx, off, o)
                        n++
                        if (n % 2000 == 0) { status = "Descargando base de cartas… $n"; if (n % 20000 == 0) AppLog.i("mtg", "…$n cartas") }
                    }
                    if (arrayMode) reader.endArray()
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
