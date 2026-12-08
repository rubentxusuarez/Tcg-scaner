package com.tcgscanner.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Copia automática en una carpeta pública fija: Documentos/TCGScanner.
 * Esa carpeta sobrevive a desinstalar la app, así que al reinstalar se carga sola.
 * Hace falta el permiso "Acceso a todos los archivos" (Android 11+), que se pide una vez.
 */
object AutoBackup {

    val dir: File
        get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "TCGScanner")
    private val file get() = File(dir, BACKUP_NAME)
    private val daily get() = File(dir, "copias_diarias")

    const val FOLDER_LABEL = "Documentos/TCGScanner"

    fun hasAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED

    /** En Android 11+ abre el ajuste "Acceso a todos los archivos" de la app. */
    fun openAccessSettings(context: Context) {
        val pkg = Uri.parse("package:" + context.packageName)
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg),
        )
        for (i in intents) {
            if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
    }

    fun exists() = runCatching { file.exists() && file.length() > 0 }.getOrDefault(false)

    /** Escribe la copia (y una copia diaria; guarda las de los últimos 7 días). */
    fun write(json: String): Boolean = try {
        dir.mkdirs()
        val tmp = File(dir, "$BACKUP_NAME.tmp")
        tmp.writeText(json)
        if (!tmp.renameTo(file)) { file.writeText(json); tmp.delete() }
        daily.mkdirs()
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        File(daily, "tcgscanner_$day.json").writeText(json)
        daily.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.name }?.drop(7)?.forEach { it.delete() }
        true
    } catch (e: Exception) {
        false
    }

    /** Lee la copia principal; si está dañada, la diaria más reciente. */
    fun read(): String? {
        val candidates = listOf(file) +
            (daily.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.name } ?: emptyList())
        for (f in candidates) {
            val text = runCatching { f.readText() }.getOrNull() ?: continue
            if (text.trimStart().startsWith("{") && text.contains("\"collection\"")) return text
        }
        return null
    }
}
