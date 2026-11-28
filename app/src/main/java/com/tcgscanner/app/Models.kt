package com.tcgscanner.app

import org.json.JSONObject

enum class Game(val label: String, val short: String) {
    MTG("Magic: The Gathering", "Magic"),
    ONE_PIECE("One Piece", "One Piece"),
    LORCANA("Disney Lorcana", "Lorcana"),
    RIFTBOUND("Riftbound", "Riftbound"),
    DBFW("Dragon Ball Fusion World", "DB Fusion");
}

/** Carta resuelta contra la API del juego correspondiente. */
data class Card(
    val game: Game,
    val key: String,          // identificador único (para agrupar en la colección)
    val name: String,
    val setName: String,
    val number: String,
    val rarity: String = "",
    val imageUrl: String? = null,
    val price: Double? = null,
    val foilPrice: Double? = null,
    val currency: String = "",
    val url: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("game", game.name)
        put("key", key)
        put("name", name)
        put("setName", setName)
        put("number", number)
        put("rarity", rarity)
        put("imageUrl", imageUrl ?: "")
        put("price", price ?: JSONObject.NULL)
        put("foilPrice", foilPrice ?: JSONObject.NULL)
        put("currency", currency)
        put("url", url ?: "")
    }

    companion object {
        fun fromJson(o: JSONObject) = Card(
            game = Game.valueOf(o.getString("game")),
            key = o.getString("key"),
            name = o.getString("name"),
            setName = o.optString("setName"),
            number = o.optString("number"),
            rarity = o.optString("rarity"),
            imageUrl = o.optString("imageUrl").ifBlank { null },
            price = if (o.isNull("price")) null else o.optDouble("price"),
            foilPrice = if (o.isNull("foilPrice")) null else o.optDouble("foilPrice"),
            currency = o.optString("currency"),
            url = o.optString("url").ifBlank { null },
        )
    }
}

data class CollectionEntry(
    val card: Card,
    val quantity: Int,
    val foil: Boolean,
    val addedAt: Long,
) {
    val id: String get() = card.key + if (foil) "#foil" else ""

    val unitPrice: Double?
        get() = if (foil) (card.foilPrice ?: card.price) else card.price

    fun toJson(): JSONObject = JSONObject().apply {
        put("card", card.toJson())
        put("quantity", quantity)
        put("foil", foil)
        put("addedAt", addedAt)
    }

    companion object {
        fun fromJson(o: JSONObject) = CollectionEntry(
            card = Card.fromJson(o.getJSONObject("card")),
            quantity = o.optInt("quantity", 1),
            foil = o.optBoolean("foil", false),
            addedAt = o.optLong("addedAt", 0L),
        )
    }
}

fun formatPrice(value: Double?, currency: String): String {
    if (value == null) return "—"
    val symbol = when (currency) {
        "EUR" -> "€"
        "USD" -> "$"
        else -> currency
    }
    return String.format("%.2f %s", value, symbol)
}
