package com.tcgscanner.app

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Personalización: fondo de cada pestaña principal (imagen de la galería) y tipo de letra. */
object Look {
    private var prefs: android.content.SharedPreferences? = null
    private var dir: File? = null

    /** Pestañas que admiten fondo (Escanear usa la cámara). */
    val TABS = listOf(Tab.HOME, Tab.SEARCH, Tab.COLLECTION, Tab.DECKS)

    /** Letras incluidas en la app (Google Fonts, licencia OFL): se ven igual en cualquier móvil. */
    val FONTS: List<Triple<String, String, FontFamily>> = listOf(
        Triple("default", "Predeterminada", FontFamily.Default),
        Triple("serif", "Serif", FontFamily.Serif),
        Triple("mono", "Monoespaciada", FontFamily.Monospace),
        Triple("cursive", "Cursiva", FontFamily(Font(R.font.dancing_script))),
        Triple("caveat", "A mano", FontFamily(Font(R.font.caveat))),
        Triple("cinzel", "Fantasía", FontFamily(Font(R.font.cinzel))),
        Triple("lobster", "Lobster", FontFamily(Font(R.font.lobster))),
        Triple("bangers", "Cómic", FontFamily(Font(R.font.bangers))),
        Triple("comic", "Infantil", FontFamily(Font(R.font.comic_neue))),
    )

    val bg = mutableStateMapOf<String, String>()
    var dim by mutableFloatStateOf(0.6f)
    var fontKey by mutableStateOf("default")
    /** Fondo de la pestaña que se está viendo (lo fija App()). */
    var active by mutableStateOf<String?>(null)

    fun init(ctx: Context) {
        val p = ctx.getSharedPreferences("look", Context.MODE_PRIVATE)
        prefs = p
        dir = ctx.noBackupFilesDir
        dim = p.getFloat("dim", 0.6f)
        fontKey = (p.getString("font", "default") ?: "default").let { k -> if (k == "sans") "default" else k }
        for (t in TABS) p.getString("bg_${t.name}", null)?.takeIf { File(it).exists() }?.let { bg[t.name] = it }
    }

    val family: FontFamily get() = FONTS.firstOrNull { it.first == fontKey }?.third ?: FontFamily.Default

    fun typography(): Typography {
        val t = Typography()
        val f = family
        fun TextStyle.w() = copy(fontFamily = f)
        return t.copy(
            displayLarge = t.displayLarge.w(), displayMedium = t.displayMedium.w(), displaySmall = t.displaySmall.w(),
            headlineLarge = t.headlineLarge.w(), headlineMedium = t.headlineMedium.w(), headlineSmall = t.headlineSmall.w(),
            titleLarge = t.titleLarge.w(), titleMedium = t.titleMedium.w(), titleSmall = t.titleSmall.w(),
            bodyLarge = t.bodyLarge.w(), bodyMedium = t.bodyMedium.w(), bodySmall = t.bodySmall.w(),
            labelLarge = t.labelLarge.w(), labelMedium = t.labelMedium.w(), labelSmall = t.labelSmall.w(),
        )
    }

    fun setFont(key: String) { fontKey = key; prefs?.edit()?.putString("font", key)?.apply() }
    fun changeDim(v: Float) { dim = v; prefs?.edit()?.putFloat("dim", v)?.apply() }

    /** Copia la imagen elegida al almacenamiento de la app (la galería puede borrarla o moverla). */
    fun setBg(ctx: Context, tab: Tab, uri: Uri): Boolean {
        try {
            val d = dir ?: return false
            val out = File(d, "fondo_${tab.name}_${System.currentTimeMillis()}.jpg")
            val input = ctx.contentResolver.openInputStream(uri) ?: return false
            input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            bg.remove(tab.name)?.let { File(it).delete() }
            bg[tab.name] = out.absolutePath
            prefs?.edit()?.putString("bg_${tab.name}", out.absolutePath)?.apply()
            return true
        } catch (_: Exception) {
            return false
        }
    }

    fun clearBg(tab: Tab) {
        bg.remove(tab.name)?.let { File(it).delete() }
        prefs?.edit()?.remove("bg_${tab.name}")?.apply()
    }
}

/** Color de las barras superiores: transparente cuando hay una imagen de fondo. */
val BgTop: Color get() = if (Look.active != null) Color.Transparent else Bg

/** Imagen de fondo de la pestaña actual con su capa oscura (se pinta detrás de las pantallas). */
@Composable
fun LookBackground() {
    val path = Look.active ?: return
    Box(Modifier.fillMaxSize()) {
        AsyncImage(File(path), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = Look.dim)))
    }
}

private fun Modifier.fillMaxSize(): Modifier = this.then(Modifier.fillMaxWidth().height(java.lang.Integer.MAX_VALUE.dp.coerceAtMost(4000.dp)))

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LookDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pickFor by remember { mutableStateOf<Tab?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val t = pickFor
        if (uri != null && t != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { Look.setBg(ctx, t, uri) }
            error = if (ok) null else "No se ha podido usar esa imagen"
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Personalizar") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Tipo de letra", fontWeight = FontWeight.Bold, color = Accent.color)
                Pad(4)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Look.FONTS.forEach { (key, label, fam) ->
                        FilterChip(
                            selected = Look.fontKey == key, onClick = { Look.setFont(key) },
                            label = { Text(label, fontFamily = fam, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Accent.color, selectedLabelColor = Color.Black),
                        )
                    }
                }
                Pad(14)
                Text("Fondo de cada pestaña", fontWeight = FontWeight.Bold, color = Accent.color)
                Text("Elige una imagen de tu galería. Escanear usa la cámara y no lleva fondo.", style = MaterialTheme.typography.bodySmall, color = Muted)
                Pad(6)
                Look.TABS.forEach { t ->
                    val path = Look.bg[t.name]
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(width = 44.dp, height = 64.dp).clip(RoundedCornerShape(6.dp)).background(Panel2),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (path != null) AsyncImage(File(path), null, contentScale = ContentScale.Crop, modifier = Modifier.size(width = 44.dp, height = 64.dp))
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(t.label, fontWeight = FontWeight.SemiBold)
                            Text(if (path != null) "Imagen elegida" else "Sin imagen", color = Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { pickFor = t; picker.launch("image/*") }) { Text(if (path != null) "Cambiar" else "Elegir") }
                        TextButton(enabled = path != null, onClick = { Look.clearBg(t) }) { Text("Quitar") }
                    }
                }
                error?.let { Text(it, color = Down, style = MaterialTheme.typography.bodySmall) }
                Pad(10)
                Text("Oscurecer el fondo: ${(Look.dim * 100).toInt()} %", color = Muted, style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = Look.dim, onValueChange = { Look.changeDim(it) }, valueRange = 0f..0.9f,
                    colors = SliderDefaults.colors(thumbColor = Accent.color, activeTrackColor = Accent.color),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } },
    )
}
