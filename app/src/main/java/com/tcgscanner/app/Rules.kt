package com.tcgscanner.app

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Reglas Completas de Magic en español (traducción de Magic Judges). La tarea diaria del
 * repositorio las convierte desde el PDF y las publica en la versión «datos» (rules_es.json.gz);
 * la app las guarda en el móvil para leerlas sin conexión.
 */
object MagicRules {
    private const val URL = "https://github.com/rubentxusuarez/Tcg-scaner/releases/download/datos/rules_es.json.gz"
    private const val MAX_AGE = 7 * 24 * 3600_000L

    data class Rule(val id: String, val text: String)
    data class Section(val num: String, val title: String, val rules: List<Rule>)
    data class Chapter(val num: String, val title: String, val sections: List<Section>)
    data class Term(val term: String, val text: String)
    data class Doc(val date: String, val chapters: List<Chapter>, val glossary: List<Term>)

    var doc by mutableStateOf<Doc?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "rules_es.json.gz")

    suspend fun load(ctx: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
        if (loading) return@withContext
        loading = true
        try {
            val f = file(ctx)
            if (doc == null && f.exists()) runCatching { doc = parse(f) }
            if (force || !f.exists() || System.currentTimeMillis() - f.lastModified() > MAX_AGE) {
                try {
                    val req = Request.Builder().url(URL).header("User-Agent", "TCGScanner/2.0 (Android)").build()
                    CardApi.downloadClient.newCall(req).execute().use { r ->
                        if (r.isSuccessful) {
                            val tmp = File(f.parentFile, "rules_es.tmp")
                            r.body?.byteStream()?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                            val d = parse(tmp)
                            f.delete(); tmp.renameTo(f)
                            doc = d
                            AppLog.i("reglas", "Reglas descargadas (${d.date})")
                        } else if (doc == null) error = "No se han podido descargar las reglas (HTTP ${r.code})"
                    }
                } catch (e: Exception) {
                    AppLog.i("reglas", "Sin conexión para las reglas: ${e.javaClass.simpleName}")
                    if (doc == null) error = "Sin conexión. Las reglas se descargan una vez y luego funcionan sin internet."
                }
            }
            if (doc != null) error = null
        } finally {
            loading = false
        }
    }

    private fun parse(f: File): Doc {
        val o = JSONObject(GZIPInputStream(f.inputStream()).bufferedReader().use { it.readText() })
        val ch = o.getJSONArray("chapters")
        val chapters = (0 until ch.length()).map { i ->
            val c = ch.getJSONObject(i)
            val se = c.getJSONArray("sections")
            Chapter(c.optString("num"), c.optString("title"), (0 until se.length()).map { j ->
                val s = se.getJSONObject(j)
                val ru = s.getJSONArray("rules")
                Section(s.optString("num"), s.optString("title"), (0 until ru.length()).map { k ->
                    val r = ru.getJSONObject(k); Rule(r.optString("id"), r.optString("text"))
                })
            })
        }
        val gl = o.optJSONArray("glossary")
        val glossary = if (gl == null) emptyList() else (0 until gl.length()).map { i ->
            val g = gl.getJSONObject(i); Term(g.optString("term"), g.optString("text"))
        }
        return Doc(o.optString("date"), chapters, glossary)
    }

    /** 20260417 → 17/04/2026 */
    fun prettyDate(d: String) = if (d.length == 8) "${d.substring(6)}/${d.substring(4, 6)}/${d.substring(0, 4)}" else d
}

private sealed class RulesView {
    object Root : RulesView()
    data class Chap(val c: MagicRules.Chapter) : RulesView()
    data class Sect(val c: MagicRules.Chapter, val s: MagicRules.Section) : RulesView()
    object Glossary : RulesView()
}

