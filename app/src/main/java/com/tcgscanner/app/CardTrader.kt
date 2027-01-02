package com.tcgscanner.app

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import android.util.JsonToken as JT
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
        val gameId: Long = 0L, val collector: String = "",
    )

    data class Offer(
        val priceCents: Long, val quantity: Int, val condition: String, val language: String,
        val seller: String, val sellerId: Long, val country: String,
        val zero: Boolean = false,   // vende por CardTrader Zero (can_sell_via_hub)
        val foil: Boolean = false,
    )

    data class Prop(val name: String, val values: List<String>)

    data class Bp(
        val id: Long, val name: String, val expansionId: Long, val scryfallId: String,
        val cmIds: Set<Long>, val props: List<Prop>, val imageUrl: String = "",
        val number: String = "", val expCode: String = "",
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
                if (!r.isSuccessful) { AppLog.i("cardtrader", "HTTP ${r.code} en $path"); throw CtError(errorText(r.code, txt)) }
                return try {
                    val v = JSONTokener(txt).nextValue() ?: JSONObject()
                    // Algunas rutas (p. ej. /games) envuelven la lista en {"array":[...]}
                    if (v is JSONObject && v.length() == 1 && v.optJSONArray("array") != null) v.getJSONArray("array") else v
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

    // ------------------------------------------------------------------ Pedidos (como vendedor)

    data class OrderItem(
        val id: Long, val name: String, val expansion: String, val quantity: Int, val props: String,
        val priceText: String, val blueprintId: Long, val scryfallId: String, val description: String,
        val rarity: String = "", val number: String = "", val priceCents: Long = 0,
        val expansionId: Long = 0,
    )
    data class Order(
        val id: Long, val code: String, val state: String, val zero: Boolean, val buyer: String,
        val paidAt: String, val sentAt: String, val total: String, val packing: String, val size: Int,
        val address: String, val shipping: String, val tracking: String, val tracked: Boolean, val items: List<OrderItem>,
    )

    private fun money(x: Any?): String = when (x) {
        is JSONObject -> x.optString("formatted").ifBlank {
            val c = x.optLong("cents"); String.format(java.util.Locale("es", "ES"), "%.2f %s", c / 100.0, if (x.optString("currency") == "EUR" || x.optString("currency").isBlank()) "€" else x.optString("currency"))
        }
        is String -> x
        else -> ""
    }

    // Solo lo que importa para preparar el pedido: estado, idioma y foil/firmada/alterada
    private fun propsText(x: Any?): String {
        val o = x as? JSONObject ?: return ""
        val out = mutableListOf<String>()
        o.optString("condition").takeIf { it.isNotBlank() && it != "null" }?.let { out += it }
        for (k in o.keys()) if (k.endsWith("language")) o.optString(k).takeIf { it.isNotBlank() && it != "null" }?.let { out += it.uppercase() }
        for (k in o.keys()) if (o.opt(k) == true && (k.endsWith("foil") || k == "signed" || k == "altered" || k.endsWith("first_edition")))
            out += when { k.endsWith("foil") -> "Foil"; k == "signed" -> "Firmada"; k == "altered" -> "Alterada"; else -> "1ª ed." }
        return out.joinToString(" · ")
    }

    private fun orderOf(o: JSONObject): Order {
        val addr = o.optJSONObject("order_shipping_address")
        val ship = o.optJSONObject("order_shipping_method")
        fun s(k: String) = o.optString(k).takeIf { it != "null" }.orEmpty()
        return Order(
            id = o.optLong("id"), code = s("code"), state = s("state"), zero = o.optBoolean("via_cardtrader_zero"),
            buyer = o.optJSONObject("buyer")?.optString("username").orEmpty(),
            // Zero pendiente no trae paid_at: se usa la fecha de creación (del pedido o de su primera carta)
            paidAt = s("paid_at").ifBlank { s("created_at") }.ifBlank {
                o.optJSONArray("order_items").objs().map { it.optString("created_at") }.filter { it.isNotBlank() && it != "null" }.minOrNull().orEmpty()
            }, sentAt = s("sent_at"),
            total = money(o.opt("seller_total")).ifBlank { s("formatted_total") },
            packing = s("packing_number"), size = o.optInt("size"),
            address = addr?.let { a ->
                listOf(a.optString("name"), a.optString("street"), (a.optString("zip") + " " + a.optString("city")).trim(),
                    a.optString("state_or_province"), a.optString("country"), a.optString("note"))
                    .filter { it.isNotBlank() && it != "null" }.joinToString("\n")
            }.orEmpty(),
            shipping = ship?.optString("name").orEmpty().takeIf { it != "null" }.orEmpty(),
            tracking = ship?.optString("tracking_code").orEmpty().takeIf { it != "null" }.orEmpty(),
            tracked = ship?.optBoolean("tracked") == true,
            items = o.optJSONArray("order_items").objs().map { i ->
                val cents = itemCents(i)
                val exp = i.opt("expansion")
                OrderItem(
                    id = i.optLong("id"), name = i.optString("name"),
                    expansion = when (exp) {
                        is JSONObject -> exp.optString("name_en").ifBlank { exp.optString("name") }
                        is String -> exp
                        else -> ""
                    }.takeIf { it != "null" }.orEmpty(),
                    expansionId = (exp as? JSONObject)?.optLong("id")?.takeIf { it > 0 } ?: i.optLong("expansion_id"),
                    quantity = i.optInt("quantity", 1), props = propsText(i.opt("properties")),
                    priceText = i.optString("formatted_price").takeIf { it.isNotBlank() && it != "null" }
                        ?: money(i.opt("seller_price")).ifBlank { if (cents > 0) String.format(java.util.Locale("es", "ES"), "%.2f €", cents / 100.0) else "" },
                    blueprintId = i.optLong("blueprint_id"), scryfallId = i.optString("scryfall_id").takeIf { it != "null" }.orEmpty(),
                    description = i.optString("description").takeIf { it != "null" }.orEmpty(),
                    rarity = i.optJSONObject("properties")?.let { pr ->
                        pr.keys().asSequence().firstOrNull { it.endsWith("rarity") }?.let { pr.optString(it) }
                    }?.takeIf { it != "null" }.orEmpty(),
                    number = i.optJSONObject("properties")?.optString("collector_number")?.takeIf { it != "null" }.orEmpty(),
                    priceCents = cents,
                )
            },
        )
    }

    private var itemKeysLogged = false

    /** Precio de una carta del pedido: CardTrader lo da con distintos nombres según el tipo de pedido. */
    private fun itemCents(i: JSONObject): Long {
        for (k in listOf("seller_price", "price", "buyer_price", "unit_price", "seller_unit_price")) {
            when (val v = i.opt(k)) {
                is JSONObject -> v.optLong("cents").takeIf { it > 0 }?.let { return it }
                is Number -> if (v.toDouble() > 0) return if (v is Double || v is Float) Math.round(v.toDouble() * 100) else v.toLong()
                is String -> v.replace(",", ".").filter { it.isDigit() || it == '.' }.toDoubleOrNull()?.takeIf { it > 0 }?.let { return Math.round(it * 100) }
            }
        }
        for (k in listOf("price_cents", "seller_price_cents", "unit_price_cents")) i.optLong(k).takeIf { it > 0 }?.let { return it }
        if (!itemKeysLogged) {
            itemKeysLogged = true
            AppLog.i("cardtrader", "Carta de pedido sin precio reconocible; campos: " + i.keys().asSequence().joinToString(",") { k ->
                val v = i.opt(k); if (v is JSONObject || v is JSONArray) k else "$k=${v.toString().take(20)}"
            })
        }
        return 0L
    }

    /** Imágenes y edición de las cartas de los pedidos que no están en tu stock (vendidas, agotadas…). */
    suspend fun loadOrderImages(token: String, items: List<OrderItem>) {
        val missing = items.filter { it.blueprintId > 0 && meta[it.blueprintId]?.image.isNullOrBlank() && it.blueprintId !in tried }
        if (missing.isEmpty()) return
        val exps = runCatching { io { gameIds(token); expansions(token) }.associateBy { it.id } }.getOrDefault(emptyMap())
        val wanted = missing.map { it.blueprintId }.toHashSet()
        // Por edición: una consulta sirve para todas sus cartas
        val byExp = HashMap<Long, MutableList<OrderItem>>()
        for (it in missing) {
            val eid = it.expansionId.takeIf { e -> e > 0 }
                ?: exps.values.firstOrNull { e -> it.expansion.isNotBlank() && norm(e.name) == norm(it.expansion) }?.id
                ?: runCatching { io { expansionIdOf(token, it.blueprintId) } }.getOrDefault(0L)
            if (eid > 0) byExp.getOrPut(eid) { mutableListOf() } += it else tried += it.blueprintId
        }
        for ((eid, list) in byExp) {
            val found = runCatching { io { blueprints(token, eid) } }.getOrDefault(emptyList()).filter { it.id in wanted }
            val e = exps[eid]
            withContext(Dispatchers.Main) {
                for (bp in found) meta[bp.id] = BpInfo(eid, e?.name.orEmpty(), e?.code.orEmpty(), bp.imageUrl)
            }
            list.filter { i -> found.none { it.id == i.blueprintId } }.forEach { tried += it.blueprintId }
        }
        withContext(Dispatchers.IO) { saveInfo() }
    }

    /** Pedidos en los que eres el vendedor, los más recientes primero. state = null para todos. */
    suspend fun orders(token: String, state: String?, maxPages: Int = 10): List<Order> = io {
        // Se piden todas las páginas (100 por página) hasta que no quedan más
        val out = mutableListOf<Order>()
        for (page in 1..maxPages) {
            val q = "/orders?order_as=seller&sort=date.desc&limit=100&page=$page" + (state?.let { "&state=$it" } ?: "")
            val got = (call(token, "GET", q) as? JSONArray).objs().map { orderOf(it) }
            out += got
            if (got.size < 100) break
        }
        out
    }

    /** Día local (aaaa-mm-dd) de una fecha ISO de CardTrader (viene en UTC). */
    fun localDay(iso: String): String = runCatching {
        java.time.OffsetDateTime.parse(iso).atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDate().toString()
    }.getOrElse { iso.take(10) }

    suspend fun setTracking(token: String, id: Long, code: String) = io {
        call(token, "PUT", "/orders/$id/tracking_code", JSONObject().put("tracking_code", code)); Unit
    }

    suspend fun ship(token: String, id: Long): Order? = io {
        (call(token, "PUT", "/orders/$id/ship") as? JSONObject)?.let { orderOf(it) }
    }

    private fun JSONArray?.objs(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    // ------------------------------------------------------------------ Cuenta y stock

    /** Prueba el token. Devuelve el nombre de la cuenta/aplicación o lanza CtError. */
    suspend fun info(token: String): String = io {
        val o = call(token, "GET", "/info") as? JSONObject ?: throw CtError("Respuesta inesperada")
        o.optString("name").ifBlank { "CardTrader" }
    }

    /** Tu inventario, leído en streaming (con miles de productos el JSON es muy grande). */
    suspend fun stock(token: String): List<StockItem> = io {
        val out = ArrayList<StockItem>()
        stream(token, "/products/export") { jr ->
            if (jr.peek() != JT.BEGIN_ARRAY) { jr.skipValue(); return@stream }
            jr.beginArray()
            while (jr.hasNext()) readStock(jr)?.let { out += it }
            jr.endArray()
        }
        out
    }

    private fun readStock(jr: android.util.JsonReader): StockItem? {
        if (jr.peek() != JT.BEGIN_OBJECT) { jr.skipValue(); return null }
        var id = 0L; var bp = 0L; var name = ""; var qty = 0; var cents = 0L; var cur = "EUR"
        var cond = ""; var lang = ""; var foil = false; var user = 0L; var game = 0L; var cn = ""
        jr.beginObject()
        while (jr.hasNext()) {
            val k = jr.nextName()
            val t = jr.peek()
            when {
                t == JT.NULL -> jr.skipValue()
                k == "id" && t == JT.NUMBER -> id = jr.nextLong()
                k == "blueprint_id" && t == JT.NUMBER -> bp = jr.nextLong()
                k == "name_en" && t == JT.STRING -> name = jr.nextString()
                k == "quantity" && t == JT.NUMBER -> qty = jr.nextInt()
                k == "price_cents" && t == JT.NUMBER -> cents = jr.nextLong()
                k == "price_currency" && t == JT.STRING -> cur = jr.nextString()
                k == "user_id" && t == JT.NUMBER -> user = jr.nextLong()
                k == "game_id" && t == JT.NUMBER -> game = jr.nextLong()
                k == "properties_hash" && t == JT.BEGIN_OBJECT -> {
                    jr.beginObject()
                    while (jr.hasNext()) {
                        val pk = jr.nextName()
                        val pt = jr.peek()
                        when {
                            pk == "condition" && pt == JT.STRING -> cond = jr.nextString()
                            pk == "collector_number" && pt == JT.STRING -> cn = jr.nextString()
                            pk.endsWith("language") && pt == JT.STRING -> lang = jr.nextString()
                            pk.endsWith("foil") && pt == JT.BOOLEAN -> foil = jr.nextBoolean()
                            else -> jr.skipValue()
                        }
                    }
                    jr.endObject()
                }
                else -> jr.skipValue()
            }
        }
        jr.endObject()
        return StockItem(id, bp, name, qty, cents, cur, cond, lang, foil, user, game, cn)
    }

    private fun stream(token: String, path: String, read: (android.util.JsonReader) -> Unit) {
        var attempt = 0
        while (true) {
            val req = Request.Builder().url(BASE + path)
                .header("Authorization", "Bearer $token").header("Accept", "application/json").get().build()
            val retry = client.newCall(req).execute().use { r ->
                if ((r.code == 429 || r.code == 503) && attempt < 3) {
                    attempt++
                    Thread.sleep(minOf(r.header("Retry-After")?.toLongOrNull() ?: 2L, 10L) * 1000)
                    return@use true
                }
                if (!r.isSuccessful) throw CtError(errorText(r.code, ""))
                val body = r.body ?: return@use false
                android.util.JsonReader(body.charStream()).use { read(it) }
                false
            }
            if (!retry) return
        }
    }

    // ------------------------------------------------------------------ Juegos, ediciones y blueprints

    private var gamesCache: Map<Game, Long>? = null
    private var expCache: List<Exp>? = null
    private val bpCache = ConcurrentHashMap<Long, List<Bp>>()
    private val cmOf = ConcurrentHashMap<Long, Long>()   // blueprint → id de Cardmarket (0 = no tiene)

    /**
     * Precio de tendencia de Cardmarket (en céntimos) de una carta de tu stock: CardTrader no lo da,
     * pero cada blueprint trae su id de Cardmarket y la app ya tiene la guía de precios de Cardmarket.
     */
    suspend fun trendCents(token: String, item: StockItem): Long? = io {
        val game = gameIds(token).entries.firstOrNull { it.value == item.gameId }?.key ?: return@io null
        val cm = cmOf[item.blueprintId] ?: run {
            val eid = meta[item.blueprintId]?.expansionId?.takeIf { it > 0 } ?: expansionIdOf(token, item.blueprintId)
            val list = if (eid > 0) blueprints(token, eid) else emptyList()
            list.forEach { b -> cmOf[b.id] = b.cmIds.firstOrNull() ?: 0L }
            cmOf[item.blueprintId] ?: 0L.also { cmOf[item.blueprintId] = 0L }
        }
        if (cm <= 0L) return@io null
        val p = Cardmarket.catalog(game)?.prices?.get(cm) ?: return@io null
        val eur = (if (item.foil) p.trendFoil ?: p.trend else p.trend ?: p.avg) ?: return@io null
        (eur * 100).toLong().takeIf { it > 0 }
    }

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
                "pokemon" in n || "pokémon" in n -> Game.POKEMON
                "palworld" in n -> Game.PALWORLD
                else -> null
            }
            if (g != null && g !in map) map[g] = o.optLong("id")
        }
        gamesCache = map
        gameNames.putAll(arr.objs().associate { it.optLong("id") to it.optString("display_name").ifBlank { it.optString("name") } })
        return map
    }

    /** Nombre de cada juego de CardTrader por id (se rellena al cargar los juegos). */
    val gameNames = ConcurrentHashMap<Long, String>()

    suspend fun loadGames(token: String) = io { gameIds(token); Unit }

    fun gameOf(gameId: Long): Game? = gamesCache?.entries?.firstOrNull { it.value == gameId }?.key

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

    private val expCodeOf = HashMap<Long, String>()
    /** Nombre sin el añadido entre paréntesis de CardTrader («Wisdom of Ages (Promo Pack)» → «wisdomofages»). */
    private fun baseName(s: String) = norm(s.replace(Regex("""\s*\(.*?\)\s*$"""), ""))

    /** Tipo de promo según Scryfall: número acabado en «p» = Promo Pack, en «s» = presentación (prerelease). */
    private fun promoKind(card: Card): String? {
        val n = card.number.lowercase()
        return when {
            n.endsWith("p") || card.versionLabel.contains("promo pack", true) -> "promo pack"
            n.endsWith("s") || card.versionLabel.contains("prerelease", true) -> "prerelease"
            else -> null
        }
    }

    /**
     * Entre varias versiones con el mismo nombre (la normal y las promos), la buena:
     * mismo número; si no, la del mismo tipo de promo; si la carta no es promo, la que no lleva paréntesis.
     */
    private fun pickVersion(card: Card, list: List<Bp>): Bp? {
        if (list.isEmpty()) return null
        list.firstOrNull { sameNumber(it.number, card.number) }?.let { return it }
        val kind = promoKind(card)
        if (kind != null) list.filter { it.name.contains(kind, true) }.let { if (it.size == 1) return it.first() }
        // Si la carta es promo y solo hay la normal, no se acepta: mejor elegirla a mano
        val plain = list.filter { !it.name.contains("(") }
        if (kind == null && plain.size == 1 && !numberClash(plain.first().number, card.number)) return plain.first()
        if (list.size == 1 && !numberClash(list.first().number, card.number) && (kind == null || list.first().name.contains(kind, true))) return list.first()
        return null
    }

    /** Los dos números se conocen y son distintos (sin contar ceros delante ni letras como la «p» de las promos). */
    private fun numberClash(a: String, b: String): Boolean {
        val x = a.filter { it.isDigit() }.trimStart('0'); val y = b.filter { it.isDigit() }.trimStart('0')
        return x.isNotEmpty() && y.isNotEmpty() && x != y
    }
    private fun sameNumber(a: String, b: String) =
        a.isNotBlank() && b.isNotBlank() && a.trimStart('0').equals(b.trimStart('0'), true)

    /** Versiones con el mismo nombre en CardTrader, para elegir a mano cuando no se encuentra sola. */
    suspend fun alternatives(token: String, card: Card): List<Bp> = io {
        val gid = gameIds(token)[card.game] ?: return@io emptyList()
        val all = expansions(token).filter { it.gameId == gid }
        all.forEach { expCodeOf[it.id] = it.code }
        val n = norm(card.oracleName.ifBlank { card.name })
        val core = card.setCode.lowercase().removePrefix("p").removePrefix("t")
        val hint = norm(card.setName.substringBefore(" ")).take(8)
        val exps = all.filter {
            it.code.equals(card.setCode, true) || (core.length >= 2 && it.code.equals(core, true)) ||
                (card.setName.isNotBlank() && norm(it.name) == norm(card.setName)) ||
                (hint.length >= 3 && norm(it.name).contains(hint))
        }.take(12)
        exps.flatMap { e -> blueprints(token, e.id).filter { baseName(it.name) == n } }
            .sortedWith(compareBy({ !it.expCode.equals(card.setCode, true) }, { !sameNumber(it.number, card.number) }))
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
                imageUrl = imageOf(o.opt("image_url")).ifBlank { imageOf(o.opt("image")) },
                number = o.optJSONObject("fixed_properties")?.optString("collector_number")?.takeIf { it != "null" }.orEmpty(),
                expCode = expCodeOf[expansionId].orEmpty(),
            )
        }
        bpCache[expansionId] = list
        return list
    }

    // ================================================================ Palworld: el catálogo sale de CardTrader

    /** Token para leer el catálogo (lo pone la app al arrancar y al cambiarlo). Solo se usa en este móvil. */
    @Volatile var dataToken: String = ""

    private val pwFixed = ConcurrentHashMap<Long, JSONObject>()          // blueprint → fixed_properties (rareza…)
    private val pwCategory = ConcurrentHashMap<Long, Long>()             // blueprint → categoría
    private var pwCategoryNames: Map<Long, String>? = null

    private fun pwExps(): List<Exp> {
        val t = dataToken.ifBlank { return emptyList() }
        val gid = gameIds(t)[Game.PALWORLD] ?: return emptyList()
        return expansions(t).filter { it.gameId == gid }.also { l -> l.forEach { expCodeOf[it.id] = it.code } }
    }

    private fun pwCategories(gid: Long): Map<Long, String> = pwCategoryNames ?: runCatching {
        (call(dataToken, "GET", "/categories?game_id=$gid") as? JSONArray).objs().associate { it.optLong("id") to it.optString("name") }
    }.getOrDefault(emptyMap()).also { if (it.isNotEmpty()) pwCategoryNames = it }

    private fun pwBlueprints(exp: Exp): List<Bp> {
        bpCache[exp.id]?.let { if (it.isNotEmpty()) return it }
        var arr = call(dataToken, "GET", "/blueprints/export?expansion_id=${exp.id}") as? JSONArray ?: JSONArray()
        if (arr.length() == 0) arr = runCatching { call(dataToken, "GET", "/blueprints?expansion_id=${exp.id}") as? JSONArray }.getOrNull() ?: arr
        for (o in arr.objs()) {
            o.optJSONObject("fixed_properties")?.let { pwFixed[o.optLong("id")] = it }
            pwCategory[o.optLong("id")] = o.optLong("category_id")
        }
        val list = arr.objs().map { o ->
            val cm = o.optJSONArray("card_market_ids")
            val ids = HashSet<Long>()
            if (cm != null) for (i in 0 until cm.length()) cm.optLong(i).takeIf { it > 0 }?.let { ids += it }
            val fx = o.optJSONObject("fixed_properties")
            val num = fx?.optString("collector_number")?.takeIf { it.isNotBlank() && it != "null" }
                ?: fx?.keys()?.asSequence()?.firstOrNull { it.contains("number") || it.contains("code") }?.let { fx.optString(it) }?.takeIf { it != "null" }
                ?: Regex("""\b[A-Z]{2,6}\d{0,2}-\d{3}\b""").find(o.optString("name"))?.value.orEmpty()
            Bp(
                id = o.optLong("id"), name = o.optString("name"), expansionId = exp.id, scryfallId = "",
                cmIds = ids, props = parseProps(o.opt("editable_properties")),
                imageUrl = imageOf(o.opt("image_url")).ifBlank { imageOf(o.opt("image")) },
                number = num, expCode = exp.code,
            )
        }
        if (list.isNotEmpty()) bpCache[exp.id] = list
        else AppLog.i("palworld", "CardTrader no devuelve cartas para ${exp.code} «${exp.name}» (id ${exp.id})")
        return list
    }

    fun palworldSets(): List<SetInfo> = runCatching {
        // El código lleva delante el id de CardTrader («1234:EBP01»): puede haber ediciones con el mismo código
        pwExps().reversed().map { SetInfo(Game.PALWORLD, "${it.id}:${it.code.ifBlank { "?" }}", it.name) }
    }.getOrDefault(emptyList())

    private fun pwCard(bp: Bp, exp: Exp, prices: Pair<Long?, Long?>? = null): Card {
        val fx = pwFixed[bp.id]
        val rarity = fx?.keys()?.asSequence()?.firstOrNull { it.contains("rarity") }?.let { fx.optString(it) }?.takeIf { it != "null" }.orEmpty()
        val cat = pwCategoryNames?.get(pwCategory[bp.id] ?: 0L).orEmpty()
        return Card(
            game = Game.PALWORLD, key = "pw:${bp.id}", name = bp.name, setName = exp.name,
            number = bp.number, setCode = "${exp.id}:${exp.code.ifBlank { "?" }}", rarity = rarity,
            imageUrl = bp.imageUrl.ifBlank { null },
            prices = prices?.let { listOf(PriceRow("CardTrader", it.first?.div(100.0), it.second?.div(100.0), "EUR")) } ?: emptyList(),
            typeLine = cat, apiId = bp.id.toString(), cardmarketId = bp.cmIds.firstOrNull(), oracleName = bp.name,
        )
    }

    /** Precio más bajo (normal, foil) de cada carta de la edición, en una consulta. */
    private fun pwPrices(exp: Exp): Map<Long, Pair<Long?, Long?>> = runCatching {
        expansionOffersSync(dataToken, exp.id, null).mapValues { (_, l) ->
            l.filter { !it.foil }.minOfOrNull { it.priceCents } to l.filter { it.foil }.minOfOrNull { it.priceCents }
        }
    }.getOrDefault(emptyMap())

    fun palworldSetCards(code: String, withPrices: Boolean = true): List<Card> = runCatching {
        val exps = pwExps()
        val exp = exps.firstOrNull { it.id.toString() == code.substringBefore(':') }
            ?: exps.firstOrNull { it.code.equals(code.substringAfter(':'), true) }
            ?: run { AppLog.i("palworld", "Edición $code no encontrada entre ${exps.size}"); return emptyList() }
        pwCategories(exp.gameId)
        val bps = pwBlueprints(exp)
        val pr = if (withPrices) pwPrices(exp) else emptyMap()
        AppLog.i("palworld", "${exp.code} «${exp.name}» (id ${exp.id}): ${bps.size} cartas/productos, ${pr.size} con precio")
        bps.map { pwCard(it, exp, pr[it.id]) }.sortedWith(compareBy({ it.typeLine.contains("single", true).not() }, { it.number }))
    }.getOrElse { AppLog.i("palworld", "Error al leer ${code}: ${it.message}"); emptyList() }

    private fun pwAll(): List<Pair<Bp, Exp>> = pwExps().flatMap { e -> runCatching { pwBlueprints(e) }.getOrDefault(emptyList()).map { it to e } }

    /** Por el código impreso (EBP01-001): todas sus versiones (normal, paralelas…), con precio. */
    fun palworldByCode(code: String): List<Card> = runCatching {
        val c = norm(code)
        val digits = code.substringAfterLast('-')
        val pre = norm(code.substringBeforeLast('-'))
        val hits = pwAll().filter { (bp, e) ->
            norm(bp.number) == c || norm(bp.number).startsWith(c) ||
                (bp.number.trimStart('0') == digits.trimStart('0') && (norm(e.code).contains(pre) || norm(e.name).contains(pre)))
        }
        pwWithPrices(hits)
    }.getOrDefault(emptyList())

    fun palworldSearch(q: String): List<Card> = runCatching {
        val n = norm(q)
        pwWithPrices(pwAll().filter { (bp, _) -> norm(bp.name).contains(n) || norm(bp.number) == n }.take(60))
    }.getOrDefault(emptyList())

    private fun pwWithPrices(hits: List<Pair<Bp, Exp>>): List<Card> {
        val byExp = hits.groupBy { it.second }
        return byExp.flatMap { (e, l) -> val pr = pwPrices(e); l.map { (bp, _) -> pwCard(bp, e, pr[bp.id]) } }
    }

    fun palworldRefresh(card: Card): Card? = runCatching {
        val id = card.apiId.toLongOrNull() ?: return null
        val all = call(dataToken, "GET", "/marketplace/products?blueprint_id=$id") as? JSONObject ?: return null
        val arr = (all.optJSONArray(id.toString()) ?: all.keys().asSequence().firstNotNullOfOrNull { all.optJSONArray(it) }).objs().map { parseOffer(it) }
        val n = arr.filter { !it.foil && it.priceCents > 0 }.minOfOrNull { it.priceCents }
        val f = arr.filter { it.foil && it.priceCents > 0 }.minOfOrNull { it.priceCents }
        card.copy(prices = listOf(PriceRow("CardTrader", n?.div(100.0), f?.div(100.0), "EUR")))
    }.getOrNull()

    /** Busca la carta de la app en el catálogo de CardTrader (por Scryfall, Cardmarket o nombre). */
    suspend fun blueprint(token: String, card: Card): Bp? = io {
        // Palworld: la carta ya es un blueprint de CardTrader
        if (card.game == Game.PALWORLD) {
            val id = card.apiId.toLongOrNull()
            if (id != null) {
                if (dataToken.isBlank()) dataToken = token
                pwAll().firstOrNull { it.first.id == id }?.let { return@io it.first }
            }
        }
        val gid = gameIds(token)[card.game] ?: run {
            AppLog.i("cardtrader", "Sin id de juego para ${card.game}: CardTrader devolvió ${gameIds(token).size} juegos")
            return@io null
        }
        val all = expansions(token).filter { it.gameId == gid }
        all.forEach { expCodeOf[it.id] = it.code }
        if (all.isEmpty()) AppLog.i("cardtrader", "Sin ediciones para el juego $gid (de ${expansions(token).size} en total)")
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
        val n = norm(card.oracleName.ifBlank { card.name })
        if (candidates.isNotEmpty()) {
            // Mismo nombre (contando las versiones «(Promo Pack)», «(Prerelease)»…): se elige por número o tipo de promo
            val same = candidates.flatMap { blueprints(token, it.id) }.filter { baseName(it.name) == n }
            pickVersion(card, same)?.let { return@io it }
        }
        // Promos y ediciones especiales (PECL, PMH3...): CardTrader suele tenerlas dentro de la edición normal
        if (card.game == Game.MTG) {
            val baseCode = card.setCode.lowercase().removePrefix("p").removePrefix("t")
            val baseName = norm(card.setName.replace(Regex("(?i)\\s*(promos?|tokens?|commander)\\s*$"), ""))
            val parents = all.filter { (baseCode.length >= 2 && it.code.equals(baseCode, true) && !candidates.contains(it)) ||
                (baseName.length >= 4 && norm(it.name) == baseName && !candidates.contains(it)) }
            for (exp in parents) {
                val bps = blueprints(token, exp.id)
                if (card.apiId.isNotBlank()) bps.firstOrNull { it.scryfallId.equals(card.apiId, true) }?.let { return@io it }
                card.cardmarketId?.let { cm -> bps.firstOrNull { cm in it.cmIds }?.let { return@io it } }
            }
            val same = parents.flatMap { blueprints(token, it.id) }.filter { baseName(it.name) == n }
            pickVersion(card, same)?.let {
                AppLog.i("cardtrader", "${card.name} (${card.setCode} ${card.number}): se usa «${it.name}» (${it.number})")
                return@io it
            }
        }
        // Último intento, por el id de Cardmarket (el mismo que usa el CSV de la web) o el de Scryfall:
        // se miran las ediciones que se parecen o son de promociones, aunque su código no coincida.
        if (card.game == Game.MTG && (card.cardmarketId != null || card.apiId.isNotBlank())) {
            val skip = candidates.map { it.id }.toSet()
            val hint0 = norm(card.setName.substringBefore(" ")).take(8)
            val core = card.setCode.lowercase().removePrefix("p").removePrefix("t")
            fun rank(e: Exp): Int = when {
                (hint0.length >= 3 && norm(e.name).contains(hint0)) || (core.length >= 2 && e.code.lowercase().contains(core)) -> 0
                e.name.contains("promo", true) || e.code.startsWith("p", true) -> 1
                else -> 2
            }
            val order = all.filter { it.id !in skip }.filter { rank(it) < 2 }.sortedBy { rank(it) }.take(250)
            for (exp in order) {
                val bps = blueprints(token, exp.id)
                val hit = bps.firstOrNull { card.apiId.isNotBlank() && it.scryfallId.equals(card.apiId, true) }
                    ?: card.cardmarketId?.let { cm -> bps.firstOrNull { cm in it.cmIds } }
                if (hit != null) {
                    AppLog.i("cardtrader", "${card.name} (${card.setCode}) encontrada por id en ${exp.code}:${exp.name}")
                    return@io hit
                }
            }
        }
        val hint = norm(card.setName.substringBefore(" ")).take(8)
        val near = all.filter { hint.length >= 3 && (norm(it.name).contains(hint) || it.code.equals(card.setCode, true)) }.take(6)
        if (card.game == Game.MTG) runCatching {
            val nn = norm(card.oracleName.ifBlank { card.name })
            val exps = (candidates + near + all.filter { e -> e.code.equals(card.setCode.lowercase().removePrefix("p"), true) }).distinct().take(5)
            for (e in exps) {
                val b = blueprints(token, e.id)
                val m = b.filter { norm(it.name) == nn }
                AppLog.i("cardtrader", "  diag ${e.code}:${e.name}: ${b.size} cartas, ${b.count { it.cmIds.isNotEmpty() }} con id Cardmarket, " +
                    "mismo nombre: ${m.map { "bp${it.id} cm${it.cmIds.take(3)} sf${it.scryfallId.take(8)}" }} · buscado cm=${card.cardmarketId}")
            }
        }
        AppLog.i("cardtrader", "No encontrada: ${card.name} (${card.setCode} ${card.number}, id ${card.apiId.take(8)}) · " +
            "candidatas ${candidates.map { it.code + ":" + it.name }} · parecidas ${near.map { it.code + ":" + it.name }}")
        null
    }

    // ------------------------------------------------------------------ Mercado y precios

    /** Ofertas actuales de la carta, de la más barata a la más cara. */
    private fun parseOffer(p: JSONObject): Offer {
        val props = p.optJSONObject("properties_hash")
        var lang = ""
        var foil = false
        props?.let { pr ->
            pr.keys().forEach { k ->
                if (k.endsWith("language")) lang = pr.optString(k)
                if (k.endsWith("foil")) foil = pr.optBoolean(k, false)
            }
        }
        val u = p.optJSONObject("user")
        return Offer(
            priceCents = p.optJSONObject("price")?.optLong("cents") ?: 0L,
            quantity = p.optInt("quantity"), condition = props?.optString("condition").orEmpty(), language = lang,
            seller = u?.optString("username").orEmpty(), sellerId = u?.optLong("id") ?: 0L,
            country = u?.optString("country_code").orEmpty(),
            zero = u?.optBoolean("can_sell_via_hub", false) ?: false,
            foil = foil,
        )
    }

    suspend fun offers(token: String, blueprintId: Long, foil: Boolean): List<Offer> = io {
        val o = call(token, "GET", "/marketplace/products?blueprint_id=$blueprintId&foil=$foil") as? JSONObject
            ?: return@io emptyList()
        val arr = o.optJSONArray(blueprintId.toString()) ?: o.keys().asSequence().firstNotNullOfOrNull { o.optJSONArray(it) }
        arr.objs().map { parseOffer(it) }.filter { it.priceCents > 0 }.sortedBy { it.priceCents }
    }

    /**
     * Ofertas de una edición en una sola consulta, leída en streaming y guardando solo las cartas de
     * [wanted] (null = todas, solo para calcular mínimos). Así no se llena la memoria.
     */
    private fun expansionOffersSync(token: String, expansionId: Long, wanted: Set<Long>?): Map<Long, List<Offer>> {
        val out = HashMap<Long, List<Offer>>()
        stream(token, "/marketplace/products?expansion_id=$expansionId") { jr -> readExpansion(jr, out, wanted) }
        return out
    }

    private fun readExpansion(jr: android.util.JsonReader, out: HashMap<Long, List<Offer>>, wanted: Set<Long>?) {
        if (jr.peek() != android.util.JsonToken.BEGIN_OBJECT) { jr.skipValue(); return }
        jr.beginObject()
        while (jr.hasNext()) {
            val bp = jr.nextName().toLongOrNull()
            if (bp == null || (wanted != null && bp !in wanted) || jr.peek() != android.util.JsonToken.BEGIN_ARRAY) { jr.skipValue(); continue }
            val list = ArrayList<Offer>()
            jr.beginArray()
            while (jr.hasNext()) readOffer(jr)?.let { list += it }
            jr.endArray()
            list.sortBy { it.priceCents }
            out[bp] = list
        }
        jr.endObject()
    }

    /** Lee solo los campos que usamos de un producto del mercado. */
    private fun readOffer(jr: android.util.JsonReader): Offer? {
        if (jr.peek() != android.util.JsonToken.BEGIN_OBJECT) { jr.skipValue(); return null }
        var cents = 0L; var qty = 0; var cond = ""; var lang = ""; var foil = false
        var seller = ""; var sellerId = 0L; var country = ""; var zero = false
        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "price" -> if (jr.peek() == android.util.JsonToken.BEGIN_OBJECT) {
                    jr.beginObject()
                    while (jr.hasNext()) if (jr.nextName() == "cents" && jr.peek() == android.util.JsonToken.NUMBER) cents = jr.nextLong() else jr.skipValue()
                    jr.endObject()
                } else jr.skipValue()
                "quantity" -> if (jr.peek() == android.util.JsonToken.NUMBER) qty = jr.nextInt() else jr.skipValue()
                "properties_hash" -> if (jr.peek() == android.util.JsonToken.BEGIN_OBJECT) {
                    jr.beginObject()
                    while (jr.hasNext()) {
                        val k = jr.nextName()
                        val t = jr.peek()
                        when {
                            k == "condition" && t == android.util.JsonToken.STRING -> cond = jr.nextString()
                            k.endsWith("language") && t == android.util.JsonToken.STRING -> lang = jr.nextString()
                            k.endsWith("foil") && t == android.util.JsonToken.BOOLEAN -> foil = jr.nextBoolean()
                            else -> jr.skipValue()
                        }
                    }
                    jr.endObject()
                } else jr.skipValue()
                "user" -> if (jr.peek() == android.util.JsonToken.BEGIN_OBJECT) {
                    jr.beginObject()
                    while (jr.hasNext()) {
                        val k = jr.nextName()
                        val t = jr.peek()
                        when {
                            k == "id" && t == android.util.JsonToken.NUMBER -> sellerId = jr.nextLong()
                            k == "username" && t == android.util.JsonToken.STRING -> seller = jr.nextString()
                            k == "country_code" && t == android.util.JsonToken.STRING -> country = jr.nextString()
                            k == "can_sell_via_hub" && t == android.util.JsonToken.BOOLEAN -> zero = jr.nextBoolean()
                            else -> jr.skipValue()
                        }
                    }
                    jr.endObject()
                } else jr.skipValue()
                else -> jr.skipValue()
            }
        }
        jr.endObject()
        if (cents <= 0) return null
        return Offer(cents, qty, cond, lang, seller, sellerId, country, zero, foil)
    }

    /** Ofertas de todas las cartas de una edición (para el autoprecio masivo). */
    suspend fun expansionOffers(token: String, expansionId: Long, wanted: Set<Long>): Map<Long, List<Offer>> =
        io { expansionOffersSync(token, expansionId, wanted) }

    /** Filtra las ofertas por idioma y estado (si no queda ninguna, devuelve todas). */
    fun comparable(
        offers: List<Offer>, language: String, condition: String, myUserId: Long,
        zeroOnly: Boolean = false, @Suppress("UNUSED_PARAMETER") strictLang: Boolean = true, foil: Boolean? = null,
    ): List<Offer> {
        // Solo se compara con cartas del mismo idioma y del mismo acabado (foil / no foil)
        val others = offers.filter { myUserId == 0L || it.sellerId != myUserId }
            .filter { !zeroOnly || it.zero }
            .filter { foil == null || it.foil == foil }
        val langs = languageCandidates(language).map { it.lowercase() }
        // Sin ofertas en tu idioma no se compara con otros idiomas (la carta no se toca)
        val byLang = others.filter { it.language.isBlank() || it.language.lowercase() in langs }
        val conds = conditionCandidates(condition)
        val byCond = byLang.filter { o -> conds.any { it == o.condition.lowercase() } }
        return byCond.ifEmpty { byLang }
    }

    /** Escalones de precio distintos (varios vendedores al mismo precio cuentan como una sola posición). */
    fun levels(offers: List<Offer>): List<Pair<Long, Int>> =
        offers.groupBy { it.priceCents }.toSortedMap().map { (p, l) -> p to l.size }

    /**
     * Precio para quedar en la posición [position] (1 = la más barata), contando posiciones por precio:
     * con 0,29 · 0,29 · 0,56, la 2.ª posición queda entre 0,29 y 0,56 (justo por debajo de 0,56).
     * Nunca baja del escalón anterior ni del mínimo. Si hay menos escalones, se iguala el último.
     */
    /** ¿Es un salto absurdo de un precio al siguiente? (más del doble y más de 50 céntimos). */
    private fun absurdJump(prev: Long, next: Long) = next > prev * 2 && next - prev > 50

    /**
     * Escalones «normales»: se cortan en el primer salto absurdo (p. ej. 0,82 · 0,84 · 18.630 €),
     * así una oferta disparatada nunca cuenta como posición.
     */
    fun saneLevels(offers: List<Offer>): List<Long> {
        val lv = levels(offers).map { it.first }
        val out = mutableListOf<Long>()
        for (p in lv) {
            if (out.isNotEmpty() && absurdJump(out.last(), p)) break
            out += p
        }
        return out
    }

    fun suggest(offers: List<Offer>, position: Int, undercutCents: Long, minCents: Long): Long? {
        val lv = saneLevels(offers)
        if (lv.isEmpty()) return null
        val pos = position.coerceAtLeast(1)
        val p = when {
            // Hay menos precios normales que la posición pedida: se iguala el último precio normal
            lv.size < pos -> lv.last()
            pos == 1 -> lv[0] - undercutCents
            else -> maxOf(lv[pos - 1] - undercutCents, lv[pos - 2])
        }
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
                n.endsWith("foil") || n.endsWith("reverse") || n.contains("reverse_holo") -> o.put(p.name, foil)
            }
        }
        return o
    }

    /** Crea el producto y devuelve (aviso, id del producto o 0). */
    suspend fun createWithId(
        token: String, bp: Bp, game: Game, priceEuros: Double, quantity: Int,
        condition: String, language: String, foil: Boolean,
    ): Pair<String, Long> = io {
        val body = JSONObject()
            .put("blueprint_id", bp.id)
            .put("price", Math.round(priceEuros * 100) / 100.0)
            .put("quantity", quantity)
            .put("properties", propsFor(bp, game, condition, language, foil))
        val r = call(token, "POST", "/products", body) as? JSONObject
        val warnings = r?.opt("warnings")
        if (r != null && r.optString("result").equals("error", true)) throw CtError("CardTrader rechazó la carta")
        val id = r?.optJSONObject("resource")?.optLong("id")?.takeIf { it > 0 }
            ?: r?.optJSONObject("product")?.optLong("id")?.takeIf { it > 0 } ?: r?.optLong("id") ?: 0L
        (if (warnings is JSONArray && warnings.length() > 0) warnings.toString() else "") to id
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

    // ------------------------------------------------------------------ Edición y miniatura de tu stock

    /** Edición e imagen de una carta de CardTrader (se guarda en el móvil para no volver a pedirla). */
    data class BpInfo(val expansionId: Long, val expansion: String, val code: String, val image: String)

    /** blueprint_id → edición/imagen. Es estado de Compose: la pantalla se actualiza según llegan. */
    val meta = mutableStateMapOf<Long, BpInfo>()
    private var infoFile: File? = null

    fun init(dir: File) {
        // Formato antiguo (JSON con ediciones enteras): podía ser tan grande que no se podía leer
        File(dir, "ct_blueprints.json").delete()
        val f = File(dir, "ct_blueprints.tsv")
        infoFile = f
        if (!f.exists()) return
        runCatching {
            val loaded = HashMap<Long, BpInfo>()
            f.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val p = line.split('\t')
                    if (p.size >= 5) p[0].toLongOrNull()?.let { loaded[it] = BpInfo(p[1].toLongOrNull() ?: 0L, p[2], p[3], p[4]) }
                }
            }
            meta.putAll(loaded)
        }
    }

    @Synchronized
    private fun saveInfo() {
        val f = infoFile ?: return
        runCatching {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.bufferedWriter().use { w ->
                meta.toMap().forEach { (k, v) ->
                    fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')
                    w.write("$k\t${v.expansionId}\t${clean(v.expansion)}\t${clean(v.code)}\t${clean(v.image)}\n")
                }
            }
            tmp.renameTo(f)
        }
    }

    private fun imageOf(x: Any?): String {
        val raw = when (x) {
            is String -> x
            is JSONObject -> x.optJSONObject("show")?.optString("url")
                ?: x.optJSONObject("preview")?.optString("url") ?: x.optString("url")
            else -> ""
        }.orEmpty().takeIf { it != "null" }.orEmpty()
        return when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "https://www.cardtrader.com$raw"
            else -> raw
        }
    }

    /** Edición de una carta preguntando al mercado (las ofertas traen la edición). */
    private fun expansionIdOf(token: String, blueprintId: Long): Long {
        val o = call(token, "GET", "/marketplace/products?blueprint_id=$blueprintId") as? JSONObject ?: return 0L
        val arr = o.optJSONArray(blueprintId.toString()) ?: o.keys().asSequence().firstNotNullOfOrNull { o.optJSONArray(it) }
        for (p in arr.objs()) {
            val e = p.opt("expansion")
            val id = when (e) {
                is JSONObject -> e.optLong("id")
                is Number -> e.toLong()
                else -> 0L
            }
            if (id > 0) return id
        }
        return 0L
    }

    /**
     * Completa edición e imagen de tu stock. Basta una consulta al mercado por edición: después se
     * descarga la lista de esa edición entera y quedan resueltas todas sus cartas de golpe.
     */
    /** Cartas que ya se intentaron en esta sesión sin éxito (no se reintentan hasta reabrir la app). */
    private val tried = java.util.Collections.synchronizedSet(HashSet<Long>())

    suspend fun resolve(token: String, items: List<StockItem>, progress: (Int, Int) -> Unit) {
        val mine = items.map { it.blueprintId }.toHashSet()
        val missing = mine.filter { it !in meta && it !in tried }
        if (missing.isEmpty()) return
        val exps = io { gameIds(token); expansions(token) }.associateBy { it.id }
        var done = 0
        var sinceSave = 0
        try {
            for (bp in missing) {
                done++
                if (bp in meta) continue
                if (++sinceSave >= 15) { sinceSave = 0; io { saveInfo() } }
                withContext(Dispatchers.Main) { progress(done, missing.size) }
                var attempt = 0
                while (true) {
                    try {
                        val found = io {
                            val eid = expansionIdOf(token, bp)
                            if (eid == 0L) return@io emptyMap<Long, BpInfo>()
                            val e = exps[eid]
                            // de la edición entera solo se guardan las cartas que tienes (si no, el archivo se hace enorme)
                            val list = blueprints(token, eid)
                            bpCache.remove(eid)
                            list.filter { it.id in mine }.associate {
                                it.id to BpInfo(eid, e?.name.orEmpty(), e?.code.orEmpty(), it.imageUrl)
                            }.ifEmpty { mapOf(bp to BpInfo(eid, e?.name.orEmpty(), e?.code.orEmpty(), "")) }
                        }
                        withContext(Dispatchers.Main) {
                            // sin ofertas en el mercado: se guarda igual para no volver a preguntar
                            if (found.isEmpty()) meta[bp] = BpInfo(0L, "", "", "") else meta.putAll(found)
                        }
                        break
                    } catch (e: CtError) {
                        if (e.message?.contains("Token") == true) return
                        // demasiadas peticiones: esperar y reintentar la misma carta
                        if (e.message?.contains("Demasiadas") == true && attempt < 4) { attempt++; kotlinx.coroutines.delay(5000L * attempt); continue }
                        tried += bp; break
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        tried += bp; break
                    }
                }
                kotlinx.coroutines.delay(150)
            }
        } finally {
            // también si se sale de la pantalla a medias: lo cargado no se pierde
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { saveInfo() }
        }
    }

    /** Imagen para enseñar: la de CardTrader y, si no hay, la de Scryfall por nombre (Magic). */
    fun imageFor(item: StockItem): String {
        meta[item.blueprintId]?.image?.takeIf { it.isNotBlank() }?.let { return it }
        if (gameOf(item.gameId) == Game.MTG || item.gameId == 1L) {
            return "https://api.scryfall.com/cards/named?exact=" +
                java.net.URLEncoder.encode(item.name, "UTF-8") + "&format=image&version=normal"
        }
        return ""
    }

    // ------------------------------------------------------------------ Precio mínimo en CardTrader Zero

    const val ZERO = "CardTrader Zero"

    /** expansion_id → (cuándo, blueprint_id → (mín. normal, mín. foil) en céntimos). */
    private val zeroCache = ConcurrentHashMap<Long, Pair<Long, Map<Long, Pair<Long?, Long?>>>>()

    private fun zeroMins(token: String, expansionId: Long, myUserId: Long): Map<Long, Pair<Long?, Long?>> {
        zeroCache[expansionId]?.let { (at, m) -> if (System.currentTimeMillis() - at < 6 * 3_600_000L) return m }
        val out = expansionOffersSync(token, expansionId, null).mapValues { (_, list) ->
            val z = list.filter { it.zero && (myUserId == 0L || it.sellerId != myUserId) }
            z.filter { !it.foil }.minOfOrNull { it.priceCents } to z.filter { it.foil }.minOfOrNull { it.priceCents }
        }
        zeroCache[expansionId] = System.currentTimeMillis() to out
        return out
    }

    /** Precio más barato en CardTrader Zero (normal, foil) en euros, o null si la carta no está en CardTrader. */
    suspend fun zeroPrice(token: String, card: Card, myUserId: Long): Pair<Double?, Double?>? {
        val bp = blueprint(token, card) ?: return null
        val m = io { zeroMins(token, bp.expansionId, myUserId) }[bp.id] ?: return null to null
        return m.first?.let { it / 100.0 } to m.second?.let { it / 100.0 }
    }
}

