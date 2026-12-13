package com.tcgscanner.app

import android.content.Context
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Plan B para MTGJSON (mazos Commander) y Riftcodex (Riftbound): desde España sus servidores
 * (Cloudflare) se bloquean a menudo por el fútbol. Una tarea diaria del repositorio publica
 * una copia en GitHub (versión «datos», archivo mirror.json.gz = {url: cuerpo}) y, si el
 * servidor original no responde, se usa esa copia.
 */
object Mirror {
    private const val URL = "https://github.com/rubentxusuarez/Tcg-scaner/releases/download/datos/mirror.json.gz"
    private val HOSTS = listOf("://mtgjson.com/", "://api.riftcodex.com/")
    private const val MAX_AGE = 12 * 3600_000L

    private var file: File? = null
    private var map: Map<String, String>? = null

    /** Algo se ha sacado de la copia de GitHub (para avisarlo en «Base de cartas»). */
    @Volatile var used = false

    fun init(ctx: Context) { file = File(ctx.noBackupFilesDir, "mirror.json.gz") }

    fun handles(url: String) = HOSTS.any { url.contains(it) }

    /** Cuerpo de [url] según la copia de GitHub, o null si no está. */
    @Synchronized
    fun get(url: String): String? {
        val m = map ?: load()?.also { map = it } ?: return null
        return m[url]?.also { used = true }
    }

    private fun load(): Map<String, String>? {
        val f = file ?: return null
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > MAX_AGE) {
            try {
                val req = Request.Builder().url(URL).header("User-Agent", "TCGScanner/2.0 (Android)").build()
                CardApi.downloadClient.newCall(req).execute().use { r ->
                    if (r.isSuccessful) {
                        val tmp = File(f.parentFile, "mirror.tmp")
                        r.body?.byteStream()?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                        if (tmp.length() > 0) { f.delete(); tmp.renameTo(f) }
                        AppLog.i("copia", "Copia de GitHub descargada (${f.length() / 1024} KB)")
                    } else AppLog.i("copia", "Copia de GitHub no disponible (HTTP ${r.code})")
                }
            } catch (e: Exception) {
                AppLog.i("copia", "No se pudo bajar la copia de GitHub: ${e.javaClass.simpleName}")
            }
        }
        if (!f.exists()) return null
        return try {
            val text = GZIPInputStream(f.inputStream()).bufferedReader().use { it.readText() }
            val urls = JSONObject(text).optJSONObject("urls") ?: return null
            urls.keys().asSequence().associateWith { urls.optString(it) }
        } catch (e: Exception) {
            AppLog.i("copia", "Copia de GitHub dañada: ${e.message}")
            f.delete()
            null
        }
    }
}
