package com.tcgscanner.app

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Registro de eventos ligero (descargas, búsquedas, errores). Se escribe en segundo plano y se recorta solo. */
object AppLog {
    private var file: File? = null
    private val exec = Executors.newSingleThreadExecutor()
    private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
    private const val MAX = 300_000L
    private const val KEEP = 150_000

    fun init(ctx: Context) {
        file = File(ctx.noBackupFilesDir, "app_log.txt")
        i("app", "Inicio · build ${BuildConfig.VERSION_CODE} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}")
    }

    fun i(tag: String, msg: String) {
        val line = "${fmt.format(Date())} [$tag] $msg\n"
        exec.execute {
            try {
                val f = file ?: return@execute
                if (f.length() > MAX) {
                    val tail = f.readText().takeLast(KEEP)
                    f.writeText(tail.substringAfter('\n', tail))
                }
                f.appendText(line)
            } catch (_: Exception) {}
        }
    }

    fun text(): String = try { file?.takeIf { it.exists() }?.readText().orEmpty() } catch (e: Exception) { "" }

    fun clear() { exec.execute { try { file?.writeText("") } catch (_: Exception) {} } }
}
