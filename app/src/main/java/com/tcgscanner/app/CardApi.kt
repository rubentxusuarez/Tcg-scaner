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
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** GET y devuelve el cuerpo, o null si no es 2xx. */
    private fun get(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "TCGScanner/1.0 (Android)")
            .header("Accept", "application/json, text/html;q=0.9, */*;q=0.8")
            .build()
        client.newCall(req).execute().use { resp ->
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

    /** Resuelve lo que ha leído el escáner. Lista vacía = no encontrada. */
    suspend fun lookup(q: ScanQuery): List<Card> = withContext(Dispatchers.IO) {
        try {
            when (q) {
                is ScanQuery.ByCode -> when (q.game) {
                    Game.MTG -> mtgByCode(q.set, q.number, q.lang)
                    Game.ONE_PIECE -> onePieceByCode(q.code)
                    Game.LORCANA -> lorcanaByCode(q.set, q.number)
                    Game.RIFTBOUND -> riftboundByCode(q.code)
                    Game.DBFW -> dbfwByCode(q.code)
                }
                is ScanQuery.ByName -> searchByName(q.game, q.name, fuzzy = true)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Búsqueda manual: acepta códigos o nombres. */
    suspend fun search(game: Game, text: String): List<Card> = withContext(Dispatchers.IO) {
        val typed = Parsers.parseTyped(game, text)
        try {
            if (typed != null) {
                val found = lookup(typed)
                if (found.isNotEmpty()) return@withContext found
            }
            searchByName(game, text.trim(), fuzzy = false)
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun searchByName(game: Game, name: String, fuzzy: Boolean): List<Card> = when (game) {
        Game.MTG -> if (fuzzy) mtgFuzzy(name) else mtgSearch(name)
        Game.LORCANA -> lorcanaSearch(name)
        Game.RIFTBOUND -> riftboundByName(name)
        // Para estos juegos el escáner lee el código; la búsqueda por nombre no está disponible.
        Game.ONE_PIECE, Game.DBFW -> emptyList()
    }

    // ---------------------------------------------------------------- Magic

    private fun mtgByCode(set: String, number: String, lang: String): List<Card> {
        val base = "https://api.scryfall.com/cards/${enc(set.lowercase())}/${enc(number)}"
        val o = (if (lang != "en") getJson("$base/$lang") as? JSONObject else null)
            ?: getJson(base) as? JSONObject
        return listOfNotNull(o?.let { mtgCard(it) })
    }

    private fun mtgFuzzy(name: String): List<Card> {
        val o = getJson("https://api.scryfall.com/cards/named?fuzzy=${enc(name)}") as? JSONObject
        if (o != null && o.optString("object") == "card") return listOf(mtgCard(o))
        // Puede ser una carta en otro idioma: búsqueda por nombre impreso
        return mtgSearch(name, anyLang = true).take(1)
    }

    private fun mtgSearch(name: String, anyLang: Boolean = false): List<Card> {
        val q = if (anyLang) "\"$name\" lang:any" else name
        val o = getJson(
            "https://api.scryfall.com/cards/search?q=${enc(q)}&unique=prints&order=released"
        ) as? JSONObject ?: return emptyList()
        val data = o.optJSONArray("data") ?: return emptyList()
        return (0 until minOf(data.length(), 40)).map { mtgCard(data.getJSONObject(it)) }
    }

    private fun mtgCard(o: JSONObject): Card {
        val image = o.optJSONObject("image_uris")?.optString("normal")
            ?: o.optJSONArray("card_faces")?.optJSONObject(0)
                ?.optJSONObject("image_uris")?.optString("normal")
        val prices = o.optJSONObject("prices")
        val eur = prices?.optStringOrNull("eur")?.toDoubleOrNull()
        val eurFoil = prices?.optStringOrNull("eur_foil")?.toDoubleOrNull()
        val usd = prices?.optStringOrNull("usd")?.toDoubleOrNull()
        val usdFoil = prices?.optStringOrNull("usd_foil")?.toDoubleOrNull()
        val useEur = eur != null || eurFoil != null || (usd == null && usdFoil == null)
        val printed = o.optStringOrNull("printed_name")
        return Card(
            game = Game.MTG,
            key = "mtg:" + o.optString("id"),
            name = printed ?: o.optString("name"),
            setName = o.optString("set_name") + " (" + o.optString("set").uppercase() + ")",
            number = o.optString("collector_number"),
            rarity = o.optString("rarity"),
            imageUrl = image,
            price = if (useEur) eur else usd,
            foilPrice = if (useEur) eurFoil else usdFoil,
            currency = if (useEur) "EUR" else "USD",
            url = o.optStringOrNull("scryfall_uri"),
        )
    }

    // ------------------------------------------------------------ One Piece

    private fun onePieceByCode(code: String): List<Card> {
        val endpoints = if (code.startsWith("ST")) listOf("decks", "sets", "promos")
        else if (code.startsWith("P-")) listOf("promos", "sets", "decks")
        else listOf("sets", "decks", "promos")
        for (ep in endpoints) {
            val arr = getJson("https://optcgapi.com/api/$ep/card/${enc(code)}/") as? JSONArray ?: continue
            val cards = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("card_image_id").ifBlank { o.optString("card_set_id") }
                Card(
                    game = Game.ONE_PIECE,
                    key = "op:$id",
                    name = o.optString("card_name"),
                    setName = o.optString("set_name"),
                    number = o.optString("card_set_id"),
                    rarity = o.optString("rarity"),
                    imageUrl = o.optStringOrNull("card_image"),
                    price = o.optDoubleOrNull("market_price"),
                    currency = "USD",
                    url = "https://www.cardmarket.com/es/OnePiece/Products/Search?searchString=${enc(code)}",
                )
            }
            if (cards.isNotEmpty()) return cards
        }
        return emptyList()
    }

    // -------------------------------------------------------------- Lorcana

    private fun lorcanaByCode(set: String, number: String): List<Card> {
        val o = getJson("https://api.lorcast.com/v0/cards/${enc(set)}/${enc(number)}") as? JSONObject
        return listOfNotNull(o?.let { lorcanaCard(it) })
    }

    private fun lorcanaSearch(name: String): List<Card> {
        val o = getJson("https://api.lorcast.com/v0/cards/search?q=${enc(name)}") as? JSONObject
            ?: return emptyList()
        val arr = o.optJSONArray("results") ?: return emptyList()
        return (0 until minOf(arr.length(), 40)).map { lorcanaCard(arr.getJSONObject(it)) }
    }

    private fun lorcanaCard(o: JSONObject): Card {
        val version = o.optStringOrNull("version")
        val prices = o.optJSONObject("prices")
        val set = o.optJSONObject("set")
        return Card(
            game = Game.LORCANA,
            key = "lor:" + o.optString("id"),
            name = o.optString("name") + (if (version != null) " – $version" else ""),
            setName = (set?.optString("name") ?: "") + " (" + (set?.optString("code") ?: "") + ")",
            number = o.optString("collector_number"),
            rarity = o.optString("rarity"),
            imageUrl = o.optJSONObject("image_uris")?.optJSONObject("digital")?.optStringOrNull("normal"),
            price = prices?.optStringOrNull("usd")?.toDoubleOrNull(),
            foilPrice = prices?.optStringOrNull("usd_foil")?.toDoubleOrNull(),
            currency = "USD",
            url = o.optJSONObject("purchase_uris")?.optStringOrNull("tcgplayer"),
        )
    }

    // ------------------------------------------------------------ Riftbound

    private fun riftboundByCode(code: String): List<Card> {
        val arr = getJson("https://api.riftcodex.com/cards/riftbound/${enc(code.lowercase())}")
        return riftboundList(arr)
    }

    private fun riftboundByName(name: String): List<Card> =
        riftboundList(getJson("https://api.riftcodex.com/cards/name?fuzzy=${enc(name)}"))

    private fun riftboundList(json: Any?): List<Card> {
        val arr = when (json) {
            is JSONArray -> json
            is JSONObject -> json.optJSONArray("items") ?: JSONArray().put(json)
            else -> return emptyList()
        }
        return (0 until minOf(arr.length(), 40)).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (!o.has("name")) return@mapNotNull null
            val set = o.optJSONObject("set")
            val tcgId = o.optStringOrNull("tcgplayer_id")
            Card(
                game = Game.RIFTBOUND,
                key = "rb:" + o.optString("riftbound_id").ifBlank { o.optString("id") },
                name = o.optString("name"),
                setName = (set?.optString("label") ?: "") + " (" + (set?.optString("set_id") ?: "") + ")",
                number = o.optString("riftbound_id").uppercase(),
                rarity = o.optJSONObject("classification")?.optString("rarity") ?: "",
                imageUrl = o.optJSONObject("media")?.optStringOrNull("image_url"),
                price = null,
                currency = "USD",
                url = if (tcgId != null) "https://www.tcgplayer.com/product/$tcgId" else null,
            )
        }
    }

    // ------------------------------------------------- Dragon Ball Fusion World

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
        return listOf(
            Card(
                game = Game.DBFW,
                key = "dbfw:$code",
                name = name,
                setName = code.substringBefore('-'),
                number = code,
                imageUrl = image,
                currency = "EUR",
                url = "https://www.cardmarket.com/es/DragonBallSuper/Products/Search?searchString=${enc(code)}",
            )
        )
    }

    private fun htmlDecode(s: String) = s
        .replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
}

private fun JSONObject.optStringOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).ifBlank { null }

private fun JSONObject.optDoubleOrNull(name: String): Double? =
    if (isNull(name)) null else optDouble(name).takeIf { !it.isNaN() }
