package com.tcgscanner.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Cliente de la API de CardTrader (https://api.cardtrader.com/api/v2).
 * El token lo pone cada usuario en la app; no se guarda en el código ni en la copia de seguridad.
 */
object CardTrader {

    private const val BASE = "https://api.cardtrader.com/api/v2"

    class CtError(message: String) : Exception(message)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    private val JSON = "application/json".toMediaType()

    // ------------------------------------------------------------------ Modelos

    data class StockItem(
        val id: Long, val blueprintId: Long, val name: String, val quantity: Int,
        val priceCents: Long, val currency: String,
        val condition: String, val language: String, val foil: Boolean, val userId: Long,
    )

    data class Offer(
        val priceCents: Long, val quantity: Int, val condition: String, val language: String,
        val seller: String, val sellerId: Long, val country: String,
    )

    data class Prop(val name: String, val values: List<String>)

    data class Bp(
        val id: Long, val name: String, val expansionId: Long, val scryfallId: String,
        val cmIds: Set<Long>, val props: List<Prop>,
    )

    private data class Exp(val id: Long, val gameId: Long, val code: String, val name: String)

    // ------------------------------------------------------------------ HTTP

    private fun call(token: String, method: String, path: String, body: JSONObject? = null): Any {
        var attempt = 0
        while (true) {
            val b = Request.Builder().url(BASE + path)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
            val payload = (body?.toString() ?: "{}").toRequestBody(JSON)
            when (method) {
                "POST" -> b.post(payload)
                "PUT" -> b.put(payload)
                "DELETE" -> b.delete()
                else -> b.get()
            }
            client.newCall(b.build()).execute().use { r ->
                val txt = r.body?.string().orEmpty()
                if ((r.code == 429 || r.code == 503) && attempt < 3) {
                    attempt++
                    val wait = r.header("Retry-After")?.toLongOrNull() ?: 2L
                    Thread.sleep(minOf(wait, 10L) * 1000)
                    return@use
                }
                if (!r.isSuccessful) throw CtError(errorText(r.code, txt))
                return try {
                    JSONTokener(txt).nextValue() ?: JSONObject()
                } catch (e: Exception) {
                    JSONObject()
                }
            }
        }
    }

    private fun errorText(code: Int, body: String): String = when (code) {
        401, 403 -> "Token no válido o sin permisos"
        404 -> "No encontrado en CardTrader"
        429 -> "Demasiadas peticiones, espera unos segundos"
        else -> {
            val msg = runCatching {
                val o = JSONObject(body)
                o.optString("error").ifBlank { o.optString("errors").ifBlank { o.optString("message") } }
            }.getOrDefault("")
            "Error $code" + if (msg.isNotBlank()) ": $msg" else ""
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun JSONArray?.objs(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    // ------------------------------------------------------------------ Cuenta y stock

    /** Prueba el token. Devuelve el nombre de la cuenta/aplicación o lanza CtError. */
    suspend fun info(token: String): String = io {
        val o = call(token, "GET", "/info") as? JSONObject ?: throw CtError("Respuesta inesperada")
        o.optString("name").ifBlank { "CardTrader" }
    }

    suspend fun stock(token: String): List<StockItem> = io {
        val arr = call(token, "GET", "/products/export") as? JSONArray ?: JSONArray()
        arr.objs().map { o ->
            val props = o.optJSONObject("properties_hash")
            var lang = ""
            var foil = false
            props?.let { pr ->
                pr.keys().forEach { k ->
                    if (k.endsWith("language")) lang = pr.optString(k)
                    if (k.endsWith("foil")) foil = pr.optBoolean(k, false)
                }
            }
            StockItem(
                id = o.optLong("id"), blueprintId = o.optLong("blueprint_id"),
                name = o.optString("name_en"), quantity = o.optInt("quantity"),
                priceCents = o.optLong("price_cents"), currency = o.optString("price_currency", "EUR"),
                condition = props?.optString("condition").orEmpty(), language = lang, foil = foil,
                userId = o.optLong("user_id"),
            )
        }
    }

    // ------------------------------------------------------------------ Juegos, ediciones y blueprints

    private var gamesCache: Map<Game, Long>? = null
    private var expCache: List<Exp>? = null
    private val bpCache = ConcurrentHashMap<Long, List<Bp>>()

    private fun gameIds(token: String): Map<Game, Long> {
        gamesCache?.let { return it }
        val arr = call(token, "GET", "/games") as? JSONArray ?: JSONArray()
        val map = HashMap<Game, Long>()
        for (o in arr.objs()) {
            val n = (o.optString("display_name") + " " + o.optString("name")).lowercase()
            val g = when {
                "magic" in n -> Game.MTG
                "one piece" in n -> Game.ONE_PIECE
                "lorcana" in n -> Game.LORCANA
                "riftbound" in n -> Game.RIFTBOUND
                else -> null
            }
            if (g != null && g !in map) map[g] = o.optLong("id")
        }
        gamesCache = map
        return map
    }

    private fun expansions(token: String): List<Exp> {
        expCache?.let { return it }
        val arr = call(token, "GET", "/expansions") as? JSONArray ?: JSONArray()
        val list = arr.objs().map { Exp(it.optLong("id"), it.optLong("game_id"), it.optString("code"), it.optString("name")) }
        expCache = list
        return list
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "")

    private fun valuesOf(v: Any?): List<String> {
        if (v !is JSONArray) return emptyList()
        return (0 until v.length()).map { i ->
            val e = v.opt(i)
            if (e is JSONObject) e.optString("value", e.optString("name")) else e.toString()
        }
    }

    private fun parseProps(x: Any?): List<Prop> = when (x) {
        is JSONArray -> x.objs().map { Prop(it.optString("name"), valuesOf(it.opt("possible_values"))) }
        is JSONObject -> x.keys().asSequence().map { k -> Prop(k, valuesOf(x.optJSONObject(k)?.opt("possible_values"))) }.toList()
        else -> emptyList()
    }

    private fun blueprints(token: String, expansionId: Long): List<Bp> {
        bpCache[expansionId]?.let { return it }
        val arr = call(token, "GET", "/blueprints/export?expansion_id=$expansionId") as? JSONArray ?: JSONArray()
        val list = arr.objs().map { o ->
            val cm = o.optJSONArray("card_market_ids")
            val ids = HashSet<Long>()
            if (cm != null) for (i in 0 until cm.length()) cm.optLong(i).takeIf { it > 0 }?.let { ids += it }
            Bp(
                id = o.optLong("id"), name = o.optString("name"), expansionId = expansionId,
                scryfallId = o.optString("scryfall_id").takeIf { it != "null" }.orEmpty(),
                cmIds = ids, props = parseProps(o.opt("editable_properties")),
            )
        }
        bpCache[expansionId] = list
        return list
    }

    /** Busca la carta de la app en el catálogo de CardTrader (por Scryfall, Cardmarket o nombre). */
    suspend fun blueprint(token: String, card: Card): Bp? = io {
        val gid = gameIds(token)[card.game] ?: return@io null
        val all = expansions(token).filter { it.gameId == gid }
        var candidates: List<Exp> = emptyList()
        if (card.game == Game.MTG) candidates = all.filter { it.code.equals(card.setCode, true) }
        if (candidates.isEmpty()) candidates = all.filter { norm(it.name) == norm(card.setName) && card.setName.isNotBlank() }
        // Sin edición reconocible: en los juegos pequeños se recorren todas
        val scan = if (candidates.isNotEmpty()) candidates else if (card.game == Game.MTG) emptyList() else all
        for (exp in scan) {
            val bps = blueprints(token, exp.id)
            if (card.apiId.isNotBlank() && card.game == Game.MTG) {
                bps.firstOrNull { it.scryfallId.equals(card.apiId, true) }?.let { return@io it }
            }
            card.cardmarketId?.let { cm -> bps.firstOrNull { cm in it.cmIds }?.let { return@io it } }
        }
        // Último recurso: mismo nombre dentro de la edición encontrada (solo si es único)
        if (candidates.isNotEmpty()) {
            val n = norm(card.oracleName.ifBlank { card.name })
            val same = candidates.flatMap { blueprints(token, it.id) }.filter { norm(it.name) == n }
            if (same.size == 1) return@io same.first()
        }
        null
    }

    // ------------------------------------------------------------------ Mercado y precios

    /** Ofertas actuales de la carta, de la más barata a la más cara. */
    suspend fun offers(token: String, blueprintId: Long, foil: Boolean): List<Offer> = io {
        val o = call(token, "GET", "/marketplace/products?blueprint_id=$blueprintId&foil=$foil") as? JSONObject
            ?: return@io emptyList()
        val arr = o.optJSONArray(blueprintId.toString()) ?: o.keys().asSequence().firstNotNullOfOrNull { o.optJSONArray(it) }
        arr.objs().map { p ->
            val props = p.optJSONObject("properties_hash")
            var lang = ""
            props?.let { pr -> pr.keys().forEach { k -> if (k.endsWith("language")) lang = pr.optString(k) } }
            val u = p.optJSONObject("user")
            Offer(
                priceCents = p.optJSONObject("price")?.optLong("cents") ?: 0L,
                quantity = p.optInt("quantity"), condition = props?.optString("condition").orEmpty(), language = lang,
                seller = u?.optString("username").orEmpty(), sellerId = u?.optLong("id") ?: 0L,
                country = u?.optString("country_code").orEmpty(),
            )
        }.filter { it.priceCents > 0 }.sortedBy { it.priceCents }
    }

    /** Filtra las ofertas por idioma y estado (si no queda ninguna, devuelve todas). */
    fun comparable(offers: List<Offer>, language: String, condition: String, myUserId: Long): List<Offer> {
        val others = offers.filter { myUserId == 0L || it.sellerId != myUserId }
        val langs = languageCandidates(language).map { it.lowercase() }
        val byLang = others.filter { it.language.isBlank() || it.language.lowercase() in langs }.ifEmpty { others }
        val conds = conditionCandidates(condition)
        val byCond = byLang.filter { o -> conds.any { it == o.condition.lowercase() } }
        return byCond.ifEmpty { byLang }
    }

    /**
     * Precio para quedar en la posición [position] (1 = la más barata): justo por debajo de la oferta que
     * hay en esa posición. Si hay menos ofertas que la posición pedida, se iguala la más cara.
     */
    fun suggest(offers: List<Offer>, position: Int, undercutCents: Long, minCents: Long): Long? {
        if (offers.isEmpty()) return null
        val pos = position.coerceAtLeast(1)
        val p = if (offers.size < pos) offers.last().priceCents else offers[pos - 1].priceCents - undercutCents
        return maxOf(p, minCents)
    }

    // ------------------------------------------------------------------ Subir y cambiar precio

    private val CT_CONDITIONS = mapOf(
        "MT" to listOf("mint"),
        "NM" to listOf("near mint"),
        "EX" to listOf("excellent", "slightly played", "lightly played", "light played"),
        "GD" to listOf("good", "moderately played"),
        "LP" to listOf("light played", "lightly played", "slightly played"),
        "PL" to listOf("played", "moderately played"),
        "PO" to listOf("poor", "heavily played"),
    )

    fun conditionCandidates(c: String): List<String> = CT_CONDITIONS[c.uppercase()] ?: listOf(c.lowercase())

    private val CT_LANGS = mapOf(
        "English" to listOf("en"), "Spanish" to listOf("es"), "French" to listOf("fr"), "German" to listOf("de"),
        "Italian" to listOf("it"), "Portuguese" to listOf("pt"), "Japanese" to listOf("jp", "ja"),
        "Korean" to listOf("kr", "ko"), "Russian" to listOf("ru"),
        "S-Chinese" to listOf("zh-cn", "zhs", "cn", "zh"), "T-Chinese" to listOf("zh-tw", "zht", "tw"),
    )

    /** Nombre de idioma de la app a partir del código de CardTrader (en, es, jp…). */
    fun languageNameOf(code: String): String =
        CT_LANGS.entries.firstOrNull { e -> e.value.any { it == code.lowercase() } }?.key ?: "English"

    /** Código de estado de la app (NM, EX…) a partir del texto de CardTrader ("Near Mint"…). */
    fun conditionCodeOf(text: String): String =
        CT_CONDITIONS.entries.firstOrNull { e -> text.lowercase() in e.value }?.key ?: "NM"

    fun languageCandidates(l: String): List<String> = CT_LANGS[l] ?: listOf("en")

    private fun pick(values: List<String>, candidates: List<String>): String? {
        for (c in candidates) values.firstOrNull { it.equals(c, true) }?.let { return it }
        for (c in candidates) values.firstOrNull { it.contains(c, true) }?.let { return it }
        return null
    }

    private fun titleCase(s: String) = s.split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    private fun propsFor(bp: Bp, game: Game, condition: String, language: String, foil: Boolean): JSONObject {
        val o = JSONObject()
        val props = bp.props.ifEmpty {
            if (game == Game.MTG) listOf(Prop("condition", emptyList()), Prop("mtg_language", emptyList()), Prop("mtg_foil", emptyList()))
            else emptyList()
        }
        for (p in props) {
            val n = p.name.lowercase()
            when {
                n == "condition" -> {
                    val cands = conditionCandidates(condition)
                    (if (p.values.isEmpty()) titleCase(cands.first()) else pick(p.values, cands))?.let { o.put(p.name, it) }
                }
                n.endsWith("language") -> {
                    val cands = languageCandidates(language)
                    (if (p.values.isEmpty()) cands.first() else pick(p.values, cands))?.let { o.put(p.name, it) }
                }
                n.endsWith("foil") -> o.put(p.name, foil)
            }
        }
        return o
    }

    /** Crea el producto en tu inventario. Devuelve un aviso (o "") si todo fue bien; lanza CtError si falla. */
    suspend fun create(
        token: String, bp: Bp, game: Game, priceEuros: Double, quantity: Int,
        condition: String, language: String, foil: Boolean,
    ): String = io {
        val body = JSONObject()
            .put("blueprint_id", bp.id)
            .put("price", Math.round(priceEuros * 100) / 100.0)
            .put("quantity", quantity)
            .put("properties", propsFor(bp, game, condition, language, foil))
        val r = call(token, "POST", "/products", body) as? JSONObject
        val warnings = r?.opt("warnings")
        if (r != null && r.optString("result").equals("error", true)) throw CtError("CardTrader rechazó la carta")
        if (warnings is JSONArray && warnings.length() > 0) warnings.toString() else ""
    }

    suspend fun setPrice(token: String, productId: Long, priceEuros: Double) = io {
        val body = JSONObject().put("price", Math.round(priceEuros * 100) / 100.0)
        call(token, "PUT", "/products/$productId", body)
        Unit
    }

    /** Cambia el precio y/o la cantidad de un producto tuyo (null = no tocar). */
    suspend fun update(token: String, productId: Long, priceEuros: Double?, quantity: Int?) = io {
        val body = JSONObject()
        priceEuros?.let { body.put("price", Math.round(it * 100) / 100.0) }
        quantity?.let { body.put("quantity", it) }
        call(token, "PUT", "/products/$productId", body)
        Unit
    }

    /** Elimina el producto de tu inventario (sea cual sea su cantidad). */
    suspend fun delete(token: String, productId: Long) = io {
        call(token, "DELETE", "/products/$productId")
        Unit
    }
}
