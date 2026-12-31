package com.tcgscanner.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.Locale
import java.util.UUID

/** Pantallas que se apilan encima de las pestañas. */
sealed class Route {
    data class CardDetail(val card: Card, val entry: CollectionEntry? = null) : Route()
    data class SetCards(val set: SetInfo, val drop: String? = null) : Route()
    data class BinderView(val binderId: String?) : Route()   // null = toda la colección
    data class DeckView(val deckId: String) : Route()
    object CtStock : Route()
    object Rules : Route()
    object Combos : Route()
}

const val BACKUP_NAME = "tcgscanner_copia.json"

enum class Tab(val label: String) { HOME("Inicio"), SEARCH("Buscar"), COLLECTION("Colección"), DECKS("Mazos"), LIFE("Partida"), SCAN("Escanear") }

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val file = File(app.filesDir, "collection.json")
    private val dataFile = File(app.filesDir, "data_v2.json")

    // ------------------------------------------------------------ Navegación
    var tab by mutableStateOf(Tab.HOME)
    val stack = mutableStateListOf<Route>()

    fun open(r: Route) { stack.add(r) }
    fun back(): Boolean = if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); true } else false
    fun selectTab(t: Tab) { stack.clear(); tab = t; if (t != Tab.SCAN) rulesScan = false }

    /** Escanear una carta durante una partida solo para leer sus reglas (no se añade al lote). */
    var rulesScan by mutableStateOf(false)

    // ------------------------------------------------------------ Ajustes
    var game by mutableStateOf(
        runCatching { Game.valueOf(prefs.getString("game", Game.MTG.name)!!) }.getOrDefault(Game.MTG).takeIf { it in Game.visible } ?: Game.MTG
    )
        private set

    var autoAdd by mutableStateOf(prefs.getBoolean("autoAdd", false))
        private set

    var scanBinder by mutableStateOf(prefs.getString("scanBinder", Binder.MAIN) ?: Binder.MAIN)
        private set

    // ------------------------------------------------------------ CardTrader (el token solo vive en este móvil)
    var ctToken by mutableStateOf((prefs.getString("ct_token", "") ?: "").also { CardTrader.dataToken = it })
        private set
    var ctPosition by mutableStateOf(prefs.getInt("ct_pos", 1))
        private set
    var ctMinText by mutableStateOf(prefs.getString("ct_min", "0.02") ?: "0.02")
        private set
    var ctUnderText by mutableStateOf(prefs.getString("ct_under", "0.01") ?: "0.01")
        private set
    /** true = comparar solo con la lista de CardTrader Zero; false = con todos (envío directo). */
    var ctZero by mutableStateOf(prefs.getBoolean("ct_zero", true))
        private set
    /** true = si no hay ofertas en el idioma de la carta, no se toca (en vez de mirar otros idiomas). */
    var ctStrictLang by mutableStateOf(prefs.getBoolean("ct_strict_lang", true))
        private set
    var ctUserId by mutableStateOf(prefs.getLong("ct_user", 0L))
        private set
    var showCt by mutableStateOf(false)
    var showLog by mutableStateOf(false)
    var showUploads by mutableStateOf(false)
    var showLook by mutableStateOf(false)

    var showBase by mutableStateOf(false)
    var showHelp by mutableStateOf(false)
    var showAbout by mutableStateOf(false)
    var showSuggest by mutableStateOf(false)
    var showShareApp by mutableStateOf(false)
    var showPrecon by mutableStateOf(false)

    /** Aviso al abrir la app: hay cartas nuevas por descargar (null = nada que avisar). */
    var basePending by mutableStateOf<String?>(null)
    private var baseChecked = false

    private fun checkBase(codes: Set<String>) {
        if (baseChecked || codes.isEmpty()) return
        baseChecked = true
        viewModelScope.launch {
          try {
            val lines = mutableListOf<String>()
            when (val m = MtgLocal.pending(codes)) {
                null -> {}
                -1 -> lines += "Magic: base completa (unos 100 MB la primera vez)"
                else -> lines += "Magic: $m ${if (m == 1) "edición nueva" else "ediciones nuevas"}"
            }
            val newDecks = PreconDecks.pendingNew()
            if (newDecks > 0) lines += "Mazos Commander: $newDecks ${if (newDecks == 1) "mazo nuevo" else "mazos nuevos"}"
            GamesLocal.pending().forEach { (g, n) ->
                lines += "${g.label}: $n ${if (n == 1) "edición" else "ediciones"} por descargar"
            }
            AppLog.i("base", "Comprobación al inicio: " + (if (lines.isEmpty()) "todo al día" else lines.joinToString("; ")))
            if (lines.isNotEmpty()) {
                basePending = lines.joinToString("\n") +
                    (if (!MtgLocal.onWifi()) "\n\nAhora mismo estás con datos móviles." else "")
            }
          } catch (e: Exception) {
            // Sin conexión o un servidor que no responde: no se avisa de nada, pero la app no se cierra
            AppLog.i("base", "No se pudo comprobar la base al inicio: ${e.javaClass.simpleName}: ${e.message}")
          }
        }
    }

    /** Completa la base local: solo lo que falta. */
    /** Descarga de la base en marcha (pantalla «Base de cartas») y lo que está haciendo o cómo acabó. */
    var baseWorking by mutableStateOf(false)
    var baseStep by mutableStateOf("")

    fun downloadCardBase() {
        if (baseWorking || MtgLocal.busy || GamesLocal.busy) return
        baseWorking = true
        baseStep = "Comprobando mazos Commander (MTGJSON)…"
        viewModelScope.launch {
            try {
                runCatching { PreconDecks.sync() }.onFailure { AppLog.i("mazos", "Error: ${it.message}") }
                baseStep = "Comprobando One Piece, Lorcana y Riftbound…"
                runCatching { GamesLocal.update() }.onFailure { AppLog.i("juegos", "Error: ${it.message}") }
                baseStep = "Comprobando Magic (Scryfall)…"
                runCatching { MtgLocal.sync(Parsers.knownMtgSets, manual = true) }.onFailure { AppLog.i("mtg", "Error: ${it.message}") }
                val fails = buildList {
                    if (PreconDecks.unreachable) add("mazos Commander")
                    GamesLocal.unreachable.forEach { add(it.short) }
                }
                baseStep = if (fails.isEmpty()) "✓ Terminado: todo descargado"
                    else "Terminado. Sin respuesta de: ${fails.joinToString(", ")} (prueba más tarde o con otra red)."
            } finally {
                baseWorking = false
            }
        }
    }
    var ctStock by mutableStateOf<List<CardTrader.StockItem>?>(null)

    var ctAccount by mutableStateOf(prefs.getString("ct_account", "") ?: "")
        private set
    var showCtAuto by mutableStateOf(false)

    fun saveCtToken(token: String, account: String = ctAccount) {
        if (token.trim() != ctToken) { ctStock = null }
        ctToken = token.trim(); ctAccount = if (ctToken.isBlank()) "" else account
        CardTrader.dataToken = ctToken
        prefs.edit().putString("ct_token", ctToken).putString("ct_account", ctAccount).apply()
    }

    fun saveCtAuto(position: Int, minText: String, underText: String, zero: Boolean = ctZero, strictLang: Boolean = ctStrictLang) {
        ctZero = zero; ctStrictLang = strictLang
        prefs.edit().putBoolean("ct_zero", zero).putBoolean("ct_strict_lang", strictLang).apply()
        ctPosition = position; ctMinText = minText.trim(); ctUnderText = underText.trim()
        prefs.edit().putInt("ct_pos", position).putString("ct_min", ctMinText).putString("ct_under", ctUnderText).apply()
    }

    /** Precio de referencia de la app: el más barato de CardTrader Zero (true) o el de Cardmarket (false). */
    var ctPriceRef by mutableStateOf(prefs.getBoolean("ct_price", false))
        private set

    fun setPriceRef(zero: Boolean) {
        ctPriceRef = zero
        prefs.edit().putBoolean("ct_price", zero).apply()
        if (zero) applyZeroPrices(allCards())
        else { transformCards { it.zeroLast() }; save() }
    }

    private fun allCards() = (collection.map { it.card } + pending.map { it.card } + decks.flatMap { d -> d.cards.map { it.card } })
        .distinctBy { it.key }

    private fun transformCards(only: Set<String>? = null, f: (Card) -> Card) {
        for (i in collection.indices) if (only == null || collection[i].card.key in only) collection[i] = collection[i].copy(card = f(collection[i].card))
        for (i in pending.indices) if (only == null || pending[i].card.key in only) pending[i] = pending[i].copy(card = f(pending[i].card))
        for (i in decks.indices) {
            val d = decks[i]
            decks[i] = d.copy(cards = d.cards.map { dc -> if (only == null || dc.card.key in only) dc.copy(card = f(dc.card)) else dc })
        }
    }

    /** Pone como precio principal el más barato de CardTrader Zero de esas cartas. */
    fun applyZeroPrices(cards: List<Card>) {
        if (ctToken.isBlank() || cards.isEmpty()) return
        viewModelScope.launch {
            val list = cards.distinctBy { it.key }
            val got = HashMap<String, Pair<Double?, Double?>>()
            list.forEachIndexed { i, c ->
                if (list.size > 1) refreshing = "Precios CardTrader Zero ${i + 1}/${list.size}"
                try {
                    CardTrader.zeroPrice(ctToken, c, ctUserId)?.let { got[c.key] = it }
                } catch (e: Exception) {
                    if (e.message?.contains("Token") == true) { message = e.message; return@forEachIndexed }
                }
            }
            if (list.size > 1) refreshing = null
            transformCards(got.keys) { c -> got[c.key]?.let { (n, f) -> c.withZero(n, f) } ?: c }
            save()
        }
    }

    /** Botón CardTrader: al stock si ya hay token; si no, a conectar. */
    fun openCardTrader() { if (ctToken.isBlank()) showCt = true else open(Route.CtStock) }

    fun noteCtUser(id: Long) {
        if (id > 0 && id != ctUserId) { ctUserId = id; prefs.edit().putLong("ct_user", id).apply() }
    }

    private fun cents(text: String, default: Double) = Math.round((text.replace(',', '.').toDoubleOrNull() ?: default) * 100)

    /** Precio (en céntimos) para quedar en la posición elegida, según las ofertas de otros vendedores. */
    /** Reglas por tramos (como el autopreciador de CardTrader). Si están desactivadas se usa la posición general. */
    // Suelo por la tendencia de Cardmarket: si el autoprecio queda por debajo, la carta no se toca
    var ctTrendOn by mutableStateOf(prefs.getBoolean("ct_trend_on", false))
        private set
    var ctTrendPct by mutableStateOf(prefs.getInt("ct_trend_pct", 100))
        private set
    fun saveCtTrend(on: Boolean, pct: Int) {
        ctTrendOn = on; ctTrendPct = pct.coerceIn(10, 300)
        prefs.edit().putBoolean("ct_trend_on", on).putInt("ct_trend_pct", ctTrendPct).apply()
    }
    /** Precio mínimo según la tendencia (null si está desactivado o no se sabe la tendencia). */
    suspend fun ctFloorCents(item: CardTrader.StockItem, offers: List<CardTrader.Offer>? = null): Long? {
        if (!ctTrendOn) return null
        val trend = runCatching { CardTrader.trendCents(ctToken, item) }.getOrNull()?.let { it * ctTrendPct / 100 }
        // Si la tendencia de Cardmarket es más baja que lo que se paga en CardTrader, manda CardTrader:
        // el suelo es el mayor de los dos, para no bajar de precio y perder dinero
        val ct = offers?.let { ctMedian(it, CardTrader.languageNameOf(item.language), CardTrader.conditionCodeOf(item.condition), item.foil) }
        return listOfNotNull(trend, ct).maxOrNull()
    }

    /** Precio típico en CardTrader (mediana de los precios normales del mismo idioma, estado y acabado). */
    fun ctMedian(offers: List<CardTrader.Offer>, language: String, condition: String, foil: Boolean): Long? {
        val lv = CardTrader.saneLevels(CardTrader.comparable(offers, language, condition, ctUserId, ctZero, true, foil))
        return if (lv.isEmpty()) null else lv[lv.size / 2]
    }

    var ctRulesOn by mutableStateOf(prefs.getBoolean("ct_rules_on", false))
        private set
    var ctRules by mutableStateOf(
        runCatching {
            val arr = org.json.JSONArray(prefs.getString("ct_rules", null) ?: "")
            (0 until arr.length()).map { CtRule.fromJson(arr.getJSONObject(it)) }
        }.getOrNull() ?: CtRule.DEFAULTS
    )
        private set

    fun saveCtRules(on: Boolean, rules: List<CtRule>) {
        ctRulesOn = on; ctRules = rules
        prefs.edit().putBoolean("ct_rules_on", on)
            .putString("ct_rules", org.json.JSONArray().also { a -> rules.forEach { a.put(it.toJson()) } }.toString()).apply()
    }

    /** Regla que toca a una carta según su precio actual (null = ninguna: no se cambia). */
    fun ctRuleFor(currentCents: Long): CtRule? =
        ctRules.firstOrNull { it.enabled && currentCents in it.fromCents..it.toCents }

    /**
     * Precio nuevo para una carta ya a la venta, aplicando las reglas por tramos si están activas
     * (posición del tramo y si puede subir/bajar). null = no se toca.
     */
    fun ctAutoPrice(offers: List<CardTrader.Offer>, language: String, condition: String, currentCents: Long, foil: Boolean? = null): Long? {
        if (!ctRulesOn) return ctSuggest(offers, language, condition, foil = foil)
        val rule = ctRuleFor(currentCents) ?: return null
        val s = ctSuggest(offers, language, condition, rule.position, foil) ?: return null
        return when {
            rule.mode == "down" && s > currentCents -> null
            rule.mode == "up" && s < currentCents -> null
            else -> s
        }
    }

    fun ctSuggest(offers: List<CardTrader.Offer>, language: String, condition: String, position: Int = ctPosition, foil: Boolean? = null): Long? =
        CardTrader.suggest(
            CardTrader.comparable(offers, language, condition, ctUserId, ctZero, ctStrictLang, foil),
            position, cents(ctUnderText, 0.01), cents(ctMinText, 0.02),
        )

    fun selectGame(g: Game) {
        game = g; prefs.edit().putString("game", g.name).apply()
        prefetchCatalog(g)
    }

    /** Descarga en segundo plano el catálogo de Cardmarket del juego, para que escanear vaya rápido. */
    private fun prefetchCatalog(g: Game) {
        viewModelScope.launch(Dispatchers.IO) { runCatching { Cardmarket.catalog(g) } }
    }

    /** Últimos idioma y estado elegidos al escanear (se recuerdan por juego). */
    fun lastLanguage(g: Game) = prefs.getString("lang_" + g.name, "English") ?: "English"
    fun lastCondition() = prefs.getString("cond", "NM") ?: "NM"
    fun rememberScanChoice(g: Game, lang: String, cond: String) {
        prefs.edit().putString("lang_" + g.name, lang).putString("cond", cond).apply()
    }
    /** Opciones fijadas en la pantalla del escáner para las siguientes cartas (se conservan hasta cambiarlas). */
    val scanLang = androidx.compose.runtime.mutableStateMapOf<Game, String>()          // sin valor = automático
    val scanSet = androidx.compose.runtime.mutableStateMapOf<Game, Pair<String, String>>() // código y nombre
    val scanSetIcon = androidx.compose.runtime.mutableStateMapOf<Game, String>()           // símbolo de la edición
    var scanFoil by mutableStateOf(prefs.getBoolean("scan_foil", false))
    init {
        for (g in Game.entries) {
            prefs.getString("scan_lang_" + g.name, null)?.let { scanLang[g] = it }
            val code = prefs.getString("scan_set_" + g.name, null)
            if (code != null) scanSet[g] = code to (prefs.getString("scan_setname_" + g.name, null) ?: code)
            prefs.getString("scan_seticon_" + g.name, null)?.let { scanSetIcon[g] = it }
        }
    }
    fun setScanLang(g: Game, lang: String?) {
        if (lang == null) scanLang.remove(g) else scanLang[g] = lang
        prefs.edit().apply { if (lang == null) remove("scan_lang_" + g.name) else putString("scan_lang_" + g.name, lang) }.apply()
    }
    fun setScanSet(g: Game, code: String?, name: String?, icon: String? = null) {
        if (code == null) scanSet.remove(g) else scanSet[g] = code to (name ?: code)
        if (icon == null) scanSetIcon.remove(g) else scanSetIcon[g] = icon
        prefs.edit().apply {
            if (code == null) { remove("scan_set_" + g.name); remove("scan_setname_" + g.name) }
            else { putString("scan_set_" + g.name, code); putString("scan_setname_" + g.name, name ?: code) }
            if (icon == null) remove("scan_seticon_" + g.name) else putString("scan_seticon_" + g.name, icon)
        }.apply()
    }
    fun changeScanFoil(v: Boolean) { scanFoil = v; prefs.edit().putBoolean("scan_foil", v).apply() }
    fun matchesScanSet(c: Card): Boolean = scanSet[c.game]?.first?.let {
        val code = it.substringAfter(':')   // One Piece usa «set:OP01» o «deck:ST01»
        c.setCode.equals(code, true) || c.number.startsWith("$code-", true)
    } ?: false

    /** Confirmación rápida: tocar una versión la añade al instante. */
    var quickConfirm by mutableStateOf(prefs.getBoolean("quickConfirm", false))
    fun changeQuickConfirm(v: Boolean) { quickConfirm = v; prefs.edit().putBoolean("quickConfirm", v).apply() }
    fun changeAutoAdd(v: Boolean) { autoAdd = v; prefs.edit().putBoolean("autoAdd", v).apply() }
    fun changeScanBinder(id: String) { scanBinder = id; prefs.edit().putString("scanBinder", id).apply() }

    // ------------------------------------------------------------ Datos
    val binders = mutableStateListOf<Binder>()
    val collection = mutableStateListOf<CollectionEntry>()
    val decks = mutableStateListOf<Deck>()

    /** Cartas escaneadas y confirmadas que aún no se han guardado en ninguna colección o lista. */
    val pending = mutableStateListOf<CollectionEntry>()
    /** Historial de importaciones de CSV (las últimas 30) para poder deshacerlas. */
    val imports = mutableStateListOf<ImportLog>()

    var refreshing by mutableStateOf<String?>(null)
        private set

    /** Ediciones ya descargadas, por juego (caché en memoria). */
    private val setsCache = mutableMapOf<Game, List<SetInfo>>()
    private val setsCacheAt = mutableMapOf<Game, Long>()

    /** Colecciones/sets del juego si se cargaron hace menos de 6 h; si no, null para volver a pedirlos. */
    fun cachedSets(g: Game): List<SetInfo>? =
        setsCache[g]?.takeIf { System.currentTimeMillis() - (setsCacheAt[g] ?: 0L) < 6 * 3_600_000L }

    fun storeSets(g: Game, list: List<SetInfo>) {
        setsCache[g] = list; setsCacheAt[g] = System.currentTimeMillis()
    }

    /** Sube cada vez que se vuelve a la app, para refrescar listas caducadas. */
    var resumeTick by mutableStateOf(0)
        private set
    val setCardsCache = mutableMapOf<String, List<Card>>()
    val search = SearchState()
    var collectionTabLists by mutableStateOf(false)

    /** Detalle del último cierre inesperado (se enseña una vez y se borra). */
    var lastCrash by mutableStateOf<String?>(null)

    fun clearCrash() { lastCrash = null; runCatching { java.io.File(getApplication<Application>().filesDir, "last_crash.txt").delete() } }

    init {
        CardTrader.init(app.filesDir)
        runCatching { java.io.File(app.filesDir, "last_crash.txt").takeIf { it.exists() }?.readText() }.getOrNull()?.let { lastCrash = it }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { load() }
            apply(loaded)
            // App vacía (primera vez o reinstalación): cargar sola la copia de Documentos/TCGScanner
            val restored = loaded.isEmpty() && tryAutoRestore()
            if (!restored && !autoBackupOn && !prefs.getBoolean("welcomed", false)) showWelcome = true
            if (autoBackupOn && !loaded.isEmpty() && !AutoBackup.exists()) save()
            ready = true
            // Primera vez que se abre esta build tras actualizar: enseñar las novedades
            val seen = prefs.getInt("lastSeenBuild", 0)
            prefs.edit().putInt("lastSeenBuild", Updater.currentBuild).apply()
            if (seen in 1 until Updater.currentBuild) whatsNew = Updater.changesSince(seen).ifEmpty { null }
            update = Updater.check()
        }
        prefetchCatalog(game)
        // Códigos de edición de Magic, para que el escáner no confunda palabras del texto con ediciones
        viewModelScope.launch {
            val codes = CardApi.mtgSetCodes()
            if (codes.isNotEmpty()) Parsers.knownMtgSets = codes
        }
    }

    /** Todo lo que se guarda (en el móvil y en la copia de seguridad). */
    class Data(
        val binders: List<Binder>, val collection: List<CollectionEntry>,
        val decks: List<Deck>, val pending: List<CollectionEntry>,
        val imports: List<ImportLog> = emptyList(),
    ) {
        fun isEmpty() = collection.isEmpty() && decks.isEmpty() && pending.isEmpty() && binders.size <= 1
    }

    private fun apply(d: Data) {
        binders.clear(); binders.addAll(d.binders)
        collection.clear(); collection.addAll(d.collection)
        decks.clear(); decks.addAll(d.decks)
        pending.clear(); pending.addAll(d.pending)
        imports.clear(); imports.addAll(d.imports)
        if (binders.none { it.id == Binder.MAIN }) binders.add(0, Binder(Binder.MAIN, "Colección general", 0))
        // Colecciones y listas antiguas (sin juego): se asignan al juego de la mayoría de sus cartas (vacías → Magic)
        for (i in binders.indices) {
            val b = binders[i]
            if (b.id == Binder.MAIN || b.game != null) continue
            val g = collection.filter { it.binderId == b.id }.groupingBy { it.card.game }.eachCount().maxByOrNull { it.value }?.key ?: Game.MTG
            binders[i] = b.copy(game = g.name)
        }
        // El abanico de la pantalla de carga se rehace siempre al cargar (por si se había borrado)
        runCatching { saveSplashCards() }
    }

    private fun parseData(o: JSONObject): Data {
        fun <T> arr(k: String, f: (JSONObject) -> T): List<T> = o.optJSONArray(k)?.let { a ->
            (0 until a.length()).mapNotNull { runCatching { f(a.getJSONObject(it)) }.getOrNull() }
        } ?: emptyList()
        return Data(
            arr("binders") { Binder.fromJson(it) }, arr("collection") { CollectionEntry.fromJson(it) },
            arr("decks") { Deck.fromJson(it) }, arr("pending") { CollectionEntry.fromJson(it) },
            arr("imports") { ImportLog.fromJson(it) },
        )
    }

    private fun dataJson(): JSONObject {
        val o = JSONObject()
        o.put("app", "TCGScanner"); o.put("savedAt", System.currentTimeMillis())
        o.put("binders", JSONArray().also { a -> binders.toList().forEach { a.put(it.toJson()) } })
        o.put("collection", JSONArray().also { a -> collection.toList().forEach { a.put(it.toJson()) } })
        o.put("decks", JSONArray().also { a -> decks.toList().forEach { a.put(it.toJson()) } })
        o.put("pending", JSONArray().also { a -> pending.toList().forEach { a.put(it.toJson()) } })
        o.put("imports", JSONArray().also { a -> imports.toList().forEach { a.put(it.toJson()) } })
        return o
    }

    // ------------------------------------------------------------ Actualizaciones

    /** Datos cargados (para quitar la pantalla de carga). */
    var ready by mutableStateOf(false)
        private set

    /** Novedades de la versión recién instalada (se enseñan una vez). */
    var whatsNew by mutableStateOf<List<Pair<Int, List<String>>>?>(null)

    var update by mutableStateOf<Updater.Update?>(null)
    var updateDismissed by mutableStateOf(false)

    private var lastUpdateCheck = 0L

    /** Al volver a la app: mirar si hay build nueva (como mucho cada 2 minutos). */
    fun checkUpdatesQuietly() {
        val now = System.currentTimeMillis()
        if (!ready || now - lastUpdateCheck < 120_000) return
        lastUpdateCheck = now
        viewModelScope.launch {
            val u = Updater.check() ?: return@launch
            if (u.build != update?.build) { update = u; updateDismissed = false }
        }
    }

    fun checkUpdates(onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            update = Updater.check()
            updateDismissed = false
            onResult(update != null)
        }
    }

    // ------------------------------------------------------------ Copia de seguridad automática

    /** Mensaje corto para mostrar al usuario (lo enseña la pantalla principal y se borra). */
    var message by mutableStateOf<String?>(null)

    /** Copia automática en Documentos/TCGScanner activa (hay permiso de archivos). */
    var autoBackupOn by mutableStateOf(AutoBackup.hasAccess(app))
        private set

    /** Carga la copia de Documentos/TCGScanner si la app está vacía. */
    private suspend fun tryAutoRestore(): Boolean {
        if (!AutoBackup.hasAccess(getApplication<Application>())) return false
        val data = withContext(Dispatchers.IO) {
            AutoBackup.read()?.let { runCatching { parseData(JSONObject(it)) }.getOrNull() }
        } ?: return false
        if (data.isEmpty()) return false
        apply(data)
        save()
        message = "Copia cargada: ${data.collection.sumOf { it.quantity }} cartas, ${data.decks.size} mazos"
        return true
    }

    /** Al volver a la app (p. ej. de dar el permiso), activar la copia y cargarla si hace falta. */
    fun onResume() {
        resumeTick++
        prefetchCatalog(game)
        viewModelScope.launch {
            val codes = CardApi.mtgSetCodes()   // ediciones nuevas de Magic para el escáner
            if (codes.isNotEmpty()) Parsers.knownMtgSets = codes
            checkBase(codes)                    // avisa si hay cartas nuevas que descargar
        }
        val had = autoBackupOn
        autoBackupOn = AutoBackup.hasAccess(getApplication<Application>())
        if (autoBackupOn && !had) {
            showWelcome = false
            prefs.edit().putBoolean("welcomed", true).apply()
            viewModelScope.launch {
                if (collection.isEmpty() && decks.isEmpty()) {
                    if (!tryAutoRestore()) { save(); message = "Copia automática activada en ${AutoBackup.FOLDER_LABEL}" }
                } else {
                    save(); message = "Copia automática activada en ${AutoBackup.FOLDER_LABEL}"
                }
            }
        }
    }

    var showWelcome by mutableStateOf(false)
    private var backupUri: Uri? = prefs.getString("backupUri", null)?.let { Uri.parse(it) }
    var backupFolder by mutableStateOf(backupUri?.let { folderLabel(it) })
        private set
    var lastBackup by mutableStateOf(prefs.getLong("lastBackup", 0L))
        private set

    private fun folderLabel(u: Uri) = runCatching {
        DocumentFile.fromTreeUri(getApplication<Application>(), u)?.name
    }.getOrNull() ?: u.lastPathSegment?.substringAfterLast(':') ?: "carpeta"

    private fun backupFile(create: Boolean): DocumentFile? {
        val tree = DocumentFile.fromTreeUri(getApplication<Application>(), backupUri ?: return null) ?: return null
        return tree.findFile(BACKUP_NAME) ?: if (create) tree.createFile("application/json", BACKUP_NAME) else null
    }

    /**
     * Elige la carpeta de la copia. Si ya hay una copia allí y la app está vacía (o [restore] es true),
     * se carga. Devuelve un mensaje para el usuario.
     */
    suspend fun setBackupFolder(uri: Uri, restore: Boolean): String {
        val ctx = getApplication<Application>()
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        backupUri = uri
        prefs.edit().putString("backupUri", uri.toString()).putBoolean("welcomed", true).apply()
        backupFolder = folderLabel(uri)
        showWelcome = false
        val existing = withContext(Dispatchers.IO) { backupFile(false) }
        if (existing != null && (restore || collection.isEmpty())) {
            val data = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(existing.uri)?.use { parseData(JSONObject(it.reader().readText())) }
                }.getOrNull()
            }
            if (data != null) {
                apply(data)
                save()
                return "Copia cargada: ${data.collection.sumOf { it.quantity }} cartas, ${data.decks.size} mazos"
            }
            return "No se ha podido leer la copia de esa carpeta"
        }
        save()
        return "Copia automática activada en «${backupFolder}»"
    }

    fun dismissWelcome() {
        showWelcome = false
        prefs.edit().putBoolean("welcomed", true).apply()
    }

    private fun writeBackup(json: String) {
        if (AutoBackup.hasAccess(getApplication<Application>()) && AutoBackup.write(json)) {
            val now = System.currentTimeMillis()
            prefs.edit().putLong("lastBackup", now).apply()
            viewModelScope.launch { lastBackup = now }
        }
        if (backupUri == null) return
        runCatching {
            val f = backupFile(true) ?: return
            getApplication<Application>().contentResolver.openOutputStream(f.uri, "wt")?.use { it.write(json.toByteArray()) }
            val now = System.currentTimeMillis()
            prefs.edit().putLong("lastBackup", now).apply()
            viewModelScope.launch { lastBackup = now }
        }
    }

    // ------------------------------------------------------------ Importar CSV (formato Cardmarket)

    var importing by mutableStateOf<String?>(null)
        private set

    /** CSV recibido de otra app: (nombre del archivo, contenido). */
    var incoming by mutableStateOf<Pair<String, String>?>(null)

    /** CSV de un mazo (formato Cardmarket; en "comment" va Banquillo/Comandante). */
    fun deckCsv(d: Deck): String = csvFor(d.cards.map {
        CollectionEntry(it.card, it.quantity, false, 0L, "", null, "English", "NM",
            comment = if (it.board == Board.MAIN) "" else it.board.label)
    })

    /** Importa un CSV como mazo (nuevo si [deckId] es null). */
    fun importCsvToDeck(text: String, deckId: String?, newName: String, format: String?, done: (String) -> Unit) {
        viewModelScope.launch {
            val rows = CsvImport.parse(text)
            var id = deckId
            var ok = 0
            val failed = mutableListOf<String>()
            rows.forEachIndexed { i, r ->
                importing = "Importando ${i + 1}/${rows.size}…"
                val card = CsvImport.resolve(r)
                if (card == null) { failed += r.name.ifBlank { r.cn }; return@forEachIndexed }
                if (id == null) id = addDeck(newName, card.game, format ?: formatsFor(card.game).first()).id
                val board = Board.entries.firstOrNull { it.label.equals(r.comment, true) } ?: Board.MAIN
                addToDeck(id!!, card, r.quantity, board)
                ok++
            }
            importing = null
            done("$ok cartas importadas" + if (failed.isEmpty()) "" else ". No encontradas (${failed.size}): " + failed.take(5).joinToString(", "))
        }
    }

    /** Importa un CSV con las columnas de Cardmarket en la colección o lista indicada. */
    fun importCsv(text: String, binderId: String, done: (String) -> Unit) {
        viewModelScope.launch {
            val rows = CsvImport.parse(text)
            var ok = 0
            val failed = mutableListOf<String>()
            val added = mutableListOf<Pair<String, Int>>()
            rows.forEachIndexed { i, r ->
                importing = "Importando ${i + 1}/${rows.size}…"
                val card = CsvImport.resolve(r)
                if (card == null) failed += r.name.ifBlank { r.cn }
                else {
                    val entry = CollectionEntry(
                        card, r.quantity, r.foil, 0L, binderId, null,
                        r.language.ifBlank { "English" }, r.condition.ifBlank { "NM" },
                        r.signed, r.comment, r.buyPrice,
                    )
                    addEntry(entry)
                    added += entry.id to entry.quantity
                    ok++
                }
            }
            importing = null
            if (added.isNotEmpty()) {
                imports.add(0, ImportLog(java.util.UUID.randomUUID().toString(), System.currentTimeMillis(), binderId, "CSV", added))
                while (imports.size > 30) imports.removeAt(imports.lastIndex)
                save()
            }
            done(
                "$ok cartas importadas" + (if (ok > 0) " (puedes deshacerlo en el menú ⋮ › Historial de importaciones)" else "") + if (failed.isEmpty()) "" else
                    ". No encontradas (${failed.size}): " + failed.take(5).joinToString(", ") + if (failed.size > 5) "…" else ""
            )
        }
    }

    /** Quita de la colección lo que sumó esa importación. Devuelve un resumen. */
    fun undoImport(log: ImportLog): String {
        var removed = 0
        var missing = 0
        for ((id, q) in log.items) {
            val idx = collection.indexOfFirst { it.id == id }
            if (idx < 0) { missing++; continue }
            val e = collection[idx]
            if (e.quantity <= q) collection.removeAt(idx) else collection[idx] = e.copy(quantity = e.quantity - q)
            removed++
        }
        imports.remove(log)
        save()
        return "Importación deshecha: $removed cartas" + if (missing > 0) ". $missing ya no estaban (las habías cambiado o borrado)" else ""
    }

    /** Cada colección y lista es de un juego; la colección general se ve en todos (con las cartas de ese juego). */
    fun binderIn(b: Binder, g: Game = game) = b.game == null || b.game == g.name
    fun collectionsFor(g: Game) = binders.filter { !it.isList && binderIn(it, g) }
    fun listsFor(g: Game) = binders.filter { it.isList && binderIn(it, g) }
    val collections get() = collectionsFor(game)
    val lists get() = listsFor(game)
    /** Cartas (no de listas) del juego elegido. */
    val ownedHere get() = owned.filter { it.card.game == game }
    /** Cartas de una colección o lista; en la general, solo las del juego elegido. */
    fun entriesIn(b: Binder) = collection.filter { it.binderId == b.id && (b.game != null || it.card.game == game) }
    fun isList(binderId: String) = binders.firstOrNull { it.id == binderId }?.isList == true
    fun isLocked(binderId: String) = binders.firstOrNull { it.id == binderId }?.locked == true

    /** Entradas que cuentan para el valor de la colección (las listas no cuentan). */
    val owned get() = collection.filter { !isList(it.binderId) }

    fun binderName(id: String) = binders.firstOrNull { it.id == id }?.name ?: "Colección general"

    // ------------------------------------------------------------ Colección

    fun add(
        card: Card, foil: Boolean, qty: Int = 1, binderId: String = Binder.MAIN,
        language: String = "English", condition: String = "NM",
    ) = addEntry(CollectionEntry(card, qty, foil, System.currentTimeMillis(), binderId, null, language, condition))

    fun addEntry(e: CollectionEntry) {
        val price = if (e.foil) (e.card.foilPrice ?: e.card.price) else e.card.price
        val entry = e.copy(addedAt = System.currentTimeMillis(), addedPrice = e.addedPrice ?: price)
        val idx = collection.indexOfFirst { it.id == entry.id }
        if (idx >= 0) {
            val old = collection[idx]
            collection[idx] = old.copy(quantity = old.quantity + entry.quantity, card = entry.card)
        } else {
            collection.add(0, entry)
        }
        save()
    }

    /** Sustituye una entrada por su versión editada (idioma, estado, cantidad, precio de compra...). */
    fun updateEntry(old: CollectionEntry, new: CollectionEntry) {
        if (isLocked(old.binderId) && (new.quantity <= 0 || new.binderId != old.binderId)) return
        collection.removeAll { it.id == old.id }
        if (new.quantity <= 0) { save(); return }
        val idx = collection.indexOfFirst { it.id == new.id }
        if (idx >= 0) collection[idx] = collection[idx].copy(quantity = collection[idx].quantity + new.quantity)
        else collection.add(0, new)
        save()
    }

    // ------------------------------------------------------------ Escaneo pendiente de guardar

    fun addPending(e: CollectionEntry) {
        val entry = e.copy(binderId = "", addedAt = System.currentTimeMillis())
        val idx = pending.indexOfFirst { it.id == entry.id }
        if (idx >= 0) {
            val old = pending.removeAt(idx)
            pending.add(0, old.copy(quantity = old.quantity + entry.quantity))
        } else pending.add(0, entry)
        save()
        if (ctPriceRef) applyZeroPrices(listOf(entry.card))
    }

    /** Quita del lote escaneado las cartas ya subidas (a CardTrader, por ejemplo). */
    fun removePending(done: List<CollectionEntry>) {
        val ids = done.map { it.id }.toSet()
        pending.removeAll { it.id in ids }
        save()
    }

    fun updatePending(old: CollectionEntry, new: CollectionEntry) {
        val i = pending.indexOfFirst { it.id == old.id }
        if (i < 0) return
        pending.removeAt(i)
        if (new.quantity > 0) {
            val n = new.copy(binderId = "")
            // Si al cambiar versión/idioma coincide con otra del lote, se juntan
            val j = pending.indexOfFirst { it.id == n.id }
            if (j >= 0) pending[j] = pending[j].copy(quantity = pending[j].quantity + n.quantity)
            else pending.add(i.coerceAtMost(pending.size), n)
        }
        save()
    }

    fun undoLastPending() { if (pending.isNotEmpty()) { pending.removeAt(0); save() } }
    fun clearPending() { pending.clear(); save() }

    /** Guarda todas las cartas escaneadas en la colección o lista indicada. */
    fun savePending(binderId: String): Int {
        val n = pending.sumOf { it.quantity }
        pending.toList().reversed().forEach { addEntry(it.copy(binderId = binderId, addedPrice = null)) }
        pending.clear()
        save()
        return n
    }

    fun changeQuantity(entry: CollectionEntry, delta: Int) {
        val idx = collection.indexOfFirst { it.id == entry.id }
        if (idx < 0) return
        val q = collection[idx].quantity + delta
        if (q <= 0 && isLocked(collection[idx].binderId)) return
        if (q <= 0) collection.removeAt(idx) else collection[idx] = collection[idx].copy(quantity = q)
        save()
    }

    fun remove(entry: CollectionEntry) {
        if (isLocked(entry.binderId)) return
        collection.removeAll { it.id == entry.id }
        save()
    }

    /** Quita varias cartas de golpe (por su id de entrada). */
    fun removeEntries(ids: Set<String>) {
        collection.removeAll { it.id in ids && !isLocked(it.binderId) }
        save()
    }

    fun moveEntries(ids: Set<String>, toBinder: String) {
        collection.filter { it.id in ids && !isLocked(it.binderId) }.forEach { move(it, toBinder) }
    }

    fun move(entry: CollectionEntry, toBinder: String) {
        if (entry.binderId == toBinder || isLocked(entry.binderId)) return
        collection.removeAll { it.id == entry.id }
        val moved = entry.copy(binderId = toBinder)
        val idx = collection.indexOfFirst { it.id == moved.id }
        if (idx >= 0) collection[idx] = collection[idx].copy(quantity = collection[idx].quantity + moved.quantity)
        else collection.add(0, moved)
        save()
    }

    fun entriesOf(binderId: String?) = when {
        binderId == null -> collection.toList()
        else -> binders.firstOrNull { it.id == binderId }?.let { entriesIn(it) } ?: collection.filter { it.binderId == binderId }
    }

    fun ownedCount(card: Card) = owned.filter { it.card.key == card.key }.sumOf { it.quantity }

    // ------------------------------------------------------------ Carpetas

    fun addBinder(name: String, isList: Boolean = false, inGame: Game = game): Binder {
        val b = Binder.new(name.ifBlank { if (isList) "Lista" else "Colección" }, binders.size % BINDER_COLORS.size, isList, inGame)
        binders.add(b); save(); return b
    }

    fun recolorBinder(id: String, color: Int) {
        val i = binders.indexOfFirst { it.id == id }
        if (i >= 0) { binders[i] = binders[i].copy(color = color); save() }
    }

    fun renameBinder(id: String, name: String) {
        val i = binders.indexOfFirst { it.id == id }
        if (i >= 0) { binders[i] = binders[i].copy(name = name); save() }
    }

    /** Borra la colección (sus cartas pasan a la general) o la lista (con sus cartas). */
    fun setLocked(id: String, locked: Boolean) {
        val i = binders.indexOfFirst { it.id == id }
        if (i >= 0) { binders[i] = binders[i].copy(locked = locked); save() }
    }

    fun deleteBinder(id: String) {
        if (id == Binder.MAIN || isLocked(id)) return
        if (isList(id)) collection.removeAll { it.binderId == id }
        else collection.filter { it.binderId == id }.forEach { move(it, Binder.MAIN) }
        binders.removeAll { it.id == id }
        if (scanBinder == id) changeScanBinder(Binder.MAIN)
        save()
    }

    // ------------------------------------------------------------ Mazos

    fun addDeck(name: String, game: Game, format: String): Deck {
        val d = Deck(UUID.randomUUID().toString(), name.ifBlank { "Mazo nuevo" }, game, format)
        decks.add(0, d); save(); return d
    }

    /** Crea un mazo ya con sus cartas (un solo guardado, p. ej. al importar un precon). */
    fun addDeckWithCards(name: String, game: Game, format: String, cards: List<DeckCard>): Deck {
        val merged = cards.groupBy { it.id }.map { (_, g) -> g.first().copy(quantity = g.sumOf { it.quantity }) }
        val d = Deck(UUID.randomUUID().toString(), name.ifBlank { "Mazo nuevo" }, game, format, merged)
        decks.add(0, d); save(); return d
    }

    fun deck(id: String) = decks.firstOrNull { it.id == id }

    /** Las cartas de un mazo como filas de colección (para exportar o pasarlas a una colección o lista). */
    fun deckEntries(d: Deck, includeSide: Boolean = true, binderId: String = ""): List<CollectionEntry> =
        d.cards.filter { includeSide || it.board != Board.SIDE }.map {
            CollectionEntry(it.card, it.quantity, false, System.currentTimeMillis(), binderId, null, lastLanguage(d.game), lastCondition())
        }

    /** Copia las cartas del mazo a una colección o lista (un solo guardado). Devuelve cuántas cartas. */
    /** Devuelve a su colección o lista una carta que se había subido a CardTrader (al deshacer la subida). */
    fun restoreFromCardTrader(card: Card, qty: Int, foil: Boolean, binderId: String, language: String, condition: String) {
        val bid = if (binderId.isNotBlank() && binders.any { it.id == binderId }) binderId else Binder.MAIN
        val entry = CollectionEntry(card, qty, foil, System.currentTimeMillis(), bid, card.price, language, condition)
        val idx = collection.indexOfFirst { it.id == entry.id }
        if (idx >= 0) collection[idx] = collection[idx].copy(quantity = collection[idx].quantity + qty) else collection.add(0, entry)
        save()
    }

    /** Añade varias cartas (1 de cada) a una colección o lista. */
    fun addCardsToBinder(cards: List<Card>, binderId: String, foil: Boolean, language: String, condition: String): Int {
        if (isLocked(binderId)) return 0
        for (c in cards) {
            val entry = CollectionEntry(c, 1, foil, System.currentTimeMillis(), binderId, c.price, language, condition)
            val idx = collection.indexOfFirst { it.id == entry.id }
            if (idx >= 0) collection[idx] = collection[idx].copy(quantity = collection[idx].quantity + 1)
            else collection.add(0, entry)
        }
        save()
        return cards.size
    }

    fun deckToBinder(d: Deck, binderId: String, includeSide: Boolean): Int {
        val rows = deckEntries(d, includeSide, binderId)
        for (e in rows) {
            val price = e.card.price
            val entry = e.copy(addedPrice = price)
            val idx = collection.indexOfFirst { it.id == entry.id }
            if (idx >= 0) collection[idx] = collection[idx].copy(quantity = collection[idx].quantity + entry.quantity)
            else collection.add(0, entry)
        }
        save()
        return rows.sumOf { it.quantity }
    }

    private fun updateDeck(id: String, f: (Deck) -> Deck) {
        val i = decks.indexOfFirst { it.id == id }
        if (i >= 0) { decks[i] = f(decks[i]); save() }
    }

    fun renameDeck(id: String, name: String) = updateDeck(id) { it.copy(name = name) }
    fun deleteDeck(id: String) { decks.removeAll { it.id == id }; save() }

    fun addToDeck(id: String, card: Card, qty: Int = 1, board: Board = Board.MAIN) = updateDeck(id) { d ->
        val dc = DeckCard(card, qty, board)
        val existing = d.cards.indexOfFirst { it.id == dc.id }
        val cards = d.cards.toMutableList()
        if (existing >= 0) cards[existing] = cards[existing].copy(quantity = cards[existing].quantity + qty)
        else cards.add(dc)
        d.copy(cards = cards)
    }

    fun changeDeckQuantity(id: String, dc: DeckCard, delta: Int) = updateDeck(id) { d ->
        d.copy(cards = d.cards.mapNotNull {
            if (it.id != dc.id) it else (it.quantity + delta).takeIf { q -> q > 0 }?.let { q -> it.copy(quantity = q) }
        })
    }

    fun moveDeckCard(id: String, dc: DeckCard, board: Board) = updateDeck(id) { d ->
        d.copy(cards = d.cards.map { if (it.id == dc.id) it.copy(board = board) else it })
    }

    fun deckAsText(d: Deck): String = buildString {
        for (b in Board.entries) {
            val list = d.cards.filter { it.board == b }
            if (list.isEmpty()) continue
            if (b != Board.MAIN) append("\n").append(b.label).append("\n")
            list.forEach { append(it.quantity).append(' ').append(it.card.oracleName.ifBlank { it.card.name }).append('\n') }
        }
    }

    // ------------------------------------------------------------ Precios

    /** Vuelve a pedir el precio de todas las cartas (colección y mazos). */
    fun refreshPrices() {
        if (refreshing != null) return
        viewModelScope.launch {
            val unique = (collection.map { it.card } + pending.map { it.card } + decks.flatMap { d -> d.cards.map { it.card } })
                .distinctBy { it.key }
            val fresh = mutableMapOf<String, Card>()
            unique.forEachIndexed { i, c ->
                refreshing = "Actualizando precios ${i + 1}/${unique.size}"
                CardApi.refresh(c)?.let { fresh[c.key] = it }
                delay(if (c.game == Game.MTG) 110 else 50)
            }
            for (i in collection.indices) fresh[collection[i].card.key]?.let { collection[i] = collection[i].copy(card = it) }
            for (i in pending.indices) fresh[pending[i].card.key]?.let { pending[i] = pending[i].copy(card = it) }
            for (i in decks.indices) {
                val d = decks[i]
                decks[i] = d.copy(cards = d.cards.map { dc -> fresh[dc.card.key]?.let { dc.copy(card = it) } ?: dc })
            }
            refreshing = null
            save()
            if (ctPriceRef) applyZeroPrices(allCards())
        }
    }

    // ------------------------------------------------------------ Disco

    private fun load(): Data = try {
        if (dataFile.exists()) {
            parseData(JSONObject(dataFile.readText()))
        } else if (file.exists()) {
            // Migración desde la versión 1
            val a = JSONArray(file.readText())
            val entries = (0 until a.length()).mapNotNull { runCatching { CollectionEntry.fromJson(a.getJSONObject(it)) }.getOrNull() }
            Data(emptyList(), entries, emptyList(), emptyList())
        } else Data(emptyList(), emptyList(), emptyList(), emptyList())
    } catch (e: Exception) {
        Data(emptyList(), emptyList(), emptyList(), emptyList())
    }

    private var splashLogged = false

    /** Guarda las imágenes de las cartas más valiosas de cada juego para el abanico de la pantalla de carga. */
    private fun saveSplashCards() {
        // Primero la colección; si está vacía o tiene pocas cartas con imagen, también el lote escaneado y los mazos
        val all = collection.map { it.card } + pending.map { it.card } + decks.flatMap { d -> d.cards.map { it.card } }
        val withImg = all.filter { !it.imageUrl.isNullOrBlank() && it.game in Game.visible }
            .distinctBy { it.imageUrl }.sortedByDescending { it.price ?: 0.0 }
        val picks = withImg.distinctBy { it.game }.toMutableList()
        for (c in withImg) { if (picks.size >= 5) break; if (picks.none { it.imageUrl == c.imageUrl }) picks += c }
        val urls = picks.take(5).map { it.imageUrl.orEmpty() }
        if (urls.isEmpty() && !splashLogged.also { splashLogged = true }) AppLog.i("app", "Abanico de la pantalla de carga: no hay cartas con imagen en la colección, el lote ni los mazos")
        prefs.edit().putString("splash_cards", urls.joinToString("\n")).apply()
        if (urls.isNotEmpty()) SplashCards.save(getApplication(), urls)
    }

    private fun save() {
        saveSplashCards()
        val json = dataJson().toString()
        viewModelScope.launch(Dispatchers.IO) {
            synchronized(this@AppViewModel) {
                val tmp = File(dataFile.parentFile, "data_v2.json.tmp")
                tmp.writeText(json)
                tmp.renameTo(dataFile)
                writeBackup(json)
            }
        }
    }

    /**
     * CSV en formato Cardmarket:
     * cardmarketId,quantity,name,set,setCode,cn,condition,language,isSigned,price,comment,buyPrice
     * [binderId] = null exporta todas las colecciones (no las listas).
     */
    fun exportCsv(out: OutputStream, binderId: String? = null) {
        val rows = if (binderId == null) owned else collection.filter { it.binderId == binderId }
        out.write(csvFor(rows).toByteArray(Charsets.UTF_8))
    }

    /**
     * CSV para importar en CardTrader: sin cabecera (la leería como una carta), sin cn
     * (CardTrader rechaza sufijos como "217p") y con el precio en euros con punto decimal.
     * Columnas: cardmarketId,quantity,name,condition,language,price
     */
    fun exportCardTrader(out: OutputStream, binderId: String? = null) {
        val rows = if (binderId == null) owned else collection.filter { it.binderId == binderId }
        val sb = StringBuilder()
        for (e in rows) {
            val c = e.card
            sb.append(listOf(
                c.cardmarketId?.toString() ?: "",
                e.quantity.toString(),
                c.cmName.ifBlank { c.oracleName.ifBlank { c.name } },
                e.condition,
                e.language,
                e.unitPrice?.let { String.format(Locale.US, "%.2f", it) } ?: "",
            ).joinToString(",") { csv(it) })
            sb.append('\n')
        }
        out.write(sb.toString().toByteArray(Charsets.UTF_8))
    }

    fun csvFor(rows: List<CollectionEntry>): String {
        val sb = StringBuilder("cardmarketId,quantity,name,set,setCode,cn,condition,language,isSigned,price,comment,buyPrice\n")
        fun num(d: Double?) = d?.let { String.format(Locale.US, "%.2f", it) } ?: ""
        for (e in rows) {
            val c = e.card
            sb.append(listOf(
                c.cardmarketId?.toString() ?: "",
                e.quantity.toString(),
                c.cmName.ifBlank { c.oracleName.ifBlank { c.name } },
                c.setName,
                c.setCode,
                c.number,
                e.condition,
                e.language,
                if (e.signed) "true" else "",
                num(e.unitPrice),
                e.comment,
                num(e.buyPrice),
            ).joinToString(",") { csv(it) })
            sb.append('\n')
        }
        return sb.toString()
    }

    private fun csv(s: String) =
        if (s.contains(',') || s.contains('"') || s.contains('\n')) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
