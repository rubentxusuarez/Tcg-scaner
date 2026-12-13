package com.tcgscanner.app

/**
 * Importar CSV con las columnas de Cardmarket:
 * cardmarketId,quantity,name,set,setCode,cn,condition,language,isSigned,price,comment,buyPrice
 * o el CSV que exporta ManaBox:
 * Name,Set code,Set name,Collector number,Foil,Rarity,Quantity,ManaBox ID,Scryfall ID,Purchase price,…,Condition,Language,…
 */
object CsvImport {

    data class Row(
        val cardmarketId: Long?, val quantity: Int, val name: String, val set: String, val setCode: String,
        val cn: String, val condition: String, val language: String, val signed: Boolean,
        val comment: String, val buyPrice: Double?,
        val foil: Boolean = false,
    )

    /** ManaBox (solo Magic) o null si es el formato de Cardmarket. */
    fun detectGame(text: String): Game? {
        val h = text.removePrefix("\uFEFF").lineSequence().firstOrNull()?.lowercase() ?: return null
        return if ("manabox id" in h || "scryfall id" in h) Game.MTG else null
    }

    private val LANG_CODES = mapOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
        "ja" to "Japanese", "ko" to "Korean", "ru" to "Russian", "zhs" to "S-Chinese", "zh" to "S-Chinese", "zht" to "T-Chinese",
    )
    private val MB_CONDITIONS = mapOf(
        "mint" to "MT", "near_mint" to "NM", "excellent" to "EX", "good" to "GD",
        "light_played" to "LP", "lightly_played" to "LP", "played" to "PL", "poor" to "PO",
    )

    private fun parseManaBox(lines: List<String>): List<Row> {
        val header = split(lines.first()).map { it.lowercase() }
        fun idx(n: String) = header.indexOf(n)
        val iName = idx("name"); val iSetCode = idx("set code"); val iSet = idx("set name"); val iCn = idx("collector number")
        val iFoil = idx("foil"); val iQty = idx("quantity"); val iBuy = idx("purchase price"); val iCond = idx("condition")
        val iLang = idx("language"); val iSigned = idx("signed")
        return lines.drop(1).map { l ->
            val c = split(l)
            fun at(i: Int) = if (i in c.indices) c[i] else ""
            Row(
                cardmarketId = null, quantity = at(iQty).toIntOrNull()?.coerceAtLeast(1) ?: 1,
                name = at(iName), set = at(iSet), setCode = at(iSetCode).uppercase(), cn = at(iCn),
                condition = MB_CONDITIONS[at(iCond).lowercase()] ?: "NM",
                language = LANG_CODES[at(iLang).lowercase()] ?: "English",
                signed = at(iSigned).lowercase() == "true", comment = "",
                buyPrice = at(iBuy).replace(',', '.').toDoubleOrNull(),
                foil = at(iFoil).lowercase().let { it == "foil" || it == "etched" },
            )
        }
    }

    /** Separa una línea CSV respetando comillas. */
    private fun split(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                quoted && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> { out += sb.toString(); sb.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        out += sb.toString()
        return out.map { it.trim() }
    }

    fun parse(text: String): List<Row> {
        val lines = text.removePrefix("﻿").lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        if (detectGame(lines.first()) != null) return parseManaBox(lines)
        val header = split(lines.first()).map { it.lowercase() }
        fun idx(n: String) = header.indexOf(n.lowercase())
        val iId = idx("cardmarketId"); val iQty = idx("quantity"); val iName = idx("name"); val iSet = idx("set")
        val iSetCode = idx("setCode"); val iCn = idx("cn"); val iCond = idx("condition"); val iLang = idx("language")
        val iSigned = idx("isSigned"); val iComment = idx("comment"); val iBuy = idx("buyPrice")
        return lines.drop(1).map { l ->
            val c = split(l)
            fun at(i: Int) = if (i in c.indices) c[i] else ""
            Row(
                cardmarketId = at(iId).toLongOrNull(),
                quantity = at(iQty).toIntOrNull()?.coerceAtLeast(1) ?: 1,
                name = at(iName), set = at(iSet), setCode = at(iSetCode), cn = at(iCn),
                condition = at(iCond).uppercase().takeIf { s -> CONDITIONS.any { it.first == s } } ?: "NM",
                language = at(iLang),
                signed = at(iSigned).lowercase() in setOf("true", "1", "yes", "si", "sí", "x"),
                comment = at(iComment),
                buyPrice = at(iBuy).replace(',', '.').toDoubleOrNull(),
            )
        }
    }

    private val OP = Regex("""^((OP|ST|EB|PRB)\d{2}-\d{3}|P-\d{3})$""")
    private val DB = Regex("""^((FB|FS|SB)\d{2}-\d{2,3}|FP-\d{3}|E-\d{2,3})$""")
    private val CODE_IN_NAME = Regex("""\(([A-Z]{1,4}\d{0,2}-\d{2,3})\)""")

    /** Busca la carta de la fila; si hay cardmarketId elige exactamente esa versión. */
    suspend fun resolve(r: Row): Card? {
        val cn = r.cn.trim().uppercase().ifBlank { CODE_IN_NAME.find(r.name)?.groupValues?.get(1) ?: "" }
        val setCode = r.setCode.trim()
        val id = r.cardmarketId

        suspend fun withVersion(base: Card?): Card? {
            if (base == null) return null
            if (id == null || base.cardmarketId == id) return base
            return CardApi.versions(base).firstOrNull { it.cardmarketId == id } ?: base
        }

        val codeGame = when {
            OP.matches(cn) -> Game.ONE_PIECE
            DB.matches(cn) -> Game.DBFW
            else -> null
        }
        if (codeGame != null) return withVersion(CardApi.lookup(ScanQuery.ByCode(codeGame, cn)).firstOrNull())

        // Lorcana: edición numérica (1, 2, 3...)
        if (setCode.isNotEmpty() && setCode.all { it.isDigit() } && cn.isNotEmpty()) {
            val num = cn.trimStart('0').ifEmpty { "0" }
            CardApi.lookup(ScanQuery.ByCode(Game.LORCANA, "$setCode/$num", setCode, num)).firstOrNull()
                ?.let { return withVersion(it) }
        }

        // Riftbound: códigos tipo OGN-001
        val rbCode = if (cn.contains('-')) cn else if (setCode.length == 3 && cn.isNotEmpty()) "$setCode-${cn.padStart(3, '0')}" else ""
        if (rbCode.matches(Regex("""[A-Z]{3}-\d{3}[A-Z]?"""))) {
            CardApi.lookup(ScanQuery.ByCode(Game.RIFTBOUND, rbCode.uppercase(), rbCode.substringBefore('-'), rbCode.substringAfter('-')))
                .firstOrNull()?.let { if (setCode.isEmpty() || setCode.length == 3) return withVersion(it) }
        }

        // Magic: código de edición + número
        if (setCode.isNotEmpty() && cn.isNotEmpty()) {
            val lang = mapOf(
                "Spanish" to "es", "French" to "fr", "German" to "de", "Italian" to "it", "Portuguese" to "pt",
                "Japanese" to "ja", "Korean" to "ko", "Russian" to "ru", "S-Chinese" to "zhs", "T-Chinese" to "zht",
            )[r.language] ?: "en"
            val n = cn.trimStart('0').ifEmpty { "0" }
            CardApi.lookup(ScanQuery.ByCode(Game.MTG, "$setCode $n", setCode, n, lang)).firstOrNull()?.let { return it }
        }

        // Último recurso: Magic por nombre
        if (r.name.isNotBlank()) return CardApi.lookup(ScanQuery.ByName(Game.MTG, r.name.substringBefore(" ("))).firstOrNull()
        return null
    }
}
