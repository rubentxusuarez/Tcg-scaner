package com.tcgscanner.app

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card as MCard
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage

@Composable
fun CollectionScreen(vm: AppViewModel) {
    val context = LocalContext.current
    var detail by remember { mutableStateOf<CollectionEntry?>(null) }
    val entries = vm.collection.filter { it.card.game == vm.game }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { vm.exportCsv(it) }
            }.onSuccess { Toast.makeText(context, "Colección exportada", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "Error al exportar", Toast.LENGTH_SHORT).show() }
        }
    }

    Column(Modifier.fillMaxSize()) {
        val count = entries.sumOf { it.quantity }
        val totals = entries.groupBy { it.card.currency }
            .map { (cur, l) -> formatPrice(l.sumOf { (it.unitPrice ?: 0.0) * it.quantity }, cur) }
            .joinToString(" + ").ifEmpty { "—" }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("$count cartas de ${vm.game.short}", fontWeight = FontWeight.Bold)
                Text("Valor: $totals", color = MaterialTheme.colorScheme.primary)
            }
            OutlinedButton(onClick = { exporter.launch("coleccion_tcg.csv") }) { Text("Exportar CSV") }
        }

        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Todavía no hay cartas. Escanea alguna.", color = Color.Gray)
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            ) {
                items(entries, key = { it.id }) { e ->
                    EntryRow(e,
                        onClick = { detail = e },
                        onMinus = { vm.changeQuantity(e, -1) },
                        onPlus = { vm.changeQuantity(e, 1) },
                    )
                }
            }
        }
    }

    detail?.let { e ->
        CardDetailDialog(e.card, onDismiss = { detail = null }) {
            TextButton(onClick = { vm.remove(e); detail = null }) {
                Icon(Icons.Default.Delete, null)
                Text(" Eliminar")
            }
        }
    }
}

@Composable
private fun EntryRow(e: CollectionEntry, onClick: () -> Unit, onMinus: () -> Unit, onPlus: () -> Unit) {
    MCard(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = e.card.imageUrl, contentDescription = null,
                modifier = Modifier.width(46.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(3.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(e.card.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${e.card.setName} · ${e.card.number}" + if (e.foil) " · FOIL" else "",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(formatPrice(e.unitPrice, e.card.currency), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onMinus) { Text("−") }
            Text("${e.quantity}", fontWeight = FontWeight.Bold)
            TextButton(onClick = onPlus) { Text("+") }
        }
    }
}

@Composable
fun CardDetailDialog(card: Card, onDismiss: () -> Unit, actions: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        MCard(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AsyncImage(
                    model = card.imageUrl, contentDescription = card.name,
                    modifier = Modifier.fillMaxWidth().aspectRatio(63f / 88f).clip(RoundedCornerShape(10.dp)),
                )
                Spacer(Modifier.height(10.dp))
                Text(card.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                Text("${card.setName} · ${card.number} · ${card.rarity}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "Normal: " + formatPrice(card.price, card.currency) +
                        (card.foilPrice?.let { "   Foil: " + formatPrice(it, card.currency) } ?: ""),
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    card.url?.let { url ->
                        Button(onClick = {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        }) { Text("Ver en web") }
                    }
                    actions()
                }
            }
        }
    }
}

@Suppress("unused")
@Composable
private fun ConfirmDialog(text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onConfirm) { Text("Sí") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("No") } },
        text = { Text(text) },
    )
}
