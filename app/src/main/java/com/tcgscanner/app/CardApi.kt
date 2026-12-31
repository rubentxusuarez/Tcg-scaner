package com.tcgscanner.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Fuentes de datos (todas gratuitas y sin clave):
 *  - Magic:      Scryfall           https://scryfall.com/docs/api
 *  - One Piece:  OPTCG API          https://optcgapi.com
 *  - Lorcana:    Lorcast            https://lorcast.com
 *  - Riftbound:  Riftcodex          https://riftcodex.com
 *  - DB Fusion:  lista oficial de Bandai (dbs-cardgame.com)
 */
object CardApi {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Para descargas grandes (base de cartas): sin límite de tiempo total. */
    val downloadClient: OkHttpClient = client.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()

    fun httpGet(url: String): String? = get(url)
    fun mtgCardFrom(o: JSONObject): Card = mtgCard(o)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Para servidores con copia en GitHub: si no conectan en unos segundos, se usa la copia. */
    private val quickClient: OkHttpClient by lazy { client.newBuilder().connectTimeout(6, TimeUnit.SECONDS).build() }

    /** GET y devuelve el cuerpo, o null si no es 2xx. MTGJSON y Riftcodex tienen plan B (copia en GitHub). */
    private fun get(url: String): String? {
        if (!Mirror.handles(url)) return direct(url, client)
        val r = runCatching { direct(url, quickClient) }
        r.getOrNull()?.let { return it }
        Mirror.get(url)?.let { return it }
        r.exceptionOrNull()?.let { throw it }
        return null
    }

