package com.tcgscanner.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import android.app.Application
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.compose.AsyncImage
import coil.decode.SvgDecoder

/** Application: cargador de imágenes con soporte SVG (iconos de edición de Scryfall). */
class TcgApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        // El registro de errores se instala lo primero, para apuntar también los fallos al arrancar
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous !is CrashLog) Thread.setDefaultUncaughtExceptionHandler(CrashLog(this, previous))
        fun safe(name: String, block: () -> Unit) = runCatching(block).onFailure {
            AppLog.i("app", "Fallo al iniciar $name: ${it.javaClass.simpleName}: ${it.message}")
        }
        safe("registro") { AppLog.init(this) }
        // Modo seguro: si el arranque anterior no llegó a terminar (la app se cerró al abrir),
        // se vuelve a la letra normal, sin fondos ni abanico de cartas, para que pueda abrir.
        // Si falla dos veces seguidas, también se empieza la partida del contador de nuevo.
        val boot = getSharedPreferences("boot", MODE_PRIVATE)
        // Solo cuenta como arranque fallido si la app se CAYÓ al abrir (no si se cerró antes de 8 s, que es normal:
        // abrir y salir enseguida, instalar una actualización…). Antes eso borraba el abanico de cartas y los fondos.
        val crashedOnBoot = boot.getBoolean("starting", false) && boot.getBoolean("crashed", false)
        val fails = if (crashedOnBoot) boot.getInt("fails", 0) + 1 else 0
        if (crashedOnBoot) {
            AppLog.i("app", "El arranque anterior falló ($fails): modo seguro (letra y fondos por defecto)")
            getSharedPreferences("look", MODE_PRIVATE).edit().clear().commit()
            getSharedPreferences("settings", MODE_PRIVATE).edit().remove("splash_cards").commit()
            if (fails >= 2) getSharedPreferences("life", MODE_PRIVATE).edit().clear().commit()
        }
        boot.edit().putBoolean("starting", true).putBoolean("crashed", false).putInt("fails", fails).commit()
        safe("Cardmarket") { Cardmarket.init(this) }
        safe("base de Magic") { MtgLocal.init(this) }
        safe("base de juegos") { GamesLocal.init(this) }
        safe("personalizar") { Look.init(this) }
        safe("partida") { LifeStore.init(this) }
        safe("secret lair") { SecretLair.init(this) }
        safe("historial de subidas") { CtUploadHistory.init(this) }
        safe("mazos precon") { PreconDecks.init(this) }
        safe("copia de GitHub") { Mirror.init(this) }
    }

    /**
     * Varios servidores de imágenes (Cloudflare) rechazan las peticiones que se identifican como
     * "okhttp": se piden como un navegador. Si una imagen falla se prueba una alternativa.
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient {
            okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("User-Agent", BROWSER_UA)
                            .header("Accept", "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8,*/*;q=0.5")
                            .build()
                    )
                }
                .build()
        }
        .components {
            add(SvgDecoder.Factory())
            add(FallbackInterceptor())
        }
        .respectCacheHeaders(false)   // guarda las imágenes en caché aunque el servidor diga que no
        .placeholder(android.graphics.drawable.ColorDrawable(0xFF2A2A30.toInt()))
        .error(android.graphics.drawable.ColorDrawable(0xFF3A2A2A.toInt()))
        .crossfade(true)
        .build()
}

const val BROWSER_UA =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

/** Si una imagen falla, la vuelve a pedir a otra fuente conocida. */
class FallbackInterceptor : coil.intercept.Interceptor {
    override suspend fun intercept(chain: coil.intercept.Interceptor.Chain): coil.request.ImageResult {
        val result = chain.proceed(chain.request)
        if (result is coil.request.SuccessResult) return result
        val url = chain.request.data as? String ?: return result
        for (alt in imageFallbacks(url)) {
            val r = chain.proceed(chain.request.newBuilder().data(alt).build())
            if (r is coil.request.SuccessResult) return r
        }
        return result
    }
}

fun imageFallbacks(url: String): List<String> {
    val out = mutableListOf<String>()
    // One Piece: web oficial de Bandai con el mismo identificador de imagen (OP01-013_p1)
    Regex("""optcgapi\.com/media/static/Card_Images/([^/.]+)\.\w+""").find(url)?.groupValues?.get(1)?.let { id ->
        out += "https://en.onepiece-cardgame.com/images/cardlist/card/$id.png"
        out += "https://asia-en.onepiece-cardgame.com/images/cardlist/card/$id.png"
    }
    // Dragon Ball Fusion World: otras extensiones de la web oficial
    if ("dbs-cardgame.com/fw/images/cards" in url) {
        val base = url.substringBeforeLast('.')
        out += listOf("$base.png", "$base.webp", "$base.jpg").filter { it != url }
    }
    // Scryfall: si falla la imagen grande, la pequeña
    if ("cards.scryfall.io/normal/" in url) out += url.replace("/normal/", "/small/")
    return out
}

