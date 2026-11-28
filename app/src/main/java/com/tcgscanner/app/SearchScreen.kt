package com.tcgscanner.app

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card as MCard
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Card>?>(null) }
    var detail by remember { mutableStateOf<Card?>(null) }

    LaunchedEffect(vm.game) { results = null }

    fun run() {
        if (text.isBlank()) return
        loading = true
        scope.launch {
            results = CardApi.search(vm.game, text)
            loading = false
        }
    }

    val placeholder = when (vm.game) {
        Game.MTG -> "Nombre o código (p. ej. MKM 123)"
        Game.ONE_PIECE -> "Código, p. ej. OP01-001"
        Game.LORCANA -> "Nombre o set/número (p. ej. 1/1)"
        Game.RIFTBOUND -> "Nombre o código (p. ej. OGN-001)"
        Game.DBFW -> "Código, p. ej. FB01-001"
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                placeholder = { Text(placeholder) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { run() }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { run() }) { Text("Buscar") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))

        val list = results
        if (list != null && list.isEmpty() && !loading) {
            Text("Sin resultados.", color = Color.Gray, modifier = Modifier.padding(16.dp))
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            items(list ?: emptyList()) { c ->
                MCard(
                    Modifier.fillMaxWidth().clickable { detail = c },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = c.imageUrl, contentDescription = null,
                            modifier = Modifier.width(46.dp).aspectRatio(63f / 88f).clip(RoundedCornerShape(3.dp)),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${c.setName} · ${c.number}", style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(formatPrice(c.price, c.currency), color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            vm.add(c, foil = false)
                            Toast.makeText(context, "Añadida: ${c.name}", Toast.LENGTH_SHORT).show()
                        }) { Text("Añadir") }
                    }
                }
            }
        }
    }

    detail?.let { c ->
        CardDetailDialog(c, onDismiss = { detail = null }) {
            TextButton(onClick = { vm.add(c, foil = true); detail = null }) { Text("Añadir foil") }
        }
    }
}
