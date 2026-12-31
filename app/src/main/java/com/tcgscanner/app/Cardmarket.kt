package com.tcgscanner.app

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Catálogo público de Cardmarket (se descarga una vez al día y se guarda en caché):
 *   https://downloads.s3.cardmarket.com/productCatalog/productList/products_singles_{juego}.json
 *   https://downloads.s3.cardmarket.com/productCatalog/priceGuide/price_guide_{juego}.json
 * Sirve para saber el cardmarketId de cada versión (V.1, V.2, promo...) y su precio en €.
 */
object Cardmarket {

    data class Product(val id: Long, val name: String, val expansion: Int, val added: String)
    data class Price(val trend: Double?, val low: Double?, val avg: Double?, val trendFoil: Double?) {
        val normal get() = trend ?: avg ?: low
    }

    class Catalog(products: List<Product>, val prices: Map<Long, Price>) {
        val byCode: Map<String, List<Product>> = products
            .mapNotNull { p -> CODE.find(p.name)?.groupValues?.get(1)?.let { it to p } }
            .groupBy({ it.first }, { it.second })
        val byName: Map<String, List<Product>> = products.groupBy { norm(it.name) }
    }

    private val CODE = Regex("""\(([A-Z]{1,4}\d{0,2}-[A-Z]?\d{2,3}[A-Z]?)\)""")

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private var cacheDir: File? = null
    private val catalogs = ConcurrentHashMap<Game, Catalog>()
    private val loadedAt = ConcurrentHashMap<Game, Long>()
    private val MAX_AGE = TimeUnit.HOURS.toMillis(6)

    private fun stale(game: Game) = System.currentTimeMillis() - (loadedAt[game] ?: 0L) > MAX_AGE
    private val locks = ConcurrentHashMap<Game, Any>()

    fun init(context: Context) { cacheDir = File(context.filesDir, "cardmarket").apply { mkdirs() } }

    private fun gameId(g: Game) = when (g) {
        Game.MTG -> null        // Magic ya trae el id de Cardmarket desde Scryfall
        Game.ONE_PIECE -> 18
        Game.LORCANA -> 19
        Game.RIFTBOUND -> 22
        Game.DBFW -> 13         // Dragon Ball Super (Fusion World va dentro)
        Game.PALWORLD -> null   // datos y precios desde CardTrader
        Game.POKEMON -> null    // Pokémon ya trae el id y el precio de Cardmarket desde TCGdex (su catálogo es enorme)
    }

    /** Nombre normalizado: sin "(código)", sin "[...]", solo letras y números. */
    fun norm(s: String) = s.replace(Regex("""\(.*?\)|\[.*?]"""), "").lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    /** Descarga (o lee de la caché) el catálogo del juego. Bloqueante; null si no hay forma de obtenerlo. */
    fun catalog(game: Game): Catalog? {
        catalogs[game]?.let { if (!stale(game)) return it }
        val id = gameId(game) ?: return catalogs[game]
        val lock = locks.getOrPut(game) { Any() }
        synchronized(lock) {
            catalogs[game]?.let { if (!stale(game)) return it }
            val products = fetch("productList/products_singles_$id.json", "products_$id.json") ?: return catalogs[game]
            val guide = fetch("priceGuide/price_guide_$id.json", "prices_$id.json")
            val cat = try {
                parse(game, products, guide)
            } catch (e: Exception) {
                return catalogs[game]
            }
            catalogs[game] = cat
            loadedAt[game] = System.currentTimeMillis()
            return cat
        }
    }

    private fun fetch(remote: String, local: String): String? {
        val dir = cacheDir ?: return null
        val f = File(dir, local)
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < MAX_AGE
        if (fresh) return runCatching { f.readText() }.getOrNull()
        val body = try {
            client.newCall(
                Request.Builder().url("https://downloads.s3.cardmarket.com/productCatalog/$remote")
                    .header("User-Agent", "TCGScanner/3.0 (Android)").build()
            ).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        } catch (e: Exception) {
            null
        }
        if (body != null) {
            runCatching { f.writeText(body) }
            return body
        }
        // Sin conexión: mejor una caché vieja que nada
        return if (f.exists()) runCatching { f.readText() }.getOrNull() else null
    }

