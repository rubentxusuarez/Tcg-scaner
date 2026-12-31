package com.tcgscanner.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pantalla de carga: abanico de cartas de varios juegos, logo, nombre, lema, barra de carga y versión. */
@Composable
fun SplashScreen() {
    val appear = remember { Animatable(0f) }
    val fan = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(600)) }
    LaunchedEffect(Unit) { fan.animateTo(1f, tween(900)) }
    val ctx = LocalContext.current
    // Las cartas más valiosas de tu colección (una por juego); si aún no hay, cartas dibujadas con los colores de cada juego
    val urls = remember {
        ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getString("splash_cards", "")
            .orEmpty().split("\n").filter { it.isNotBlank() }.take(5)
    }
    // Copias guardadas en el móvil: se pintan al instante, sin esperar a internet ni a la caché de imágenes
    val local = remember { SplashCards.bitmaps(ctx) }

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF1E2233), Color(0xFF0E0E10), Color(0xFF0A0B10)))
        ),
    ) {
        Column(
            Modifier.align(Alignment.Center).alpha(appear.value).scale(0.92f + 0.08f * appear.value),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CardFan(urls, local, fan.value)
            Spacer(Modifier.height(28.dp))
            Box(
                Modifier.size(84.dp).clip(RoundedCornerShape(22.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF1E2233), Color(0xFF0A0B10)))),
                contentAlignment = Alignment.Center,
            ) {
                Image(painterResource(R.drawable.ic_launcher_fg), contentDescription = null, modifier = Modifier.size(84.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "TCG Lens", color = Color.White, fontWeight = FontWeight.Bold,
                fontSize = 34.sp, letterSpacing = 1.sp,
            )
            Spacer(Modifier.height(6.dp))
            Text("Escanea · Colecciona · Valora", color = Muted, style = MaterialTheme.typography.bodyMedium)
        }
        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Cargando…", color = Muted, style = MaterialTheme.typography.labelMedium)
            LinearProgressIndicator(
                Modifier.width(220.dp).height(6.dp).clip(RoundedCornerShape(50)), color = Amber, trackColor = Color(0xFF2A2A30),
            )
            Text("Versión ${BuildConfig.VERSION_NAME}", color = Muted, style = MaterialTheme.typography.labelMedium)
            Text("Magic · One Piece · Lorcana · Riftbound · Pokémon · Palworld", color = Color(0xFF5E5E66), fontSize = 11.sp)
        }
    }
}

private data class FanCard(val name: String, val c1: Color, val c2: Color)

private val FAN_DEFAULT = listOf(
    FanCard("Magic", Color(0xFF3A2A1A), Color(0xFFB07A3A)),
    FanCard("One Piece", Color(0xFF7A1E1E), Color(0xFFE5533D)),
    FanCard("Lorcana", Color(0xFF1B2A5A), Color(0xFFC9A64A)),
    FanCard("Riftbound", Color(0xFF14363A), Color(0xFF4FC3C7)),
    FanCard("TCG Lens", Color(0xFF2A1F45), Color(0xFFB08FD6)),
)

/** Cinco cartas abiertas en abanico (se abren al aparecer la pantalla). */
@Composable
private fun CardFan(urls: List<String>, local: List<androidx.compose.ui.graphics.ImageBitmap?>, open: Float) {
    val n = 5
    Box(Modifier.width(300.dp).height(190.dp), contentAlignment = Alignment.BottomCenter) {
        for (k in 0 until n) {
            val pos = k - (n - 1) / 2f   // -2..2
            Box(
                Modifier.size(width = 104.dp, height = 145.dp)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0.5f, 1.4f)
                        rotationZ = pos * 13f * open
                    }
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.5.dp, Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp)),
            ) {
                val bmp = local.getOrNull(k)
                val url = urls.getOrNull(k) ?: if (bmp != null) "" else null
                val f = FAN_DEFAULT[k]
                Box(
                    Modifier.fillMaxSize().background(Brush.linearGradient(listOf(f.c2, f.c1))),
                    contentAlignment = Alignment.Center,
                ) {
                    if (url == null) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(54.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.15f))
                                .border(2.dp, Color.White.copy(alpha = 0.6f), RoundedCornerShape(50)),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(f.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                if (bmp != null) Image(bmp, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else if (!url.isNullOrBlank()) AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
    }
}


/** Las cartas del abanico guardadas como ficheros en el móvil (se bajan una vez, cuando cambian). */
object SplashCards {
    private fun dir(ctx: android.content.Context) = java.io.File(ctx.filesDir, "splash").also { it.mkdirs() }

    fun bitmaps(ctx: android.content.Context): List<androidx.compose.ui.graphics.ImageBitmap?> = (0 until 5).map { k ->
        runCatching {
            val f = java.io.File(dir(ctx), "$k.img")
            if (!f.exists() || f.length() == 0L) return@runCatching null
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            var sample = 1
            while (o.outWidth / (sample * 2) >= 300) sample *= 2
            android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                ?.asImageBitmap()
        }.getOrNull()
    }

    /** Baja (en segundo plano) las imágenes que hayan cambiado. */
    fun save(ctx: android.content.Context, urls: List<String>) {
        val prefs = ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
        val joined = urls.joinToString("\n")
        val d = dir(ctx)
        if (prefs.getString("splash_saved", "") == joined && (urls.indices).all { java.io.File(d, "$it.img").exists() }) return
        Thread {
            var ok = 0
            urls.forEachIndexed { k, u ->
                runCatching {
                    val req = okhttp3.Request.Builder().url(u).header("User-Agent", BROWSER_UA).build()
                    CardApi.downloadClient.newCall(req).execute().use { r ->
                        if (r.isSuccessful) {
                            val tmp = java.io.File(d, "$k.tmp")
                            r.body?.byteStream()?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                            val f = java.io.File(d, "$k.img"); f.delete(); tmp.renameTo(f); ok++
                        }
                    }
                }
            }
            for (k in urls.size until 5) java.io.File(d, "$k.img").delete()
            if (ok == urls.size) prefs.edit().putString("splash_saved", joined).apply()
            AppLog.i("app", "Abanico de la pantalla de carga: $ok de ${urls.size} imágenes guardadas")
        }.start()
    }
}
