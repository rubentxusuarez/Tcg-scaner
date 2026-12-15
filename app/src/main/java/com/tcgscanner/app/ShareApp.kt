package com.tcgscanner.app

import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File

/** Enlace que descarga siempre la última versión publicada del APK. */
const val APK_URL = "https://github.com/${BuildConfig.UPDATE_REPO}/releases/latest/download/TCGLens.apk"

private fun qrBitmap(text: String, size: Int = 720): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val px = IntArray(size * size) { i -> if (m[i % size, i / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
fun ShareAppDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val qr = remember { runCatching { qrBitmap(APK_URL).asImageBitmap() }.getOrNull() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compartir TCG Lens") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "Que lo escaneen con la cámara del móvil: se baja la última versión y al terminar pulsan «Abrir» para instalarla.",
                    style = MaterialTheme.typography.bodySmall, color = Muted, textAlign = TextAlign.Center,
                )
                Pad(10)
                Box(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White).padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (qr != null) Image(qr, "Código QR de descarga", Modifier.size(230.dp))
                    else Text("No se ha podido crear el QR", color = Color.Black)
                }
                Pad(8)
                Text("Solo Android. La primera vez Android pedirá permitir instalar apps desde el navegador.",
                    style = MaterialTheme.typography.labelSmall, color = Muted, textAlign = TextAlign.Center)
                Pad(10)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, "TCG Lens, escáner de cartas (Android). Descarga e instala:\n$APK_URL")
                        ctx.startActivity(Intent.createChooser(send, "Enviar enlace"))
                    }, modifier = Modifier.weight(1f)) { Text("Enlace") }
                    OutlinedButton(onClick = {
                        // El APK instalado en este móvil, para mandarlo sin internet (Quick Share, WhatsApp…)
                        runCatching {
                            val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
                            val out = File(dir, "TCGLens.apk")
                            File(ctx.applicationInfo.sourceDir).copyTo(out, overwrite = true)
                            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", out)
                            val send = Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
                                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            ctx.startActivity(Intent.createChooser(send, "Enviar el APK"))
                        }.onFailure { Toast.makeText(ctx, "No se ha podido preparar el APK", Toast.LENGTH_SHORT).show() }
                    }, modifier = Modifier.weight(1f)) { Text("APK") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}