    private fun direct(url: String, http: OkHttpClient): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "TCGScanner/2.0 (Android)")
            .header("Accept", "application/json, text/html;q=0.9, */*;q=0.8")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
        }
    }

    private fun getJson(url: String): Any? {
        val body = get(url) ?: return null
        return try {
            JSONTokener(body).nextValue()
        } catch (e: Exception) {
            null
        }
    }

    private fun JSONArray?.objects(limit: Int = Int.MAX_VALUE): List<JSONObject> {
        if (this == null) return emptyList()
        return (0 until minOf(length(), limit)).mapNotNull { optJSONObject(it) }
    }

    private suspend fun <T> io(default: T, block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: Exception) {
            default
        }
    }

    // ================================================================ Cardmarket

    private val setsMemo = java.util.concurrent.ConcurrentHashMap<Game, List<SetInfo>>()

    private fun releaseOf(c: Card): String? {
        if (c.game != Game.LORCANA && c.game != Game.RIFTBOUND) return null
        val sets = setsMemo.getOrPut(c.game) {
            (if (c.game == Game.LORCANA) lorcanaSets() else riftboundSets()).ifEmpty { return null }
        }
        return sets.firstOrNull { it.code.equals(c.setCode, ignoreCase = true) }?.released?.ifBlank { null }
    }

    /** Añade id, versión y precio de Cardmarket (no hace nada en Magic). */
    private fun cm(cards: List<Card>): List<Card> =
        if (cards.isEmpty() || cards.first().game == Game.MTG) cards
        else Cardmarket.enrich(cards) { releaseOf(it) }

    // ================================================================ Público

    /** Resuelve lo que ha leído el escáner. Lista vacía = no encontrada. */
    suspend fun lookup(q: ScanQuery): List<Card> = io(emptyList()) {
        val t0 = System.nanoTime()
        MtgLocal.hit = false
        val r = cm(lookupBlocking(q))
        if (r.isNotEmpty() && r.first().game == Game.MTG) {
            MtgLocal.lastMs = (System.nanoTime() - t0) / 1_000_000
            MtgLocal.lastLocal = MtgLocal.hit
        }
        AppLog.i("escaneo", "${q.game.short} ${q.key} → ${r.size} resultado(s) en ${(System.nanoTime() - t0) / 1_000_000} ms" +
            (if (q.game == Game.MTG) (if (MtgLocal.hit) " (base local)" else " (internet)") else ""))
        r
    }

    private fun lookupBlocking(q: ScanQuery): List<Card> = when (q) {
        is ScanQuery.ByCode -> when (q.game) {
            Game.MTG -> mtgByCode(q.set, q.number, q.lang)
            Game.ONE_PIECE -> if (q.code == DON_CODE) Cardmarket.donCards()
                else GamesLocal.byCode(Game.ONE_PIECE, q.code).ifEmpty { onePieceByCode(q.code) }
            Game.LORCANA -> GamesLocal.byCode(Game.LORCANA, q.number, q.set).ifEmpty { lorcanaByCode(q.set, q.number) }
            Game.RIFTBOUND -> GamesLocal.byCode(Game.RIFTBOUND, q.code).ifEmpty { riftboundByCode(q.code) }
            Game.DBFW -> dbfwByCode(q.code)
            Game.PALWORLD -> CardTrader.palworldByCode(q.code).ifEmpty { GamesLocal.byCode(Game.PALWORLD, q.code) }
            Game.POKEMON -> GamesLocal.pokemonByCode(q.set, q.number, q.code.substringAfter('/', ""))
                .let { local -> if (local.isEmpty()) emptyList() else pkFull(local.take(6)) }
                .ifEmpty { pokemonByCode(q.set, q.number, q.code.substringAfter('/', "")) }
        }
        is ScanQuery.ByName -> searchByName(q.game, q.name, fuzzy = true)
    }

    /** Búsqueda manual: acepta códigos o nombres. */
    suspend fun search(game: Game, text: String): List<Card> = io(emptyList()) {
        val typed = Parsers.parseTyped(game, text)
        val byCode = if (typed != null) lookupBlocking(typed) else emptyList()
        cm(byCode.ifEmpty { searchByName(game, text.trim(), fuzzy = false) })
    }

    /** Ediciones de un juego, de la más nueva a la más antigua. */
    suspend fun sets(game: Game): List<SetInfo> = io(emptyList()) {
        when (game) {
            Game.MTG -> mtgSets()
            Game.ONE_PIECE -> onePieceSets()
            Game.LORCANA -> lorcanaSets()
            Game.RIFTBOUND -> riftboundSets()
            Game.DBFW -> emptyList()
            Game.POKEMON -> pokemonSets()
            Game.PALWORLD -> CardTrader.palworldSets()
        }
    }

    /** Cartas de una edición tal cual vienen de la API (sin datos de Cardmarket), para la base local. */
    suspend fun rawSetCards(set: SetInfo): List<Card> = io(emptyList()) {
        when (set.game) {
            Game.ONE_PIECE -> onePieceSetCards(set.code)
            Game.LORCANA -> (getJson("https://api.lorcast.com/v0/sets/${enc(set.code)}/cards") as? JSONArray)
                .objects().map { lorcanaCard(it) }
            Game.RIFTBOUND -> riftboundPaged("https://api.riftcodex.com/cards?set_id=${enc(set.code)}&sort=collector_number&size=100", 6)
            Game.POKEMON -> pokemonSetCardsBrief(set.code)
            Game.PALWORLD -> CardTrader.palworldSetCards(set.code, withPrices = false)
            else -> emptyList()
        }
    }

    suspend fun setCards(set: SetInfo): List<Card> = io(emptyList()) {
        cm(when (set.game) {
            Game.MTG -> mtgPaged("https://api.scryfall.com/cards/search?q=${enc("e:" + set.code)}&unique=prints&order=set", 25)
            Game.ONE_PIECE -> onePieceSetCards(set.code)
            Game.LORCANA -> (getJson("https://api.lorcast.com/v0/sets/${enc(set.code)}/cards") as? JSONArray)
                .objects().map { lorcanaCard(it) }
            Game.RIFTBOUND -> riftboundPaged("https://api.riftcodex.com/cards?set_id=${enc(set.code)}&sort=collector_number&size=100", 6)
            Game.DBFW -> emptyList()
            Game.POKEMON -> pokemonSetCards(set.code)
            Game.PALWORLD -> CardTrader.palworldSetCards(set.code)
        })
    }

    /** Cartas concretas de una edición de Magic por número (p. ej. las de un drop de Secret Lair). Primero la base local. */
    suspend fun mtgByNumbers(set: String, numbers: Collection<String>): List<Card> = io(emptyList()) {
        val out = mutableListOf<Card>()
        val missing = mutableListOf<String>()
        for (n in numbers) MtgLocal.byCode(set, n)?.let { out += it } ?: missing.add(n)
        for (chunk in missing.chunked(30)) {
            val q = "set:${set.lowercase()} (" + chunk.joinToString(" or ") { "cn:\"$it\"" } + ")"
            out += mtgPaged("https://api.scryfall.com/cards/search?q=${enc(q)}&unique=prints&order=set", 3)
        }
        cm(out.distinctBy { it.key })
    }

    /** Todas las impresiones/versiones de la misma carta. */
    suspend fun versions(card: Card): List<Card> = io(listOf(card)) {
        val name = card.oracleName.ifBlank { card.name }
        val found = cm(when (card.game) {
            Game.MTG -> mtgPaged(
                "https://api.scryfall.com/cards/search?q=${enc("!\"$name\"")}&unique=prints&order=released", 3,
            )
            Game.ONE_PIECE -> if (card.number.isBlank()) listOf(card) else onePieceByCode(card.number)
            Game.LORCANA -> lorcanaSearch(name).filter { (it.oracleName.ifBlank { it.name }) == name }
            Game.RIFTBOUND -> riftboundList(getJson("https://api.riftcodex.com/cards/name?exact=${enc(name)}&size=50"))
            Game.DBFW -> dbfwByCode(card.number)
            Game.POKEMON -> pokemonSearch(name, 0).filter { it.name.equals(name, true) }.take(40).let { pkFull(it) }
                .let { l -> if (l.none { it.key == card.key }) pkFull(listOf(card)) + l else l }
            Game.PALWORLD -> CardTrader.palworldSearch(name).filter { it.name.equals(name, true) }.ifEmpty { listOf(card) }
        })
        val all = (found + Cardmarket.extraVersions(card, found + card)).distinctBy { it.key }
        // La carta de partida siempre la primera
        listOf(all.firstOrNull { it.key == card.key } ?: card) + all.filter { it.key != card.key }
    }

    /** Legalidades y reglas (solo hay datos completos para Magic). */
    suspend fun extras(card: Card): CardExtras = io(CardExtras()) {
        if (card.game != Game.MTG || card.apiId.isBlank()) return@io CardExtras()
        val o = getJson("https://api.scryfall.com/cards/${enc(card.apiId)}") as? JSONObject
        val leg = o?.optJSONObject("legalities")
        val legalities = MTG_FORMATS.mapNotNull { (key, label) ->
            leg?.optStringOrNull(key)?.let { label to it }
        }
        val rulingsJson = getJson("https://api.scryfall.com/cards/${enc(card.apiId)}/rulings") as? JSONObject
        val rulings = rulingsJson?.optJSONArray("data").objects().map {
            Ruling(it.optString("published_at"), it.optString("comment"))
        }
        CardExtras(legalities, rulings)
    }

    /** Vuelve a descargar la carta para tener el precio al día. */
    suspend fun refresh(card: Card): Card? = io(null) {
        if (card.key.contains(":cm")) {
            // Versión que solo existe en Cardmarket: basta con actualizar su precio
            return@io Cardmarket.extraVersions(card.copy(cardmarketId = null), emptyList())
                .firstOrNull { it.cardmarketId == card.cardmarketId }?.let { card.copy(prices = it.prices) }
        }
        val fresh = when (card.game) {
            Game.MTG -> (getJson("https://api.scryfall.com/cards/${enc(card.apiId)}") as? JSONObject)?.let { mtgCard(it) }
            Game.LORCANA -> lorcanaByCode(card.setCode, card.number).firstOrNull()
            Game.ONE_PIECE -> onePieceByCode(card.number).firstOrNull { it.key == card.key }
            Game.RIFTBOUND -> riftboundByCode(card.number).firstOrNull { it.key == card.key }
            Game.DBFW -> dbfwByCode(card.number).firstOrNull()
            Game.POKEMON -> pokemonCardById(card.apiId)
            Game.PALWORLD -> CardTrader.palworldRefresh(card)
        } ?: return@io null
        cm(listOf(fresh)).first()
    }

    private fun searchByName(game: Game, name: String, fuzzy: Boolean): List<Card> = when (game) {
        Game.MTG -> if (fuzzy) mtgFuzzy(name) else mtgSearch(name)
        Game.LORCANA -> lorcanaSearch(name)
        Game.RIFTBOUND -> riftboundList(getJson("https://api.riftcodex.com/cards/name?fuzzy=${enc(name)}&size=50"))
        // Sus APIs solo buscan por código: el nombre se busca en el catálogo de Cardmarket
        Game.ONE_PIECE, Game.DBFW -> Cardmarket.searchByName(game, name)
        Game.POKEMON -> pokemonSearch(name)
        Game.PALWORLD -> CardTrader.palworldSearch(name)
    }

    // ================================================================ Pokémon (TCGdex, gratis y sin clave)

    private const val TCGDEX = "https://api.tcgdex.net/v2/en"
    @Volatile private var pkSets: List<JSONObject>? = null
    private val pkAbbr = java.util.concurrent.ConcurrentHashMap<String, String>()   // id de edición → abreviatura impresa (PAL…)

    private fun pokemonSetList(): List<JSONObject> {
        pkSets?.let { return it }
        // TCGdex también trae las ediciones de Pokémon TCG Pocket (el juego de móvil): fuera
        val pocket = (getJson("$TCGDEX/series/tcgp") as? JSONObject)?.optJSONArray("sets").objects()
            .map { it.optString("id") }.toSet()
        return (getJson("$TCGDEX/sets") as? JSONArray).objects()
            .filter { it.optString("id") !in pocket }
            .also { if (it.isNotEmpty()) pkSets = it }
    }

    /** Abreviatura impresa y total oficial de una edición ya consultada (para la base local). */
    fun pokemonSetMeta(setId: String): Pair<String, Int> =
        (pkAbbr[setId] ?: "") to (pkSets?.firstOrNull { it.optString("id") == setId }?.optJSONObject("cardCount")?.optInt("official") ?: 0)

    fun pokemonRememberAbbr(setId: String, abbr: String) { if (abbr.isNotBlank()) pkAbbr[setId] = abbr }

    /** Cartas de una edición sin precio (una sola consulta), para guardarlas en la base local. */
    private fun pokemonSetCardsBrief(setId: String): List<Card> {
        val o = getJson("$TCGDEX/sets/${enc(setId)}") as? JSONObject ?: return emptyList()
        o.optJSONObject("abbreviation")?.optString("official")?.takeIf { it.isNotBlank() }?.let { pkAbbr[setId] = it }
        val name = o.optString("name")
        return o.optJSONArray("cards").objects().map { pokemonCard(it, name).copy(setCode = setId, setName = name) }
    }

    private fun pkSetName(id: String) = pokemonSetList().firstOrNull { it.optString("id") == id }?.optString("name").orEmpty()

    private fun pokemonSets(): List<SetInfo> = pokemonSetList().reversed().map { o ->
        SetInfo(Game.POKEMON, o.optString("id"), o.optString("name"),
            cardCount = o.optJSONObject("cardCount")?.optInt("total") ?: 0,
            iconUrl = o.optStringOrNull("symbol")?.let { "$it.png" })
    }

    /** Carta completa (con precios de Cardmarket) o resumida (de listas y búsquedas). */
    private fun pokemonCard(o: JSONObject, setNameHint: String = ""): Card {
        val id = o.optString("id")
        val setId = o.optJSONObject("set")?.optString("id")?.takeIf { it.isNotBlank() } ?: id.substringBeforeLast('-')
        val setName = o.optJSONObject("set")?.optString("name")?.takeIf { it.isNotBlank() } ?: setNameHint.ifBlank { pkSetName(setId) }
        val cm = o.optJSONObject("pricing")?.optJSONObject("cardmarket")
        val normal = cm?.optDoubleOrNull("trend") ?: cm?.optDoubleOrNull("avg")
        val holo = cm?.optDoubleOrNull("trend-holo") ?: cm?.optDoubleOrNull("avg-holo")
        val types = o.optJSONArray("types")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val attacks = o.optJSONArray("attacks").objects().joinToString("\n") { a ->
            listOf(a.optString("name"), a.optString("damage").takeIf { it.isNotBlank() && it != "null" } ?: "").filter { it.isNotBlank() }.joinToString(" · ") +
                (a.optStringOrNull("effect")?.let { "\n$it" } ?: "")
        }
        return Card(
            game = Game.POKEMON,
            key = "pk:$id",
            name = o.optString("name"),
            setName = setName,
            number = o.optString("localId"),
            setCode = setId,
            rarity = o.optString("rarity").takeIf { it != "null" }.orEmpty(),
            imageUrl = o.optStringOrNull("image")?.let { "$it/high.webp" },
            prices = if (cm != null) listOf(PriceRow("Cardmarket", normal, holo, "EUR")) else emptyList(),
            typeLine = listOf(o.optString("category").takeIf { it != "null" }.orEmpty(), types.joinToString("/")).filter { it.isNotBlank() }.joinToString(" — "),
            text = attacks,
            stats = o.optStringOrNull("hp")?.let { "PS $it" } ?: "",
            artist = o.optString("illustrator").takeIf { it != "null" }.orEmpty(),
            oracleName = o.optString("name"),
            apiId = id,
            cardmarketId = cm?.optLong("idProduct")?.takeIf { it > 0 },
        )
    }

    private fun pokemonCardById(id: String): Card? =
        if (id.isBlank()) null else (getJson("$TCGDEX/cards/${enc(id)}") as? JSONObject)?.takeIf { it.has("localId") }?.let { pokemonCard(it) }

    private fun pokemonSetCards(setId: String): List<Card> {
        val o = getJson("$TCGDEX/sets/${enc(setId)}") as? JSONObject ?: return emptyList()
        o.optJSONObject("abbreviation")?.optString("official")?.takeIf { it.isNotBlank() }?.let { pkAbbr[setId] = it }
        val name = o.optString("name")
        return pkFull(o.optJSONArray("cards").objects().map { pokemonCard(it, name) })
    }

    private fun pokemonSearch(name: String, full: Int = 40): List<Card> {
        val brief = (getJson("$TCGDEX/cards?name=${enc(name)}") as? JSONArray).objects().take(80).map { pokemonCard(it) }
        return pkFull(brief.take(full)) + brief.drop(full)
    }

    // Las listas de TCGdex no traen precio: se pide cada carta completa (en paralelo y guardada en memoria)
    private val pkCache = java.util.concurrent.ConcurrentHashMap<String, Card>()
    private val pkPool by lazy { java.util.concurrent.Executors.newFixedThreadPool(12) }

    private fun pkFull(cards: List<Card>): List<Card> {
        val jobs = cards.map { c ->
            pkCache[c.apiId]?.let { hit -> java.util.concurrent.CompletableFuture.completedFuture<Card?>(hit) }
                ?: java.util.concurrent.CompletableFuture.supplyAsync({
                    runCatching { pokemonCardById(c.apiId) }.getOrNull()?.also { pkCache[c.apiId] = it }
                }, pkPool)
        }
        return cards.mapIndexed { i, c ->
            val f = runCatching { jobs[i].get(25, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()
            f?.let { it.copy(setName = it.setName.ifBlank { c.setName }) } ?: c
        }
    }

    /** Abreviatura impresa de una edición («PAL»), pedida una vez y guardada. */
    private fun pkAbbrOf(setId: String): String = pkAbbr[setId] ?: run {
        val o = getJson("$TCGDEX/sets/${enc(setId)}") as? JSONObject
        (o?.optJSONObject("abbreviation")?.optString("official").orEmpty()).also { pkAbbr[setId] = it }
    }

    /**
     * Carta por lo impreso abajo: abreviatura (si la hay), número y total. Se buscan las ediciones con ese total
     * de cartas y, en cada una, la carta con ese número (con y sin ceros delante).
     */
    private fun pokemonByCode(abbr: String, number: String, total: String): List<Card> {
        val sets = pokemonSetList().reversed()
        val tot = total.filter { it.isDigit() }.toIntOrNull()
        var cands = if (tot != null && !total.any { it.isLetter() })
            sets.filter { it.optJSONObject("cardCount")?.optInt("official") == tot } else sets
        if (abbr.isNotBlank()) {
            val byAbbr = cands.take(40).filter { pkAbbrOf(it.optString("id")).equals(abbr, true) }
            if (byAbbr.isNotEmpty()) cands = byAbbr
        }
        val out = mutableListOf<Card>()
        for (s in cands.take(6)) {
            val sid = s.optString("id")
            val tries = listOf(number, number.padStart(3, '0'), number.padStart(2, '0')).distinct()
            for (n in tries) {
                val c = pokemonCardById("$sid-$n")
                if (c != null) { out += c; break }
            }
        }
        return out
    }

    // ================================================================ Magic

    private val MTG_FORMATS = listOf(
        "standard" to "Standard", "pioneer" to "Pioneer", "modern" to "Modern", "legacy" to "Legacy",
        "vintage" to "Vintage", "commander" to "Commander", "pauper" to "Pauper", "brawl" to "Brawl",
        "standardbrawl" to "Standard Brawl", "historic" to "Historic", "explorer" to "Explorer",
        "timeless" to "Timeless", "alchemy" to "Alchemy", "penny" to "Penny", "oathbreaker" to "Oathbreaker",
        "paupercommander" to "Pauper Cmdr.", "duel" to "Duel Cmdr.", "premodern" to "Premodern",
        "oldschool" to "Old School", "predh" to "PreDH", "gladiator" to "Gladiator", "future" to "Future",
    )

    private val MTG_SKIP_TYPES = setOf(
        "token", "memorabilia", "alchemy", "minigame", "treasure_chest", "vanguard", "promo",
    )
    private val MTG_SET_TYPES = setOf(
        "core", "expansion", "masters", "draft_innovation", "commander", "starter", "funny",
        "duel_deck", "from_the_vault", "premium_deck", "spellbook", "arsenal", "box", "planechase", "archenemy",
    )

    /** Todos los códigos de edición de Magic (para validar lo que lee el escáner). */
    suspend fun mtgSetCodes(): Set<String> = io(emptySet()) {
        val o = getJson("https://api.scryfall.com/sets") as? JSONObject ?: return@io emptySet()
        o.optJSONArray("data").objects().map { it.optString("code").uppercase() }.filter { it.isNotBlank() }.toSet()
    }

    private fun mtgSets(): List<SetInfo> {
        val o = getJson("https://api.scryfall.com/sets") as? JSONObject ?: return emptyList()
        return o.optJSONArray("data").objects()
            // Se quitan solo los tipos que no son ediciones de cartas (fichas, promos sueltas, digitales…):
            // así salen también los tipos nuevos que Scryfall vaya añadiendo
            .filter { !it.optBoolean("digital") && it.optString("set_type") !in MTG_SKIP_TYPES && it.optInt("card_count") > 0 }
            .sortedByDescending { it.optString("released_at") }
            .map {
                SetInfo(
                    Game.MTG, it.optString("code"), it.optString("name"),
                    it.optString("released_at"), it.optInt("card_count"), it.optStringOrNull("icon_svg_uri"),
                )
            }
    }

    /** Idiomas en los que existe esta misma impresión (Magic, según Scryfall). Códigos de Scryfall: en, es, fr… */
    suspend fun printLanguages(card: Card): List<String> = io(emptyList()) {
        if (card.game != Game.MTG || card.setCode.isBlank() || card.number.isBlank()) return@io emptyList()
        val q = enc("set:${card.setCode.lowercase()} cn:\"${card.number}\"")
        val o = getJson("https://api.scryfall.com/cards/search?q=$q&include_multilingual=true&unique=prints") as? JSONObject
        val order = SCRY_LANGS.keys.toList()
        o?.optJSONArray("data").objects().map { it.optString("lang") }.filter { it.isNotBlank() }.distinct()
            .sortedBy { order.indexOf(it).let { i -> if (i < 0) 99 else i } }
    }

    val SCRY_LANGS = linkedMapOf(
        "en" to "Inglés", "es" to "Español", "fr" to "Francés", "de" to "Alemán", "it" to "Italiano", "pt" to "Portugués",
        "ja" to "Japonés", "ko" to "Coreano", "ru" to "Ruso", "zhs" to "Chino simpl.", "zht" to "Chino trad.",
        "he" to "Hebreo", "la" to "Latín", "grc" to "Griego antiguo", "ar" to "Árabe", "sa" to "Sánscrito", "ph" to "Phyrexiano",
    )

    private fun mtgByCode(set: String, number: String, lang: String): List<Card> {
        // Las promos (Promo Pack, presentación…) llevan impreso el código de la edición normal (p. ej. «ECL 406»),
        // pero Scryfall a veces las tiene en la edición de promos («PECL») o con una «p» al final del número.
        // Se prueban esas variantes antes de rendirse, para no acabar en la versión normal por el nombre.
        val s = set.lowercase()
        val tries = listOf(s to number, ("p$s") to number, s to "${number}p", ("p$s") to "${number}p").distinct()
        for ((ts, tn) in tries) MtgLocal.byCode(ts, tn)?.let { return listOf(it) }   // base local: sin internet
        for ((ts, tn) in tries) {
            val base = "https://api.scryfall.com/cards/${enc(ts)}/${enc(tn)}"
            val o = (if (lang != "en") getJson("$base/$lang") as? JSONObject else null)
                ?: getJson(base) as? JSONObject
            if (o != null && o.optString("object") == "card") return listOf(mtgCard(o))
        }
        return emptyList()
    }

    private fun mtgFuzzy(name: String): List<Card> {
        MtgLocal.byName(name)?.let { return listOf(it) }
        // Solo se acepta si el nombre devuelto se parece de verdad a lo leído: así un teclado o un
        // texto cualquiera no acaba convertido en una carta parecida.
        val o = getJson("https://api.scryfall.com/cards/named?fuzzy=${enc(name)}") as? JSONObject
        if (o != null && o.optString("object") == "card") {
            val c = mtgCard(o)
            return if (nameClose(name, c)) listOf(c) else emptyList()
        }
        // Puede ser una carta en otro idioma: búsqueda por nombre impreso
        return mtgSearch("\"$name\" lang:any").filter { nameClose(name, it) }.take(1)
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun nameClose(read: String, c: Card): Boolean {
        val r = norm(read)
        if (r.length < 4) return false
        return listOf(c.name, c.oracleName, c.name.substringBefore(" // "), c.oracleName.substringBefore(" // "))
            .filter { it.isNotBlank() }
            .any { cand ->
                val t = norm(cand)
                levenshtein(r, t) <= maxOf(1, t.length / 6)
            }
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }

    private fun mtgSearch(q: String): List<Card> =
        mtgPaged("https://api.scryfall.com/cards/search?q=${enc(q)}&order=name", 1)

    private fun mtgPaged(firstUrl: String, maxPages: Int): List<Card> {
        val out = mutableListOf<Card>()
        var url: String? = firstUrl
        var pages = 0
        while (url != null && pages < maxPages) {
            val o = getJson(url) as? JSONObject ?: break
            o.optJSONArray("data").objects().forEach { out += mtgCard(it) }
            url = if (o.optBoolean("has_more")) o.optStringOrNull("next_page") else null
            pages++
            if (url != null) Thread.sleep(100) // Scryfall pide no más de 10 peticiones/s
        }
        return out
    }

    private fun mtgCard(o: JSONObject): Card {
        val faces = o.optJSONArray("card_faces").objects()
        val front = faces.firstOrNull()
        val imgs = o.optJSONObject("image_uris") ?: front?.optJSONObject("image_uris")
        val prices = o.optJSONObject("prices")
        fun p(k: String) = prices?.optStringOrNull(k)?.toDoubleOrNull()
        val cm = PriceRow("Cardmarket", p("eur"), p("eur_foil") ?: p("eur_etched"), "EUR")
        val tcg = PriceRow("TCGplayer", p("usd"), p("usd_foil") ?: p("usd_etched"), "USD")
        val rows = if (cm.normal == null && cm.foil == null && (tcg.normal != null || tcg.foil != null))
            listOf(tcg, cm) else listOf(cm, tcg)

        fun field(k: String): String = o.optStringOrNull(k)
            ?: faces.mapNotNull { it.optStringOrNull(k) }.joinToString("\n//\n")
        val stats = when {
            o.has("power") -> o.optString("power") + "/" + o.optString("toughness")
            o.has("loyalty") -> "Lealtad " + o.optString("loyalty")
            front?.has("power") == true -> front.optString("power") + "/" + front.optString("toughness")
            front?.has("loyalty") == true -> "Lealtad " + front.optString("loyalty")
            else -> ""
        }
        val colorsArr = o.optJSONArray("colors") ?: front?.optJSONArray("colors") ?: o.optJSONArray("color_identity")
        val colors = (0 until (colorsArr?.length() ?: 0)).map { colorsArr!!.getString(it) }
        val printed = o.optStringOrNull("printed_name")
        val set = o.optString("set").uppercase()
        return Card(
            game = Game.MTG,
            key = "mtg:" + o.optString("id"),
            name = printed ?: o.optString("name"),
            setName = o.optString("set_name"),
            number = o.optString("collector_number"),
            setCode = set,
            rarity = o.optString("rarity"),
            imageUrl = imgs?.optStringOrNull("normal"),
            artUrl = imgs?.optStringOrNull("art_crop"),
            prices = rows,
            url = o.optStringOrNull("scryfall_uri"),
            typeLine = o.optStringOrNull("printed_type_line") ?: field("type_line"),
            cost = field("mana_cost"),
            text = o.optStringOrNull("printed_text") ?: field("oracle_text"),
            flavor = field("flavor_text"),
            stats = stats,
            colors = colors,
            artist = o.optString("artist"),
            oracleName = o.optString("name"),
            apiId = o.optString("id"),
            manaValue = o.optDoubleOrNull("cmc"),
            cardmarketId = o.optLong("cardmarket_id").takeIf { it > 0 },
            cmName = o.optString("name"),
        )
    }

    // ============================================================ One Piece

    private fun onePieceSets(): List<SetInfo> {
        val sets = (getJson("https://optcgapi.com/api/allSets/") as? JSONArray).objects().map {
            SetInfo(Game.ONE_PIECE, "set:" + it.optString("set_id"), it.optString("set_name") + " (" + it.optString("set_id") + ")")
        }
        val decks = (getJson("https://optcgapi.com/api/allDecks/") as? JSONArray).objects().mapNotNull {
            val id = it.optStringOrNull("structure_deck_id") ?: it.optStringOrNull("deck_id") ?: it.optStringOrNull("set_id")
                ?: return@mapNotNull null
            val name = it.optStringOrNull("structure_deck_name") ?: it.optStringOrNull("deck_name") ?: it.optString("set_name")
            SetInfo(Game.ONE_PIECE, "deck:$id", "$name ($id)")
        }
        // Más nuevas primero, mezclando OP, EB y PRB por su número (OP-18, EB-05, OP-17…), luego barajas ST y las promos
        fun num(c: String) = Regex("""(\d+)""").find(c.substringAfter(':'))?.value?.toIntOrNull() ?: 0
        val boosters = sets.sortedWith(compareByDescending<SetInfo> { num(it.code) }.thenBy { it.code })
        val promos = listOf(SetInfo(Game.ONE_PIECE, "promo:P", "Promos (P)"), SetInfo(Game.ONE_PIECE, "promo:UP", "Promos (UP)"))
        return boosters + decks.sortedByDescending { num(it.code) } + promos
    }

    private fun onePieceSetCards(code: String): List<Card> {
        val kind = code.substringBefore(':')
        val id = code.substringAfter(':')
        if (kind == "promo") return onePiecePromos()
            // «P» = P-001…; «UP» = las que empiezan por UP; el resto de promos raras van con las P
            .filter { c -> if (id == "UP") c.number.startsWith("UP", true) else !c.number.startsWith("UP", true) }
            .sortedBy { it.number }
        val ep = if (kind == "deck") "decks" else "sets"
        return (getJson("https://optcgapi.com/api/$ep/${enc(id)}/") as? JSONArray).objects()
            .map { onePieceCard(it) }
            .sortedBy { it.number }
    }

    /** Todas las promos. Si la lista completa de la API falla, se piden una a una (P-001, P-002…) hasta que dejan de existir. */
    private var promoCache: List<Card>? = null
    private fun onePiecePromos(): List<Card> {
        promoCache?.let { return it }
        var all = runCatching {
            (getJson("https://optcgapi.com/api/allPromoCards/") as? JSONArray).objects().map { onePieceCard(it) }
        }.getOrDefault(emptyList())
        if (all.isEmpty()) {
            AppLog.i("juegos", "One Piece: la lista de promos no responde, se piden una a una")
            val out = mutableListOf<Card>()
            for (prefix in listOf("P-", "UP-", "UP01-")) {
                var misses = 0
                var n = 1
                while (n <= 400 && misses < (if (prefix == "P-") 6 else 3)) {
                    val code = prefix + n.toString().padStart(3, '0')
                    val got = runCatching {
                        (getJson("https://optcgapi.com/api/promos/card/${enc(code)}/") as? JSONArray).objects().map { onePieceCard(it) }
                    }.getOrDefault(emptyList())
                    if (got.isEmpty()) misses++ else { misses = 0; out += got }
                    n++
                    Thread.sleep(60)
                }
            }
            all = out
            AppLog.i("juegos", "One Piece: ${out.size} promos encontradas una a una")
        }
        return all.distinctBy { it.key }.also { if (it.isNotEmpty()) promoCache = it }
    }

    private fun onePieceByCode(code: String): List<Card> {
        val endpoints = if (code.startsWith("ST")) listOf("decks", "sets", "promos")
        else if (code.startsWith("P-") || code.startsWith("UP")) listOf("promos", "sets", "decks")
        else listOf("sets", "decks", "promos")
        // La misma carta puede estar en sobres, barajas y promos: se juntan todas
        return endpoints.flatMap { ep ->
            (getJson("https://optcgapi.com/api/$ep/card/${enc(code)}/") as? JSONArray).objects().map { onePieceCard(it) }
        }.distinctBy { it.key }
    }

    private fun onePieceCard(o: JSONObject): Card {
        val id = o.optString("card_image_id").ifBlank { o.optString("card_set_id") }
        val code = o.optString("card_set_id")
        val stats = listOfNotNull(
            o.optStringOrNull("card_power")?.let { "Poder $it" },
            o.optStringOrNull("counter_amount")?.takeIf { it != "0" }?.let { "Counter $it" },
            o.optStringOrNull("life")?.let { "Vida $it" },
        ).joinToString(" · ")
        val type = listOfNotNull(
            o.optStringOrNull("card_type"), o.optStringOrNull("attribute"), o.optStringOrNull("sub_types"),
        ).joinToString(" — ")
        return Card(
            game = Game.ONE_PIECE,
            key = "op:$id",
            name = o.optString("card_name"),
            setName = if (o.optString("set_id") == "P") "Promos" else o.optString("set_name"),
            number = code,
            setCode = o.optString("set_id"),
            rarity = o.optString("rarity"),
            imageUrl = o.optStringOrNull("card_image"),
            prices = listOf(PriceRow("TCGplayer", o.optDoubleOrNull("market_price"), null, "USD")),
            url = "https://www.cardmarket.com/es/OnePiece/Products/Search?searchString=${enc(code)}",
            typeLine = type,
            cost = o.optStringOrNull("card_cost")?.let { "Coste $it" } ?: "",
            text = o.optString("card_text"),
            stats = stats,
            colors = o.optString("card_color").split(" ", "/").filter { it.isNotBlank() },
            oracleName = o.optString("card_name"),
            apiId = id,
            manaValue = o.optDoubleOrNull("card_cost"),
        )
    }

    // ============================================================== Lorcana

    private fun lorcanaSets(): List<SetInfo> {
        val o = getJson("https://api.lorcast.com/v0/sets") as? JSONObject ?: return emptyList()
        return o.optJSONArray("results").objects()
            .map { SetInfo(Game.LORCANA, it.optString("code"), it.optString("name"), it.optString("released_at")) }
            .sortedByDescending { it.released }
    }

    private fun lorcanaByCode(set: String, number: String): List<Card> {
        val o = getJson("https://api.lorcast.com/v0/cards/${enc(set)}/${enc(number)}") as? JSONObject
        return listOfNotNull(o?.let { lorcanaCard(it) })
    }

    private fun lorcanaSearch(name: String): List<Card> {
        val o = getJson("https://api.lorcast.com/v0/cards/search?q=${enc(name)}") as? JSONObject
            ?: return emptyList()
        return o.optJSONArray("results").objects(80).map { lorcanaCard(it) }
    }

    private fun lorcanaCard(o: JSONObject): Card {
        val version = o.optStringOrNull("version")
        val prices = o.optJSONObject("prices")
        val set = o.optJSONObject("set")
        fun strings(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val stats = listOfNotNull(
            o.optStringOrNull("strength")?.let { "Fuerza $it" },
            o.optStringOrNull("willpower")?.let { "Voluntad $it" },
            o.optStringOrNull("lore")?.let { "Saber $it" },
        ).joinToString(" · ")
        val inkable = if (o.optBoolean("inkwell")) " · Entintable" else ""
        return Card(
            game = Game.LORCANA,
            key = "lor:" + o.optString("id"),
            name = o.optString("name") + (if (version != null) " – $version" else ""),
            setName = set?.optString("name") ?: "",
            number = o.optString("collector_number"),
            setCode = set?.optString("code") ?: "",
            rarity = o.optString("rarity").replace('_', ' '),
            imageUrl = o.optJSONObject("image_uris")?.optJSONObject("digital")?.optStringOrNull("normal"),
            prices = listOf(
                PriceRow(
                    "TCGplayer",
                    prices?.optStringOrNull("usd")?.toDoubleOrNull(),
                    prices?.optStringOrNull("usd_foil")?.toDoubleOrNull(),
                    "USD",
                )
            ),
            url = o.optJSONObject("purchase_uris")?.optStringOrNull("tcgplayer"),
            typeLine = (strings("type") + strings("classifications")).joinToString(" · "),
            cost = o.optStringOrNull("cost")?.let { "Coste $it$inkable" } ?: "",
            text = o.optString("text"),
            flavor = o.optString("flavor_text"),
            stats = stats,
            colors = listOfNotNull(o.optStringOrNull("ink")),
            artist = strings("illustrators").joinToString(", "),
            oracleName = o.optString("name") + (if (version != null) " – $version" else ""),
            apiId = o.optString("id"),
            manaValue = o.optDoubleOrNull("cost"),
        )
    }

    // ============================================================ Riftbound

    private fun riftboundSets(): List<SetInfo> {
        val o = getJson("https://api.riftcodex.com/sets?size=100")
        val arr = (o as? JSONObject)?.optJSONArray("items") ?: (o as? JSONArray)
        return arr.objects().map {
            SetInfo(
                Game.RIFTBOUND, it.optString("set_id"), it.optString("name"),
                it.optString("published_on").take(10), it.optInt("card_count"),
            )
        }.sortedByDescending { it.released }
    }

    private fun riftboundByCode(code: String): List<Card> =
        riftboundList(getJson("https://api.riftcodex.com/cards/riftbound/${enc(code.lowercase())}"))

    private fun riftboundPaged(firstUrl: String, maxPages: Int): List<Card> {
        val out = mutableListOf<Card>()
        for (page in 1..maxPages) {
            val json = getJson("$firstUrl&page=$page") ?: break
            val cards = riftboundList(json)
            out += cards
            val pages = (json as? JSONObject)?.optInt("pages", 0) ?: 0
            if (cards.size < 100 || (pages in 1..page)) break
        }
        return out
    }

    private fun riftboundList(json: Any?): List<Card> {
        val arr = when (json) {
            is JSONArray -> json
            is JSONObject -> json.optJSONArray("items") ?: JSONArray().put(json)
            else -> return emptyList()
        }
        return arr.objects().filter { it.has("name") }.map { o ->
            val set = o.optJSONObject("set")
            val cls = o.optJSONObject("classification")
            val attr = o.optJSONObject("attributes")
            val txt = o.optJSONObject("text")
            val media = o.optJSONObject("media")
            val tcgId = o.optStringOrNull("tcgplayer_id")
            val domains = cls?.optJSONArray("domain")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            val stats = listOfNotNull(
                attr?.optStringOrNull("might")?.let { "Poderío $it" },
                attr?.optStringOrNull("power")?.let { "Poder $it" },
            ).joinToString(" · ")
            Card(
                game = Game.RIFTBOUND,
                key = "rb:" + o.optString("riftbound_id").ifBlank { o.optString("id") },
                name = o.optString("name"),
                setName = set?.optString("label") ?: "",
                number = o.optString("riftbound_id").uppercase(),
                setCode = set?.optString("set_id")?.uppercase() ?: "",
                rarity = cls?.optString("rarity") ?: "",
                imageUrl = media?.optStringOrNull("image_url"),
                prices = emptyList(),
                url = if (tcgId != null) "https://www.tcgplayer.com/product/$tcgId" else null,
                typeLine = listOfNotNull(cls?.optStringOrNull("supertype"), cls?.optStringOrNull("type")).joinToString(" "),
                cost = attr?.optStringOrNull("energy")?.let { "Energía $it" } ?: "",
                text = txt?.optString("plain") ?: "",
                flavor = txt?.optString("flavour") ?: "",
                stats = stats,
                colors = domains,
                artist = media?.optString("artist") ?: "",
                oracleName = o.optString("name"),
                apiId = o.optString("id"),
                manaValue = attr?.optDoubleOrNull("energy"),
            )
        }
    }

    // ================================================= Dragon Ball Fusion World

    private fun dbfwByCode(code: String): List<Card> {
        val page = "https://www.dbs-cardgame.com/fw/en/cardlist/?search=true&q=${enc(code)}"
        val html = get(page) ?: return emptyList()
        val quoted = Regex.escape(code)
        val name = Regex("""alt="$quoted\s+([^"]+)"""").find(html)?.groupValues?.get(1)
            ?.let { htmlDecode(it) }
            ?: return emptyList()
        val image = Regex("""(?:https://www\.dbs-cardgame\.com)?(/fw/images/cards/card/[^"'\s)]*$quoted[^"'\s)]*\.(?:webp|png|jpg))""")
            .find(html)?.groupValues?.get(1)
            ?.let { "https://www.dbs-cardgame.com$it" }
            ?: "https://www.dbs-cardgame.com/fw/images/cards/card/en/$code.webp"
        return listOf(
            Card(
                game = Game.DBFW,
                key = "dbfw:$code",
                name = name,
                setName = code.substringBefore('-'),
                number = code,
                setCode = code.substringBefore('-'),
                imageUrl = image,
                url = "https://www.cardmarket.com/es/DragonBallSuper/Products/Search?searchString=${enc(code)}",
                oracleName = name,
            )
        )
    }

    private fun htmlDecode(s: String) = s
        .replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
}
