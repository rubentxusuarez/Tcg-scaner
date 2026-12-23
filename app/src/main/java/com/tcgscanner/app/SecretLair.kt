package com.tcgscanner.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Drops de Secret Lair por separado. Scryfall junta todos en la edición SLD; la tarea diaria del
 * repositorio saca de MTGJSON qué cartas (números de coleccionista) trae cada drop y lo publica
 * en la versión «datos» (sld_drops.json.gz).
 */
object SecretLair {
    private const val URL = "https://github.com/rubentxusuarez/Tcg-scaner/releases/download/datos/sld_drops.json.gz"
    private const val MAX_AGE = 24 * 3600_000L
    val SETS = setOf("sld", "slc", "slu")

    data class Drop(val name: String, val date: String, val set: String, val numbers: Set<String>)

    var drops by mutableStateOf<List<Drop>?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    private var file: File? = null

    fun init(ctx: Context) {
        file = File(ctx.noBackupFilesDir, "sld_drops.json.gz")
    }

    fun isSecretLair(set: String) = set.lowercase() in SETS

    /** Nombre corto para mostrar: sin «Secret Lair Drop» delante. */
    fun short(name: String) = name.replace(Regex("^Secret Lair( Drop)?:?\\s*", RegexOption.IGNORE_CASE), "").ifBlank { name }

    /** Drop(s) al que pertenece una carta (por edición y número). */
    fun dropsOf(set: String, number: String): List<Drop> =
        drops.orEmpty().filter { it.set.equals(set, true) && number in it.numbers }

    suspend fun load(force: Boolean = false) = withContext(Dispatchers.IO) {
        if (loading) return@withContext
        loading = true
        try {
            val f = file ?: return@withContext
            if (drops == null && f.exists()) runCatching { drops = parse(f) }
            if (force || !f.exists() || System.currentTimeMillis() - f.lastModified() > MAX_AGE) {
                runCatching {
                    val req = Request.Builder().url(URL).header("User-Agent", "TCGScanner/2.0 (Android)").build()
                    CardApi.downloadClient.newCall(req).execute().use { r ->
                        if (r.isSuccessful) {
                            val tmp = File(f.parentFile, "sld_drops.tmp")
                            r.body?.byteStream()?.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                            val parsed = parse(tmp)
                            tmp.renameTo(f)
                            drops = parsed
                        } else AppLog.i("secretlair", "No se pudo bajar la lista de drops: HTTP ${r.code}")
                    }
                }.onFailure { AppLog.i("secretlair", "No se pudo bajar la lista de drops: ${it.message}") }
            }
        } finally {
            loading = false
        }
    }

    private fun parse(f: File): List<Drop> {
        val txt = GZIPInputStream(f.inputStream()).bufferedReader().use { it.readText() }
        val arr = JSONObject(txt).optJSONArray("drops") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val c = o.optJSONArray("c") ?: return@mapNotNull null
            Drop(o.optString("n"), o.optString("d"), o.optString("s", "sld"), (0 until c.length()).map { c.optString(it) }.toSet())
        }
    }
}