// ---------------------------------------------------------------- Colores

/** Color de acento según la pestaña, con los colores de maná de Magic. */
object Accent { var color by androidx.compose.runtime.mutableStateOf(Color(0xFFF2E6B8)) }
val Amber: Color get() = Accent.color
fun tabAccent(t: Tab): Color = when (t) {
    Tab.HOME -> Color(0xFFF2E6B8)     // blanco
    Tab.SEARCH -> Color(0xFF4FA3E0)   // azul
    Tab.COLLECTION -> Color(0xFF4CB963) // verde
    Tab.DECKS -> Color(0xFFE5533D)    // rojo
    Tab.LIFE -> Color(0xFFE8708A)     // partida (rosa)
    Tab.SCAN -> Color(0xFFB08FD6)     // negro (violeta claro)
}
val Bg = Color(0xFF0E0E10)
val Panel = Color(0xFF1C1C20)
val Panel2 = Color(0xFF2A2A30)
val Muted = Color(0xFF9A9AA2)
val Up = Color(0xFF66BB6A)
val Down = Color(0xFFEF5350)

val AppColors = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF1A1200),
    secondary = Color(0xFFFFD27A),
    background = Bg,
    surface = Panel,
    surfaceVariant = Panel2,
    onSurface = Color(0xFFF2F2F2),
    onSurfaceVariant = Muted,
    secondaryContainer = Color(0xFF4A3A14),
    onSecondaryContainer = Amber,
)

val BINDER_COLORS = listOf(
    Color(0xFFFF7043), Color(0xFFEF5350), Color(0xFF26C6DA), Color(0xFF66BB6A),
    Color(0xFFAB47BC), Color(0xFFFFCA28), Color(0xFF5C6BC0), Color(0xFF8D6E63),
    // más colores para elegir (los índices anteriores no cambian)
    Color(0xFFEC407A), Color(0xFF29B6F6), Color(0xFF9CCC65), Color(0xFFFFA726),
    Color(0xFF7E57C2), Color(0xFF26A69A), Color(0xFFBDBDBD), Color(0xFFD4AF37),
)

/** Selector de color para una colección o lista. */
@Composable
fun ColorPickerDialog(current: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Color") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BINDER_COLORS.indices.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { i ->
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).background(BINDER_COLORS[i])
                                    .then(if (i == current) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                                    .clickable { onPick(i) },
                                contentAlignment = Alignment.Center,
                            ) { if (i == current) Text("✓", color = Color.Black, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

fun binderColor(i: Int) = BINDER_COLORS[((i % BINDER_COLORS.size) + BINDER_COLORS.size) % BINDER_COLORS.size]

// ---------------------------------------------------------------- Comunes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopBar(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    CenterAlignedTopAppBar(
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = BgTop),
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Muted)
            }
        },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Atrás") }
        },
        actions = { actions() },
    )
}

@Composable
fun GameSelector(selected: Game, onSelect: (Game) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(Game.visible) { g ->
            FilterChip(
                selected = g == selected,
                onClick = { onSelect(g) },
                label = { Text(g.short) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                ),
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), color = Amber, fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.labelLarge, modifier = modifier.padding(vertical = 8.dp),
    )
}

@Composable
fun EmptyState(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Muted, textAlign = TextAlign.Center)
    }
}