    private fun parse(game: Game, productsJson: String, guideJson: String?): Catalog {
        val arr = JSONObject(productsJson).optJSONArray("products")
        val products = ArrayList<Product>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name")
            if (game == Game.DBFW && !name.contains("Fusion World")) continue
            products += Product(o.optLong("idProduct"), name, o.optInt("idExpansion"), o.optString("dateAdded"))
        }
        val ids = products.mapTo(HashSet()) { it.id }
        val prices = HashMap<Long, Price>()
        val g = guideJson?.let { runCatching { JSONObject(it).optJSONArray("priceGuides") }.getOrNull() }
        if (g != null) for (i in 0 until g.length()) {
            val o = g.optJSONObject(i) ?: continue
            val id = o.optLong("idProduct")
            if (id !in ids) continue
            fun d(vararg keys: String): Double? = keys.firstNotNullOfOrNull { k ->
                if (o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() && it > 0.0 }
            }
            prices[id] = Price(d("trend"), d("low"), d("avg"), d("trend-foil", "trendFoil", "avg-foil"))
        }
        return Catalog(products, prices)
    }

    /** Agrupa los productos por edición (la más antigua primero) y cada grupo por id. */
    private fun groups(list: List<Product>): List<List<Product>> =
        list.groupBy { it.expansion }.values.map { g -> g.sortedBy { it.id } }.sortedBy { g -> g.first().id }

    private fun labelled(p: Product, group: List<Product>): Pair<String, String> {
        val idx = group.indexOf(p)
        return if (group.size > 1 && idx >= 0) "${p.name} (V.${idx + 1})" to "V.${idx + 1}" else p.name to ""
    }

    private fun apply(c: Card, cat: Catalog, p: Product, group: List<Product>, extraLabel: String = ""): Card {
        val (cm, label) = labelled(p, group)
        val price = cat.prices[p.id]
        val cmRow = PriceRow("Cardmarket", price?.normal, price?.trendFoil, "EUR")
        return c.copy(
            cardmarketId = p.id,
            cmName = cm,
            versionLabel = listOf(label, extraLabel).filter { it.isNotBlank() }.joinToString(" · "),
            prices = listOf(cmRow) + c.prices.filter { it.source != "Cardmarket" },
        )
    }

    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
    private fun days(s: String): Long? = runCatching { dayFmt.parse(s.take(10))!!.time / 86_400_000L }.getOrNull()

    /**
     * Añade cardmarketId, nombre de Cardmarket, versión y precio € a cartas de One Piece,
     * Lorcana, Riftbound y Dragon Ball. [release] da la fecha de salida de la edición de la carta.
     */
    fun enrich(cards: List<Card>, release: (Card) -> String? = { null }): List<Card> {
        if (cards.isEmpty()) return cards
        val game = cards.first().game
        if (game == Game.MTG || game == Game.POKEMON || game == Game.PALWORLD) return cards
        val cat = catalog(game) ?: return cards
        return cards.map { c ->
            // Cartas sacadas directamente del catálogo de Cardmarket: ya traen su id
            if (c.key.contains(":cm") && c.cardmarketId != null) return@map c
            runCatching {
                when (game) {
                    Game.ONE_PIECE, Game.DBFW -> {
                        val gs = groups(cat.byCode[c.number] ?: return@runCatching c)
                        val prefix = c.number.substringBefore('-')
                        val home = c.setCode.replace("-", "").equals(prefix, true) || c.setCode.isBlank()
                        val group = if (home || gs.size == 1) gs[0] else gs[1]
                        val variant = Regex("""_p(\d+)""").find(c.apiId)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        apply(c, cat, group.getOrElse(variant) { group.last() }, group)
                    }
                    else -> {
                        val gs = groups(cat.byName[norm(c.name)] ?: return@runCatching c)
                        val rel = release(c)?.let { days(it) }
                        val group = if (rel == null || gs.size == 1) gs[0]
                        else gs.minByOrNull { g -> abs((days(g.first().added) ?: rel) - rel) } ?: gs[0]
                        apply(c, cat, group[0], group)
                    }
                }
            }.getOrDefault(c)
        }
    }

    /**
     * Versiones que existen en Cardmarket pero no en la API del juego (p. ej. la misma carta
     * reeditada como promo). Solo para juegos con código impreso (One Piece y Dragon Ball).
     */
    fun extraVersions(base: Card, known: Collection<Card>): List<Card> {
        if (base.game != Game.ONE_PIECE && base.game != Game.DBFW) return emptyList()
        val cat = catalog(base.game) ?: return emptyList()
        val gs = groups(cat.byCode[base.number] ?: return emptyList())
        val have = known.mapNotNull { it.cardmarketId }.toSet()
        val out = mutableListOf<Card>()
        gs.forEachIndexed { gi, group ->
            group.forEach { p ->
                if (p.id in have) return@forEach
                val extra = if (gi == 0) "" else "Otra edición"
                out += apply(
                    base.copy(
                        key = base.key.substringBefore(':') + ":cm" + p.id,
                        setName = if (gi == 0) base.setName else "Otra edición / promo",
                        apiId = "cm${p.id}",
                    ),
                    cat, p, group, extra,
                )
            }
        }
        return out
    }

    private fun isDon(p: Product) = p.name.trimStart().lowercase(Locale.ROOT).startsWith("don!!")

    /**
     * Busca en el catálogo de Cardmarket por nombre (One Piece y Dragon Ball no tienen búsqueda por nombre
     * en sus APIs). "don" + texto busca entre las cartas DON!!. Las cartas no traen edición conocida.
     */
    fun searchByName(game: Game, query: String, limit: Int = 80): List<Card> {
        val cat = catalog(game) ?: return emptyList()
        val words = query.lowercase(Locale.ROOT).split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val donSearch = game == Game.ONE_PIECE && words.first().removeSuffix("!!") == "don"
        val rest = if (donSearch) words.drop(1) else words
        val all = cat.byName.values.flatten()
        val hits = all.filter { p ->
            val n = p.name.lowercase(Locale.ROOT)
            (!donSearch || isDon(p)) && rest.all { it in n }
        }.sortedByDescending { it.id }.take(limit)
        return hits.map { productCard(game, cat, it) }
    }

    /** Todas las cartas DON!! de One Piece (las más nuevas primero). */
    fun donCards(): List<Card> {
        val cat = catalog(Game.ONE_PIECE) ?: return emptyList()
        return cat.byName.values.flatten().filter { isDon(it) }.sortedByDescending { it.id }
            .map { productCard(Game.ONE_PIECE, cat, it) }
    }

    /** Convierte un producto del catálogo en carta (imagen deducida del código, si lo tiene). */
    private fun productCard(game: Game, cat: Catalog, p: Product): Card {
        val code = CODE.find(p.name)?.groupValues?.get(1)
        // Versiones: mismo nombre en la misma edición, ordenadas por id
        val group = cat.byName[norm(p.name)].orEmpty()
            .filter { it.expansion == p.expansion && it.name == p.name }.sortedBy { it.id }
        val base = p.name.replace(Regex("""\s*\(([A-Z]{1,4}\d{0,2}-[A-Z]?\d{2,3}[A-Z]?)\)"""), "")
            .replace(Regex("""\s*\[Fusion World]"""), "").trim()
        val image = when {
            code == null -> null
            game == Game.ONE_PIECE -> "https://optcgapi.com/media/static/Card_Images/$code.jpg"
            game == Game.DBFW -> "https://www.dbs-cardgame.com/fw/images/cards/card/en/$code.webp"
            else -> null
        }
        val prefix = when (game) { Game.ONE_PIECE -> "op"; Game.DBFW -> "dbfw"; Game.LORCANA -> "lor"; Game.RIFTBOUND -> "rb"; Game.MTG -> "mtg"; Game.POKEMON -> "pk"; Game.PALWORLD -> "pw" }
        val card = Card(
            game = game,
            key = "$prefix:cm${p.id}",
            name = base,
            setName = if (isDon(p)) "DON!!" else "Cardmarket",
            number = code ?: "",
            setCode = code?.substringBefore('-') ?: if (isDon(p)) "DON" else "",
            imageUrl = image,
            oracleName = base,
            apiId = "cm${p.id}",
        )
        return apply(card, cat, p, group.ifEmpty { listOf(p) })
    }
}
