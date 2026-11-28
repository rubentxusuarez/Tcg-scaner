package com.tcgscanner.app

/** Línea de texto reconocida por el OCR, con su posición vertical en la imagen. */
data class OcrLine(val text: String, val top: Int, val bottom: Int)

/** Lo que el escáner cree haber leído en la carta. */
sealed class ScanQuery {
    abstract val game: Game
    abstract val key: String
    abstract val label: String

    data class ByCode(
        override val game: Game,
        val code: String,
        val set: String = "",
        val number: String = "",
        val lang: String = "en",
    ) : ScanQuery() {
        override val key get() = "${game.name}:code:$code:$set:$number:$lang"
        override val label get() = code
    }

    data class ByName(override val game: Game, val name: String) : ScanQuery() {
        override val key get() = "${game.name}:name:${name.lowercase()}"
        override val label get() = name
    }
}

object Parsers {

    /** Devuelve las consultas candidatas, de la más fiable a la menos. */
    fun parse(game: Game, lines: List<OcrLine>): List<ScanQuery> {
        if (lines.isEmpty()) return emptyList()
        return when (game) {
            Game.MTG -> parseMtg(lines)
            Game.ONE_PIECE -> listOfNotNull(parseOnePiece(lines.joinToString("\n") { it.text }))
            Game.LORCANA -> listOfNotNull(parseLorcana(lines))
            Game.RIFTBOUND -> listOfNotNull(parseRiftbound(lines.joinToString("\n") { it.text }))
            Game.DBFW -> listOfNotNull(parseDbfw(lines.joinToString("\n") { it.text }))
        }
    }

    /** Si el texto escrito a mano parece un código, lo convierte en consulta. */
    fun parseTyped(game: Game, text: String): ScanQuery? {
        val t = text.trim()
        return when (game) {
            Game.ONE_PIECE -> parseOnePiece(t)
            Game.DBFW -> parseDbfw(t)
            Game.RIFTBOUND -> parseRiftbound(t) ?: RB_TYPED.find(t.uppercase())?.let {
                val set = it.groupValues[1]
                val num = it.groupValues[2].padStart(3, '0')
                ScanQuery.ByCode(game, "$set-$num", set, num)
            }
            Game.LORCANA -> LORCANA_TYPED.matchEntire(t)?.let {
                ScanQuery.ByCode(game, "${it.groupValues[1]}/${it.groupValues[2]}", it.groupValues[1], it.groupValues[2])
            }
            Game.MTG -> MTG_TYPED.matchEntire(t)?.let {
                val set = it.groupValues[1].uppercase()
                val num = it.groupValues[2]
                ScanQuery.ByCode(game, "$set $num", set, num)
            }
        }
    }

    // ---------------------------------------------------------------- Magic

    private val MTG_NUMBER_WITH_TOTAL = Regex("""\b(\d{1,4})\s*/\s*(\d{2,4})\s+([CURMSLTP])\b""")
    private val MTG_NUMBER_NO_TOTAL = Regex("""^\s*(\d{3,4})\s+([CURMSLTP])\b""")
    private val MTG_SET_LANG = Regex(
        """\b([A-Z0-9]{3,5})\s*[•·*.\-]?\s*(EN|ES|FR|DE|IT|PT|JA|JP|KO|RU|ZHS|ZHT|PH)\b"""
    )
    private val MTG_TYPED = Regex("""(?i)^([a-z0-9]{3,5})\s*[ /#-]\s*(\d{1,4}[a-z]?)$""")

    private fun parseMtg(lines: List<OcrLine>): List<ScanQuery> {
        val result = mutableListOf<ScanQuery>()

        var number: String? = null
        var setCode: String? = null
        var lang = "en"
        for (line in lines) {
            val t = line.text.uppercase()
            if (number == null) {
                number = MTG_NUMBER_WITH_TOTAL.find(t)?.groupValues?.get(1)
                    ?: MTG_NUMBER_NO_TOTAL.find(t)?.groupValues?.get(1)
            }
            if (setCode == null) {
                MTG_SET_LANG.find(t)?.let { m ->
                    val code = m.groupValues[1]
                    if (code.any { it.isLetter() }) {
                        setCode = code
                        lang = scryfallLang(m.groupValues[2])
                    }
                }
            }
        }
        if (number != null && setCode != null) {
            val n = number!!.trimStart('0').ifEmpty { "0" }
            result += ScanQuery.ByCode(Game.MTG, "$setCode $n", setCode!!, n, lang)
        }

        // El nombre está en la primera línea de la carta (la más alta).
        lines.sortedBy { it.top }
            .map { it.text.trim() }
            .firstOrNull { looksLikeName(it) }
            ?.let { result += ScanQuery.ByName(Game.MTG, it) }

        return result
    }