/** Carta en cuadrícula, con el precio superpuesto como en los gestores de colección. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun CardTile(
    card: Card, foil: Boolean = false, quantity: Int? = null,
    selected: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
    Column(
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            if (selected) Modifier.border(3.dp, Amber, RoundedCornerShape(9.dp)).padding(3.dp) else Modifier
        ) {
            AsyncImage(
                model = card.imageUrl, contentDescription = card.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f)
                    .clip(RoundedCornerShape(8.dp)).background(Panel2),
            )
            val price = if (foil) card.foilPrice ?: card.price else card.price
            if (price != null) {
                Row(
                    Modifier.align(Alignment.BottomStart).padding(4.dp)
                        .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.75f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (foil) {
                        Box(Modifier.size(14.dp).clip(CircleShape).background(Amber), contentAlignment = Alignment.Center) {
                            Text("F", fontSize = 9.sp, color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(3.dp))
                    }
                    Text(formatPrice(price, card.currency), fontSize = 11.sp, color = Color.White)
                }
            }
            if (quantity != null && quantity > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(6.dp))
                        .background(Amber).padding(horizontal = 6.dp, vertical = 1.dp),
                ) { Text("×$quantity", fontSize = 11.sp, color = Color.Black, fontWeight = FontWeight.Bold) }
            }
            if (selected) {
                Box(
                    Modifier.align(Alignment.TopStart).padding(4.dp).size(24.dp).clip(CircleShape).background(Amber),
                    contentAlignment = Alignment.Center,
                ) { Text("✓", color = Color.Black, fontWeight = FontWeight.Bold) }
            }
        }
        Text(
            card.name, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
        )
    }
}

/** Anillo con el valor total, repartido por segmentos de colores. */
@Composable
fun ValueRing(segments: List<Pair<Float, Color>>, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val stroke = 9.dp.toPx()
            val d = size.minDimension - stroke
            val topLeft = Offset((size.width - d) / 2, (size.height - d) / 2)
            val total = segments.sumOf { it.first.toDouble() }.toFloat()
            if (total <= 0f) {
                drawArc(Panel2, 0f, 360f, false, topLeft, Size(d, d), style = Stroke(stroke))
            } else {
                var start = -90f
                for ((v, c) in segments) {
                    val sweep = 360f * v / total
                    drawArc(c, start, (sweep - 2f).coerceAtLeast(0.5f), false, topLeft, Size(d, d),
                        style = Stroke(stroke, cap = StrokeCap.Butt))
                    start += sweep
                }
            }
        }
        content()
    }
}

/** Texto de variación: "+1,23 € (+37,4 %)" en verde o rojo. */
@Composable
fun ChangeText(now: Double, before: Double, currency: String, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodySmall) {
    val diff = now - before
    if (before <= 0.0 || kotlin.math.abs(diff) < 0.005) return
    val pct = diff / before * 100
    val sign = if (diff > 0) "+" else "−"
    Text(
        "$sign${formatPrice(kotlin.math.abs(diff), currency)} (${sign}${String.format(java.util.Locale("es", "ES"), "%.1f", kotlin.math.abs(pct))} %)",
        color = if (diff > 0) Up else Down, style = style,
    )
}

// ---------------------------------------------------------------- Maná / colores

private val MANA_COLORS = mapOf(
    "W" to Color(0xFFF8F1D0), "U" to Color(0xFF3FA2DB), "B" to Color(0xFF6B5E62),
    "R" to Color(0xFFE5583F), "G" to Color(0xFF2E9E5B), "C" to Color(0xFFBDB6B0),
)

fun colorFor(name: String): Color = when (name.lowercase()) {
    "w", "white" -> MANA_COLORS["W"]!!
    "u", "blue" -> MANA_COLORS["U"]!!
    "b", "black" -> MANA_COLORS["B"]!!
    "r", "red" -> MANA_COLORS["R"]!!
    "g", "green" -> MANA_COLORS["G"]!!
    "amber", "yellow", "order" -> Color(0xFFF1C40F)
    "amethyst", "purple", "chaos" -> Color(0xFF8E44AD)
    "emerald", "calm" -> Color(0xFF27AE60)
    "ruby", "fury" -> Color(0xFFC0392B)
    "sapphire", "mind" -> Color(0xFF2E86C1)
    "steel" -> Color(0xFF95A5A6)
    "body" -> Color(0xFFE08A2B)
    else -> Muted
}

/** Coste de maná "{2}{U}{U}" dibujado como círculos de color. */
@Composable
fun ManaCost(cost: String, size: Int = 18) {
    val symbols = Regex("""\{([^}]+)\}""").findAll(cost).map { it.groupValues[1] }.toList()
    if (symbols.isEmpty()) {
        if (cost.isNotBlank()) Text(cost, color = Muted, style = MaterialTheme.typography.bodySmall)
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (s in symbols) {
            if (s == "//") { Text(" // ", color = Muted); continue }
            val key = s.firstOrNull { it in "WUBRGC" }?.toString()
            val bg = if (key != null && s.length == 1) MANA_COLORS[key]!! else if (key != null) MANA_COLORS[key]!! else Color(0xFFCAC5C0)
            Box(Modifier.size(size.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
                // Número centrado de verdad (sin el relleno de fuente que lo desplazaba hacia abajo)
                Text(
                    if (key != null && s.length == 1) "" else s.replace("/", ""),
                    color = Color.Black, fontWeight = FontWeight.Bold, maxLines = 1,
                    style = androidx.compose.ui.text.TextStyle(
                        fontSize = (size * 0.62).sp, lineHeight = (size * 0.62).sp,
                        platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                        lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                            androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                            androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
                        ),
                    ),
                )
            }
        }
    }
}

@Composable
fun ColorDots(colors: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        colors.take(5).forEach {
            Box(Modifier.size(14.dp).clip(CircleShape).background(colorFor(it)))
        }
    }
}

@Composable
fun Pad(h: Int = 8) = Spacer(Modifier.height(h.dp))
