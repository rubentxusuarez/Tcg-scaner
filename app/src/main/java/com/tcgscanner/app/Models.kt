package com.tcgscanner.app

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

enum class Game(val label: String, val short: String) {
    MTG("Magic: The Gathering", "Magic"),
    ONE_PIECE("One Piece", "One Piece"),
    LORCANA("Disney Lorcana", "Lorcana"),
    RIFTBOUND("Riftbound", "Riftbound"),
    POKEMON("Pokémon TCG", "Pokémon"),
    PALWORLD("Palworld Official Card Game", "Palworld"),
    DBFW("Dragon Ball Fusion World", "DB Fusion");

    val hasSets get() = this != DBFW

    companion object {
        /** Juegos visibles en la app. Dragon Ball Fusion World está oculto: para recuperarlo, añade DBFW aquí. */
        val visible: List<Game> = entries.filter { it != DBFW }
    }
}

/** Una fila de precios de una tienda/fuente. */
data class PriceRow(val source: String, val normal: Double?, val foil: Double?, val currency: String) {
    fun toJson() = JSONObject().apply {
        put("source", source); put("currency", currency)
        put("normal", normal ?: JSONObject.NULL); put("foil", foil ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(o: JSONObject) = PriceRow(
            o.optString("source"), o.optDoubleOrNull("normal"), o.optDoubleOrNull("foil"), o.optString("currency"),
        )
    }
}

/** Carta resuelta contra la API del juego correspondiente. */
data class Card(
    val game: Game,
    val key: String,            // identificador único de esta impresión
    val name: String,
    val setName: String,
    val number: String,
    val setCode: String = "",
    val rarity: String = "",
    val imageUrl: String? = null,
    val artUrl: String? = null,
    val prices: List<PriceRow> = emptyList(),
    val url: String? = null,
    val typeLine: String = "",
    val cost: String = "",       // coste (en Magic, con símbolos {2}{U})
    val text: String = "",
    val flavor: String = "",
    val stats: String = "",      // p. ej. "3/3" o "Poder 5000"
    val colors: List<String> = emptyList(),
    val artist: String = "",
    val oracleName: String = "", // nombre "canónico" para buscar versiones
    val apiId: String = "",      // id en la API de origen
    val manaValue: Double? = null,
    val cardmarketId: Long? = null,
    val cmName: String = "",     // nombre del producto en Cardmarket, p. ej. "Sanji (OP01-013) (V.2)"
    val versionLabel: String = "", // "V.2", "Paralela", "Promo"...
) {
    /** Precio principal (el que suma en la colección). */
    val price: Double? get() = prices.firstOrNull()?.normal
    val foilPrice: Double? get() = prices.firstOrNull()?.foil
    val currency: String get() = prices.firstOrNull()?.currency ?: ""

    fun toJson(): JSONObject = JSONObject().apply {
        put("game", game.name); put("key", key); put("name", name); put("setName", setName)
        put("number", number); put("setCode", setCode); put("rarity", rarity)
        put("imageUrl", imageUrl ?: ""); put("artUrl", artUrl ?: ""); put("url", url ?: "")
        put("prices", JSONArray().also { a -> prices.forEach { a.put(it.toJson()) } })
        put("typeLine", typeLine); put("cost", cost); put("text", text); put("flavor", flavor)
        put("stats", stats); put("colors", JSONArray(colors)); put("artist", artist)
        put("oracleName", oracleName); put("apiId", apiId)
        put("manaValue", manaValue ?: JSONObject.NULL)
        put("cardmarketId", cardmarketId ?: JSONObject.NULL)
        put("cmName", cmName); put("versionLabel", versionLabel)
    }

    companion object {
        fun fromJson(o: JSONObject): Card {
            // Compatibilidad con la versión 1 (price/foilPrice/currency sueltos)
            val prices = o.optJSONArray("prices")?.let { a ->
                (0 until a.length()).map { PriceRow.fromJson(a.getJSONObject(it)) }
            } ?: listOf(PriceRow("Precio", o.optDoubleOrNull("price"), o.optDoubleOrNull("foilPrice"), o.optString("currency")))
            return Card(
                game = Game.valueOf(o.getString("game")),
                key = o.getString("key"),
                name = o.optString("name"),
                setName = o.optString("setName"),
                number = o.optString("number"),
                setCode = o.optString("setCode"),
                rarity = o.optString("rarity"),
                imageUrl = o.optString("imageUrl").ifBlank { null },
                artUrl = o.optString("artUrl").ifBlank { null },
                prices = prices,
                url = o.optString("url").ifBlank { null },
                typeLine = o.optString("typeLine"),
                cost = o.optString("cost"),
                text = o.optString("text"),
                flavor = o.optString("flavor"),
                stats = o.optString("stats"),
                colors = o.optJSONArray("colors")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                artist = o.optString("artist"),
                oracleName = o.optString("oracleName"),
                apiId = o.optString("apiId"),
                manaValue = o.optDoubleOrNull("manaValue"),
                cardmarketId = if (o.isNull("cardmarketId")) null else o.optLong("cardmarketId").takeIf { it > 0 },
                cmName = o.optString("cmName"),
                versionLabel = o.optString("versionLabel"),
            )
        }
    }
}

/** Contenedor de cartas: una colección (cuenta en el valor total) o una lista (deseos, ventas, cambios...). */
/** [game]: juego al que pertenece (null = la colección general, que se ve en todos los juegos). */
data class Binder(
    val id: String, val name: String, val color: Int, val isList: Boolean = false, val locked: Boolean = false,
    val game: String? = null,
) {
    fun toJson() = JSONObject().put("id", id).put("name", name).put("color", color).put("isList", isList).put("locked", locked)
        .apply { if (game != null) put("game", game) }

    companion object {
        const val MAIN = "main"
        fun new(name: String, color: Int, isList: Boolean, game: Game? = null) =
            Binder(UUID.randomUUID().toString(), name, color, isList, game = game?.name)
        fun fromJson(o: JSONObject) =
            Binder(o.getString("id"), o.optString("name"), o.optInt("color"), o.optBoolean("isList", false), o.optBoolean("locked", false),
                o.optString("game").ifBlank { null })
    }
}

/** Estados de conservación con los códigos de Cardmarket. */
val CONDITIONS = listOf(
    "MT" to "Mint", "NM" to "Near Mint", "EX" to "Excellent", "GD" to "Good",
    "LP" to "Light Played", "PL" to "Played", "PO" to "Poor",
)

/** Idiomas con los nombres que usa Cardmarket en sus CSV. */
val LANGUAGES = listOf(
    "English" to "Inglés", "Spanish" to "Español", "French" to "Francés", "German" to "Alemán",
    "Italian" to "Italiano", "Portuguese" to "Portugués", "Japanese" to "Japonés", "Korean" to "Coreano",
    "S-Chinese" to "Chino simpl.", "T-Chinese" to "Chino trad.", "Russian" to "Ruso",
)

fun languagesFor(game: Game): List<Pair<String, String>> = when (game) {
    Game.MTG -> LANGUAGES
    Game.ONE_PIECE -> LANGUAGES.filter { it.first in setOf("English", "Japanese", "French", "S-Chinese", "Korean") }
    Game.LORCANA -> LANGUAGES.filter { it.first in setOf("English", "French", "German", "Italian", "Spanish", "Japanese", "S-Chinese") }
    Game.RIFTBOUND -> LANGUAGES.filter { it.first in setOf("English", "French", "German", "Italian", "Spanish", "S-Chinese") }
    Game.DBFW -> LANGUAGES.filter { it.first in setOf("English", "Japanese", "French", "S-Chinese") }
    Game.PALWORLD -> LANGUAGES.filter { it.first in setOf("English", "Japanese", "S-Chinese") }
    Game.POKEMON -> LANGUAGES.filter { it.first in setOf("English", "Spanish", "French", "German", "Italian", "Portuguese", "Japanese", "Korean", "S-Chinese", "T-Chinese") }
}

fun languageLabel(code: String) = LANGUAGES.firstOrNull { it.first == code }?.second ?: code

data class CollectionEntry(
    val card: Card,
    val quantity: Int,
    val foil: Boolean,
    val addedAt: Long,
    val binderId: String = Binder.MAIN,
    val addedPrice: Double? = null,   // precio cuando se añadió (para ver si sube o baja)
    val language: String = "English",
    val condition: String = "NM",
    val signed: Boolean = false,
    val comment: String = "",
    val buyPrice: Double? = null,     // lo que pagaste por ella
) {
    val id: String get() = listOf(binderId, card.key, if (foil) "foil" else "", language, condition, if (signed) "s" else "")
        .joinToString("|")

    val unitPrice: Double?
        get() = if (foil) (card.foilPrice ?: card.price) else card.price

    val total: Double get() = (unitPrice ?: 0.0) * quantity
    val addedTotal: Double get() = (addedPrice ?: unitPrice ?: 0.0) * quantity

    fun toJson(): JSONObject = JSONObject().apply {
        put("card", card.toJson()); put("quantity", quantity); put("foil", foil)
        put("addedAt", addedAt); put("binderId", binderId)
        put("addedPrice", addedPrice ?: JSONObject.NULL)
        put("language", language); put("condition", condition); put("signed", signed)
        put("comment", comment); put("buyPrice", buyPrice ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(o: JSONObject) = CollectionEntry(
            card = Card.fromJson(o.getJSONObject("card")),
            quantity = o.optInt("quantity", 1),
            foil = o.optBoolean("foil", false),
            addedAt = o.optLong("addedAt", 0L),
            binderId = o.optString("binderId").ifBlank { Binder.MAIN },
            addedPrice = o.optDoubleOrNull("addedPrice"),
            language = o.optString("language").ifBlank { "English" },
            condition = o.optString("condition").ifBlank { "NM" },
            signed = o.optBoolean("signed", false),
            comment = o.optString("comment"),
            buyPrice = o.optDoubleOrNull("buyPrice"),
        )
    }
}

enum class Board(val label: String) { MAIN("Principal"), SIDE("Banquillo"), COMMANDER("Comandante") }

data class DeckCard(val card: Card, val quantity: Int, val board: Board) {
    val id get() = board.name + "|" + card.key
    fun toJson() = JSONObject().put("card", card.toJson()).put("quantity", quantity).put("board", board.name)

    companion object {
        fun fromJson(o: JSONObject) = DeckCard(
            Card.fromJson(o.getJSONObject("card")), o.optInt("quantity", 1),
            runCatching { Board.valueOf(o.optString("board")) }.getOrDefault(Board.MAIN),
        )
    }
}

data class Deck(
    val id: String,
    val name: String,
    val game: Game,
    val format: String,
    val cards: List<DeckCard> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
) {
    val count get() = cards.filter { it.board != Board.SIDE }.sumOf { it.quantity }
    val value get() = cards.sumOf { (it.card.price ?: 0.0) * it.quantity }
    val coverArt get() = (cards.firstOrNull { it.board == Board.COMMANDER } ?: cards.firstOrNull())
        ?.card?.let { it.artUrl ?: it.imageUrl }
    val colors get() = cards.flatMap { it.card.colors }.distinct()

    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("game", game.name); put("format", format)
        put("createdAt", createdAt)
        put("cards", JSONArray().also { a -> cards.forEach { a.put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject) = Deck(
            id = o.getString("id"), name = o.optString("name"),
            game = Game.valueOf(o.getString("game")), format = o.optString("format"),
            cards = o.optJSONArray("cards")?.let { a -> (0 until a.length()).map { DeckCard.fromJson(a.getJSONObject(it)) } }
                ?: emptyList(),
            createdAt = o.optLong("createdAt"),
        )
    }
}

/** Información de una edición/colección para la pantalla "Explorar". */
data class SetInfo(
    val game: Game,
    val code: String,      // código para pedir sus cartas a la API
    val name: String,
    val released: String = "",
    val cardCount: Int = 0,
    val iconUrl: String? = null,
)

data class Ruling(val date: String, val text: String)

data class CardExtras(
    val legalities: List<Pair<String, String>> = emptyList(),
    val rulings: List<Ruling> = emptyList(),
)

fun formatPrice(value: Double?, currency: String): String {
    if (value == null) return "—"
    val symbol = when (currency) {
        "EUR" -> "€"
        "USD" -> "$"
        else -> currency
    }
    return String.format(Locale("es", "ES"), "%.2f %s", value, symbol)
}

/** Suma por moneda: "12,30 € + 4,10 $". */
fun formatTotals(items: List<Pair<Double, String>>): String {
    val byCur = items.filter { it.second.isNotBlank() }.groupBy({ it.second }, { it.first })
    if (byCur.isEmpty()) return formatPrice(0.0, "EUR")
    return byCur.entries.sortedByDescending { it.value.sum() }
        .joinToString(" + ") { formatPrice(it.value.sum(), it.key) }
}

fun JSONObject.optStringOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).ifBlank { null }

fun JSONObject.optDoubleOrNull(name: String): Double? {
    if (isNull(name)) return null
    val v = opt(name)
    return when (v) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull()
        else -> null
    }
}


/** Registro de una importación de CSV: qué entradas se sumaron y cuántas copias, para poder deshacerla. */
data class ImportLog(
    val id: String, val at: Long, val binderId: String, val source: String,
    val items: List<Pair<String, Int>>,
) {
    val copies get() = items.sumOf { it.second }

    fun toJson() = JSONObject().put("id", id).put("at", at).put("binderId", binderId).put("source", source)
        .put("items", JSONArray().also { a -> items.forEach { a.put(JSONObject().put("id", it.first).put("q", it.second)) } })

    companion object {
        fun fromJson(o: JSONObject): ImportLog {
            val a = o.optJSONArray("items") ?: JSONArray()
            val items = (0 until a.length()).mapNotNull { i ->
                a.optJSONObject(i)?.let { it.optString("id") to it.optInt("q") }
            }
            return ImportLog(o.optString("id"), o.optLong("at"), o.optString("binderId"), o.optString("source"), items)
        }
    }
}