/** La carta con el precio de CardTrader Zero como precio principal (si hay ofertas). */
fun Card.withZero(normal: Double?, foil: Double?): Card {
    val rest = prices.filter { it.source != CardTrader.ZERO }
    return if (normal == null && foil == null) copy(prices = rest)
    else copy(prices = listOf(PriceRow(CardTrader.ZERO, normal, foil, "EUR")) + rest)
}

/** La carta con el precio de Cardmarket (u otro) de nuevo como principal. */
fun Card.zeroLast(): Card =
    copy(prices = prices.filter { it.source != CardTrader.ZERO } + prices.filter { it.source == CardTrader.ZERO })

/**
 * Regla de autoprecio por tramo de precio actual, como las de CardTrader.
 * mode: "both" (sube y baja), "down" (solo bajar), "up" (solo subir).
 */
data class CtRule(
    val fromCents: Long, val toCents: Long, val position: Int, val mode: String = "both", val enabled: Boolean = true,
) {
    fun toJson() = JSONObject().put("f", fromCents).put("t", toCents).put("p", position).put("m", mode).put("e", enabled)

    companion object {
        fun fromJson(o: JSONObject) = CtRule(o.optLong("f"), o.optLong("t"), o.optInt("p", 2), o.optString("m", "both"), o.optBoolean("e", true))

        /** Las mismas que tienes en CardTrader. */
        val DEFAULTS = listOf(
            CtRule(2, 1500, 2), CtRule(1501, 2500, 2), CtRule(2501, 70000, 2), CtRule(70001, 9_999_900, 2, "down"),
        )
    }
}
