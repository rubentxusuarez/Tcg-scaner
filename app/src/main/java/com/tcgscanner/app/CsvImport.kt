package com.tcgscanner.app

/**
 * Importar CSV con las columnas de Cardmarket:
 * cardmarketId,quantity,name,set,setCode,cn,condition,language,isSigned,price,comment,buyPrice
 */
object CsvImport {

    data class Row(
        val cardmarketId: Long?, val quantity: Int, val name: String, val set: String, val setCode: String,
        val cn: String, val condition: String, val language: String, val signed: Boolean,
        val comment: String, val buyPrice: Double?,
    )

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
                buyPrice = euros(at(iBuy)),
            )
        }
    }

    /** Entero sin separador = céntimos (formato de la app); con "." o "," = euros (otras apps). */
    private fun euros(s: String): Double? {
        val t = s.trim()
        if (t.isEmpty()) return null
        return if (t.all { it.isDigit() }) t.toLong() / 100.0 else t.replace(',', '.').toDoubleOrNull()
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