@Composable
fun RulesScreen(vm: AppViewModel) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { MagicRules.load(ctx) }
    var view by remember { mutableStateOf<RulesView>(RulesView.Root) }
    var query by remember { mutableStateOf("") }
    fun back() {
        view = when (val v = view) {
            is RulesView.Sect -> RulesView.Chap(v.c)
            is RulesView.Chap, RulesView.Glossary -> RulesView.Root
            RulesView.Root -> { vm.back(); RulesView.Root }
        }
    }
    BackHandler(enabled = query.isBlank() && view != RulesView.Root) { back() }
    BackHandler(enabled = query.isNotBlank()) { query = "" }
    val doc = MagicRules.doc
    val title = when (val v = view) {
        is RulesView.Sect -> v.s.title
        is RulesView.Chap -> v.c.title
        RulesView.Glossary -> "Glosario"
        RulesView.Root -> "Reglas de Magic"
    }
    Column(Modifier.fillMaxSize()) {
        TopBar(
            title,
            subtitle = doc?.let { "Reglas completas · ${MagicRules.prettyDate(it.date)}" },
            onBack = { if (query.isNotBlank()) query = "" else back() },
        )
        SearchBox(query, { query = it }, "Buscar: número (702.19) o palabra (arrollar)")
        when {
            doc == null && MagicRules.loading -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Pad(40); CircularProgressIndicator(color = Accent.color); Pad(10)
                Text("Descargando las reglas…", color = Muted)
            }
            doc == null -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(MagicRules.error ?: "Reglas no disponibles", color = Muted)
                TextButton(onClick = { scope.launch { MagicRules.load(ctx, force = true) } }) { Text("Reintentar") }
            }
            query.isNotBlank() -> RulesSearch(doc, query) { c, s -> query = ""; view = RulesView.Sect(c, s) }
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                when (val v = view) {
                    RulesView.Root -> {
                        items(doc.chapters) { c -> RuleRow(c.num + ".", c.title) { view = RulesView.Chap(c) } }
                        item { RuleRow("", "Glosario") { view = RulesView.Glossary } }
                        item {
                            Text(
                                "Traducción al español de Magic Judges (blogs.magicjudges.org/translatedrules). " +
                                    "Reglas oficiales de Wizards of the Coast en inglés: magic.wizards.com/rules. " +
                                    "Si hay diferencias, manda la versión en inglés.",
                                color = Muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    is RulesView.Chap -> items(v.c.sections) { s -> RuleRow(s.num + ".", s.title) { view = RulesView.Sect(v.c, s) } }
                    is RulesView.Sect -> items(v.s.rules) { r -> RuleText(r) }
                    RulesView.Glossary -> items(doc.glossary) { g -> TermText(g) }
                }
            }
        }
    }
}

@Composable
private fun RuleRow(num: String, title: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp)) {
        if (num.isNotEmpty()) Text(num + " ", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
    HorizontalDivider(color = Muted.copy(alpha = 0.25f))
}

@Composable
private fun RuleText(r: MagicRules.Rule) {
    val sub = r.id.last().isLetter()
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Accent.color)) { append(r.id + " ") }
            append(r.text)
        },
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(start = if (sub) 28.dp else 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
    )
}

@Composable
private fun TermText(g: MagicRules.Term) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(g.term, fontWeight = FontWeight.Bold, color = Accent.color)
        Text(g.text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RulesSearch(doc: MagicRules.Doc, query: String, openSection: (MagicRules.Chapter, MagicRules.Section) -> Unit) {
    val q = query.trim().lowercase()
    val byNumber = q.first().isDigit()
    val results = remember(doc, q) {
        val out = mutableListOf<Triple<MagicRules.Chapter, MagicRules.Section, MagicRules.Rule>>()
        for (c in doc.chapters) for (s in c.sections) for (r in s.rules) {
            val hit = if (byNumber) r.id.startsWith(q) else r.text.lowercase().contains(q)
            if (hit) out += Triple(c, s, r)
            if (out.size >= 300) break
        }
        out
    }
    val terms = remember(doc, q) { if (byNumber) emptyList() else doc.glossary.filter { it.term.lowercase().contains(q) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (terms.isNotEmpty()) {
            item { Text("Glosario", color = Muted, modifier = Modifier.padding(start = 16.dp, top = 8.dp)) }
            items(terms) { g -> TermText(g) }
        }
        item {
            Text(
                if (results.isEmpty() && terms.isEmpty()) "Sin resultados" else "${results.size}${if (results.size >= 300) "+" else ""} reglas",
                color = Muted, modifier = Modifier.padding(start = 16.dp, top = 8.dp),
            )
        }
        items(results) { (c, s, r) ->
            Column(Modifier.clickable { openSection(c, s) }) {
                Text("${s.num}. ${s.title}", color = Muted, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 16.dp, top = 6.dp))
                RuleText(r)
            }
        }
    }
}