    private fun scryfallLang(code: String) = when (code) {
        "JP", "JA" -> "ja"
        "ZHS" -> "zhs"
        "ZHT" -> "zht"
        else -> code.lowercase()
    }

    private fun looksLikeName(s: String): Boolean {
        if (s.length < 3 || s.length > 40) return false
        if (s.any { it.isDigit() }) return false
        val letters = s.count { it.isLetter() }
        return letters >= s.length * 0.7 && s.first().isUpperCase()
    }

    // ------------------------------------------------------------ One Piece

    private val OP_CODE = Regex("""\b(OP|ST|EB|PRB)\s?(\d{2})\s?[-–]\s?(\d{3})\b""")
    private val OP_PROMO = Regex("""\bP\s?[-–]\s?(\d{3})\b""")

    private fun parseOnePiece(raw: String): ScanQuery? {
        val text = fixLetterO(raw.uppercase())
        OP_CODE.find(text)?.let {
            val code = "${it.groupValues[1]}${it.groupValues[2]}-${it.groupValues[3]}"
            return ScanQuery.ByCode(Game.ONE_PIECE, code)
        }
        OP_PROMO.find(text)?.let {
            return ScanQuery.ByCode(Game.ONE_PIECE, "P-${it.groupValues[1]}")
        }
        return null
    }

    /** El OCR suele leer la O de "OP" como un cero. */
    private fun fixLetterO(s: String) = s.replace(Regex("""\b0P(?=\s?\d)"""), "OP")

    // -------------------------------------------------------------- Lorcana

    // Ejemplo de la línea inferior: "12/204 • EN • 3"  (número/total • idioma • set)
    private val LORCANA_LINE = Regex(
        """(\d{1,3})\s*/\s*(\d{1,3})\s*[•·.*\-]?\s*([A-Z]{2})\s*[•·.*\-]?\s*(\d{1,2})\b"""
    )
    private val LORCANA_TYPED = Regex("""^\s*(\d{1,2})\s*[/ -]\s*(\d{1,3})\s*$""")

    private fun parseLorcana(lines: List<OcrLine>): ScanQuery? {
        for (line in lines) {
            val m = LORCANA_LINE.find(line.text.uppercase()) ?: continue
            val number = m.groupValues[1].trimStart('0').ifEmpty { "0" }
            val set = m.groupValues[4].trimStart('0').ifEmpty { "0" }
            return ScanQuery.ByCode(Game.LORCANA, "$set/$number", set, number, m.groupValues[3].lowercase())
        }
        return null
    }

    // ------------------------------------------------------------ Riftbound

    // Ejemplo: "OGN • 001/298"
    private val RB_CODE = Regex("""\b([A-Z]{3})\s*[•·*.\-–]?\s*(\d{3})[A-Z]?\s*/\s*(\d{3})\b""")
    private val RB_TYPED = Regex("""^([A-Z]{3})\s*[-\s]\s*(\d{1,3})$""")

    private fun parseRiftbound(raw: String): ScanQuery? {
        val m = RB_CODE.find(raw.uppercase()) ?: return null
        val set = m.groupValues[1]
        val num = m.groupValues[2]
        return ScanQuery.ByCode(Game.RIFTBOUND, "$set-$num", set, num)
    }

    // ------------------------------------------------- Dragon Ball Fusion World

    private val DB_CODE = Regex("""\b(FB|FS|SB|EB)\s?(\d{2})\s?[-–]\s?(\d{2,3})\b""")
    private val DB_PROMO = Regex("""\bFP\s?[-–]\s?(\d{3})\b""")

    private fun parseDbfw(raw: String): ScanQuery? {
        val text = raw.uppercase()
        DB_CODE.find(text)?.let {
            val code = "${it.groupValues[1]}${it.groupValues[2]}-${it.groupValues[3]}"
            return ScanQuery.ByCode(Game.DBFW, code)
        }
        DB_PROMO.find(text)?.let {
            return ScanQuery.ByCode(Game.DBFW, "FP-${it.groupValues[1]}")
        }
        return null
    }
}
