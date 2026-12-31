package com.tcgscanner.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Actualizaciones desde las Releases de GitHub del repositorio (tiene que ser público).
 * Cada compilación se publica como "build-N" con TCGLens.apk adjunto.
 */
object Updater {

    /** [changes]: novedades de cada build entre la instalada y la nueva (la más nueva primero). */
    data class Update(val build: Int, val url: String, val changes: List<Pair<Int, List<String>>>, val sizeMb: Double)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    val currentBuild: Int get() = BuildConfig.VERSION_CODE

    private fun get(url: String): String? = client.newCall(
        Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "TCGLens")
            .build()
    ).execute().use { if (it.isSuccessful) it.body?.string() else null }

    private fun buildOf(o: JSONObject) = o.optString("tag_name").substringAfter("build-").toIntOrNull()

    /** Líneas "- ..." de las notas de una release. */
    private fun notesOf(o: JSONObject) = o.optString("body").lines()
        .map { it.trim() }.filter { it.startsWith("- ") }.map { it.removePrefix("- ").trim() }

    /** Novedades de las builds en (desde, hasta], la más nueva primero. */
    private fun changesBetween(from: Int, to: Int): List<Pair<Int, List<String>>> {
        val arr = org.json.JSONArray(get("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases?per_page=40") ?: return emptyList())
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val b = buildOf(o) ?: return@mapNotNull null
            if (b in (from + 1)..to) b to notesOf(o) else null
        }.filter { it.second.isNotEmpty() }.sortedByDescending { it.first }
    }

    private val noRedirect by lazy { client.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    /**
     * Plan B sin la API de GitHub (que limita a 60 consultas por hora y por IP, y con datos móviles la IP
     * se comparte con mucha gente): la página «releases/latest» redirige a «…/tag/build-N».
     */
    private fun checkByRedirect(): Update? = runCatching {
        noRedirect.newCall(Request.Builder().url("https://github.com/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("User-Agent", "TCGLens").build()).execute().use { r ->
            val build = r.header("Location")?.substringAfterLast("/build-", "")?.toIntOrNull() ?: return@use null
            if (build <= currentBuild) null
            else Update(build, "https://github.com/${BuildConfig.UPDATE_REPO}/releases/download/build-$build/TCGLens.apk",
                listOf(build to emptyList()), 0.0)
        }
    }.getOrNull()

    /** Devuelve la actualización disponible, o null si ya está al día (o no se puede comprobar). */
    suspend fun check(): Update? = withContext(Dispatchers.IO) {
        checkByApi() ?: checkByRedirect()
    }

    private fun checkByApi(): Update? {
        return try {
            val o = JSONObject(get("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest") ?: return null)
            val build = buildOf(o) ?: return null
            if (build <= currentBuild) return null
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) {
                    val changes = runCatching { changesBetween(currentBuild, build) }.getOrDefault(emptyList())
                        .ifEmpty { listOf(build to notesOf(o)) }
                    return Update(build, a.optString("browser_download_url"), changes, a.optLong("size") / 1_048_576.0)
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    /** Novedades de las builds instaladas desde [since] hasta la actual (para "Qué hay de nuevo"). */
    suspend fun changesSince(since: Int): List<Pair<Int, List<String>>> = withContext(Dispatchers.IO) {
        runCatching { changesBetween(since, currentBuild) }.getOrDefault(emptyList())
    }

    /** Descarga el APK a la caché, informando del progreso (0..1). */
    suspend fun download(context: Context, u: Update, progress: (Float) -> Unit): File? = withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "TCGLens-${u.build}.apk")
            client.newCall(Request.Builder().url(u.url).header("User-Agent", "TCGLens").build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                val body = r.body ?: return@withContext null
                val total = body.contentLength().takeIf { it > 0 } ?: (u.sizeMb * 1_048_576).toLong()
                body.byteStream().use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        var read: Int
                        var done = 0L
                        while (input.read(buf).also { read = it } >= 0) {
                            output.write(buf, 0, read)
                            done += read
                            if (total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            out
        } catch (e: Exception) {
            null
        }
    }

    /** ¿Puede la app abrir el instalador? (Android pide permiso una vez para "instalar apps desconocidas"). */
    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
