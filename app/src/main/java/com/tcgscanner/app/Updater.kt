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
 * Cada compilación se publica como "build-N" con TCGScanner.apk adjunto.
 */
object Updater {

    data class Update(val build: Int, val url: String, val notes: String, val sizeMb: Double)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    val currentBuild: Int get() = BuildConfig.VERSION_CODE

    /** Devuelve la actualización disponible, o null si ya está al día (o no se puede comprobar). */
    suspend fun check(): Update? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "TCGScanner")
                .build()
            val body = client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
                ?: return@withContext null
            val o = JSONObject(body)
            val build = o.optString("tag_name").substringAfter("build-").toIntOrNull() ?: return@withContext null
            if (build <= currentBuild) return@withContext null
            val assets = o.optJSONArray("assets") ?: return@withContext null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) {
                    return@withContext Update(
                        build, a.optString("browser_download_url"),
                        o.optString("body").lines().filter { it.startsWith("Commit:") }.joinToString("\n")
                            .removePrefix("Commit:").trim(),
                        a.optLong("size") / 1_048_576.0,
                    )
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    /** Descarga el APK a la caché, informando del progreso (0..1). */
    suspend fun download(context: Context, u: Update, progress: (Float) -> Unit): File? = withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "TCGScanner-${u.build}.apk")
            client.newCall(Request.Builder().url(u.url).header("User-Agent", "TCGScanner").build()).execute().use { r ->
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
