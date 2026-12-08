package com.tcgscanner.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File

/** Compartir y recibir archivos CSV (WhatsApp, Telegram, correo...). */
object Share {

    /** Envía [csv] como archivo "[name].csv" con el menú de compartir de Android. */
    fun csv(context: Context, name: String, csv: String, text: String) {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val safe = name.replace(Regex("""[^\p{L}\p{N}_ -]+"""), "_").trim().ifBlank { "cartas" }
        val f = File(dir, "$safe.csv")
        f.writeText(csv)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, "Compartir «$name»").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Si la app se ha abierto con un CSV, devuelve (nombre, contenido). */
    fun readIncoming(context: Context, intent: Intent?): Pair<String, String>? {
        if (intent == null) return null
        val uri: Uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        } ?: return null
        val text = runCatching { context.contentResolver.openInputStream(uri)?.use { it.reader().readText() } }.getOrNull()
            ?: return null
        if (!text.lowercase().contains("cardmarketid") && !text.lowercase().contains("quantity")) return null
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "Cartas recibidas"
        return name.substringAfterLast('/').removeSuffix(".csv").removeSuffix(".CSV") to text
    }
}
