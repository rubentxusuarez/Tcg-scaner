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
        val foil: Boolean = false,   // en Magic, la estrella ★ junto a la edición indica foil
        val promoHint: Boolean = false,   // One Piece: la carta lleva sello de promo («4th Anniversary», «Winner»…)
    ) : ScanQuery() {
        override val key get() = "${game.name}:code:$code:$set:$number:$lang"
        override val label get() = code
    }

    data class ByName(override val game: Game, val name: String) : ScanQuery() {
        override val key get() = "${game.name}:name:${name.lowercase()}"
        override val label get() = name
    }
}

const val DON_CODE = "DON!!"

object Parsers {

    /** Códigos de edición de Magic que existen (se cargan de Scryfall al abrir la app). */
    @Volatile
    var knownMtgSets: Set<String> = emptySet()


    /** Devuelve las consultas candidatas, de la más fiable a la menos. */
    fun parse(game: Game, lines: List<OcrLine>): List<ScanQuery> {
        if (lines.isEmpty()) return emptyList()
        return when (game) {
            Game.MTG -> parseMtg(lines)
            Game.ONE_PIECE -> listOfNotNull(parseOnePiece(lines.joinToString("\n") { it.text }))
            Game.LORCANA -> listOfNotNull(parseLorcana(lines))
            Game.RIFTBOUND -> listOfNotNull(parseRiftbound(lines.joinToString("\n") { it.text }))
            Game.DBFW -> listOfNotNull(parseDbfw(lines.joinToString("\n") { it.text }))
            Game.POKEMON -> listOfNotNull(parsePokemon(lines.joinToString("\n") { it.text }))
            Game.PALWORLD -> listOfNotNull(parsePalworld(lines.joinToString("\n") { it.text }))
        }
    }

    // Palworld: código abajo, «EBP01-001», «ETD01-012», «ESOUL-002» (las letras E/B/P/T/D/S/O/U/L delante)
    private val PW_CODE = Regex("""\b(E[A-Z]{1,4}[0-9OILS]{0,2})\s?[-–—_.]\s?([0-9OILSB]{3})(?![0-9])""")

    private fun parsePalworld(raw: String): ScanQuery? {
        val t = raw.uppercase()
        for (m in PW_CODE.findAll(t)) {
            var pre = m.groupValues[1]
            // «EBP0I» → «EBP01»: si las dos últimas parecen cifras (alguna lo es), las letras O/I/L/S pasan a 0/1/1/5
            if (pre.length >= 5 && pre.takeLast(2).any { it.isDigit() } && pre.takeLast(2).all { it.isDigit() || it in "OILS" })
                pre = pre.dropLast(2) + pre.takeLast(2).map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; 'S' -> '5'; else -> it } }.joinToString("")
            val num = m.groupValues[2].map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; 'S' -> '5'; 'B' -> '8'; else -> it } }.joinToString("")
            if (pre.length < 3) continue
            return ScanQuery.ByCode(Game.PALWORLD, "$pre-$num", pre, num)
        }
        return null
    }

    // Pokémon: abajo a la izquierda «PAL EN 123/193» (desde Escarlata y Púrpura) o solo «123/193»;
    // también numeraciones con letras: «TG01/TG30», «GG12/GG70», «SV045/SV122»
    private val PK_FULL = Regex("""\b([A-Z]{2,4})\s+(EN|ES|SP|FR|DE|IT|PT|JA|JP|KO)\s+([A-Z]{0,3}\d{1,3})\s*/\s*([A-Z]{0,3}\d{2,3})(?!\d)""")
    private val PK_NUM = Regex("""(?<![\d/])([A-Z]{0,3}\d{1,3})\s*/\s*([A-Z]{0,3}\d{2,3})(?![\d/])""")
    private val PK_PROMO = Regex("""\b(SVP|SWSH|SMP|XYP|BWP|MEP)\s+(?:EN\s+)?(\d{1,3})(?!\d)""")
    private val PK_TYPED = Regex("""(?i)^([a-z]{2,4})\s*[ -]?\s*(\d{1,3})$""")

    private fun parsePokemon(raw: String): ScanQuery? {
        val t = raw.uppercase()
        PK_FULL.find(t)?.let { m ->
            val n = m.groupValues[3].trimStart('0').ifEmpty { "0" }
            return ScanQuery.ByCode(Game.POKEMON, "$n/${m.groupValues[4]}", m.groupValues[1], n, scryfallLang(m.groupValues[2]))
        }
        PK_PROMO.find(t)?.let { m ->
            val n = m.groupValues[2].trimStart('0').ifEmpty { "0" }
            return ScanQuery.ByCode(Game.POKEMON, n, m.groupValues[1], n)
        }
        // Solo número/total: se evita confundirlo con daños o PS (el total tiene que ser razonable)
        PK_NUM.findAll(t).firstOrNull { m ->
            val tot = m.groupValues[2].filter { it.isDigit() }.toIntOrNull() ?: 0
            tot in 15..400
        }?.let { m ->
            val n = m.groupValues[1].let { if (it.any { c -> c.isLetter() }) it else it.trimStart('0').ifEmpty { "0" } }
            return ScanQuery.ByCode(Game.POKEMON, "$n/${m.groupValues[2]}", "", n)
        }
        return null
    }

    /** Si el texto escrito a mano parece un código, lo convierte en consulta. */
    fun parseTyped(game: Game, text: String): ScanQuery? {
        val t = text.trim()
        return when (game) {
            Game.ONE_PIECE -> parseOnePiece(t)
            Game.DBFW -> parseDbfw(t)
            Game.PALWORLD -> parsePalworld(t)
            Game.POKEMON -> parsePokemon(t) ?: PK_TYPED.matchEntire(t)?.let {
                ScanQuery.ByCode(game, it.groupValues[2], it.groupValues[1].uppercase(), it.groupValues[2].trimStart('0').ifEmpty { "0" })
            }
            Game.RIFTBOUND -> parseRiftbound(t) ?: RB_TYPED.find(t.uppercase())?.let {
                val set = it.groupValues[1]
                val num = it.groupValues[2].padStart(3, '0')
                ScanQuery.ByCode(game, "$set-$num", set, num)
            }
            Game.LORCANA -> LORCANA_PROMO_TYPED.matchEntire(t)?.let {
                ScanQuery.ByCode(Game.LORCANA, "${it.groupValues[2].uppercase()}/${it.groupValues[1].trimStart('0')}",
                    it.groupValues[2].uppercase(), it.groupValues[1].trimStart('0').ifEmpty { "0" })
            } ?: LORCANA_TYPED.matchEntire(t)?.let {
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
    // Cartas desde 2023: la rareza va delante ("M 0395")
    private val MTG_RARITY_FIRST = Regex("""(?:^|\s)([CURMSLTP])\s*(\d{3,4})\b""")
    // Edición e idioma separados por • (normal) o ★ (foil); el OCR a veces lee la estrella como * o +
    private val MTG_SET_LANG = Regex(
        """(?:^|\s)([A-Z0-9]{3,5})(?:\s*([^A-Z0-9\s]{1,2})\s*|\s+)(EN|ES|SP|FR|DE|IT|PT|JA|JP|KO|KR|RU|ZHS|ZHT|CS|CT|PH)\b"""
    )
    private val FOIL_MARKS = setOf('★', '☆', '✦', '✧', '*', '+', '✱', '✶', '✪', '#', '%', '&', '¥', '×', '⁎', '∗', '❋', '✳')
    // El OCR también lee la estrella como una letra o cifra pegada: «ECLXEN», «ECL K EN», «ECL4EN»
    private val MTG_SET_STAR_LETTER = Regex(
        """(?:^|\s)([A-Z0-9]{3,4})\s?([XKYTW4]|TT)\s?(EN|ES|SP|FR|DE|IT|PT|JA|JP|KO|KR|RU|ZHS|ZHT|CS|CT|PH)\b"""
    )
    private val MTG_TYPED = Regex("""(?i)^([a-z0-9]{3,5})\s*[ /#-]\s*(\d{1,4}[a-z]?)$""")

    private fun parseMtg(lines: List<OcrLine>): List<ScanQuery> {
        val result = mutableListOf<ScanQuery>()

        var number: String? = null
        var setCode: String? = null
        var lang = "en"
        var foil = false
        for (line in lines) {
            // El OCR confunde a veces la O con el cero en el número ("M O395")
            val t = line.text.uppercase().replace(Regex("""\b([CURMSLTP])\s*O(\d{3})\b"""), "$1 0$2")
            if (number == null) {
                number = MTG_NUMBER_WITH_TOTAL.find(t)?.groupValues?.get(1)
                    ?: MTG_NUMBER_NO_TOTAL.find(t)?.groupValues?.get(1)
                    ?: MTG_RARITY_FIRST.findAll(t).firstOrNull { m ->
                        // "© 2024" se lee a veces como "C 2024": no es un número de colección
                        !(m.groupValues[1] == "C" && (m.groupValues[2].toIntOrNull() ?: 0) in 1993..2040)
                    }?.groupValues?.get(2)
            }
        }
        // Edición e idioma: se buscan de abajo arriba (van en la esquina inferior)
        for (line in lines.sortedByDescending { it.top }) {
            val t = line.text.uppercase()
            if (setCode == null) {
                val known = knownMtgSets
                for (m in MTG_SET_LANG.findAll(t)) {
                    val code = m.groupValues[1]
                    if (code.any { it.isLetter() } && code !in NOT_SETS && (known.isEmpty() || code in known)) {
                        setCode = code
                        lang = scryfallLang(m.groupValues[3])
                        foil = m.groupValues[2].any { it in FOIL_MARKS }
                        break
                    }
                }
                // Estrella leída como letra: solo si la edición (sin esa letra) existe de verdad
                if (setCode == null && known.isNotEmpty()) for (m in MTG_SET_STAR_LETTER.findAll(t)) {
                    val code = m.groupValues[1]
                    if (code.any { it.isLetter() } && code !in NOT_SETS && code in known) {
                        setCode = code
                        lang = scryfallLang(m.groupValues[3])
                        foil = true
                        break
                    }
                }
            }
        }
        if (number != null && setCode != null) {
            val n = number!!.trimStart('0').ifEmpty { "0" }
            result += ScanQuery.ByCode(Game.MTG, "$setCode $n", setCode!!, n, lang, foil)
        }

        // El nombre está en la primera línea de la carta (la más alta).
        lines.sortedBy { it.top }
            .map { cleanName(it.text) }   // sin el coste de maná que el OCR pega al final
            .firstOrNull { looksLikeName(it) }
            ?.let { result += ScanQuery.ByName(Game.MTG, it) }

        return result
    }

    /** Palabras que podrían parecer un código de edición delante del idioma. */
    private val NOT_SETS = setOf("THE", "AND", "TM", "WIZARDS", "COAST")

    // En las cartas impresas: SP = español, KR = coreano, CS/CT = chino simplificado/tradicional
    private fun scryfallLang(code: String) = when (code) {
        "JP", "JA" -> "ja"
        "SP", "ES" -> "es"
        "KR", "KO" -> "ko"
        "ZHS", "CS" -> "zhs"
        "ZHT", "CT" -> "zht"
        else -> code.lowercase()
    }

    private val TRAILING_MANA = Regex("""(\s+[\dXWUBRGCO@®©(){}①-⑳•*.:;]{1,3})+$""")

    private fun cleanName(raw: String) = raw.trim().replace(TRAILING_MANA, "").trim().trimEnd(',', '.', '-')

    private fun looksLikeName(s: String): Boolean {
        if (s.length < 3 || s.length > 40) return false
        if (s.any { it.isDigit() }) return false
        val letters = s.count { it.isLetter() }
        return letters >= s.length * 0.7 && s.first().isUpperCase()
    }

    // ------------------------------------------------------------ One Piece

    // Detrás del número va pegada la rareza («OP14-083UC»): basta con que no siga otra cifra
    private val OP_CODE = Regex("""\b(OP|ST|EB|PRB|UP)\s?(\d{2})\s?[-–—_.]\s?(\d{3})(?!\d)""")
    private val OP_PROMO = Regex("""\b(UP|P)\s?[-–—_.]\s?(\d{3})(?!\d)""")

    // Las cartas DON!! no llevan código: solo "DON!! CARD"
    private val OP_DON = Regex("""D[O0]N\s*[!I1L|]{0,3}\s*C\s*A\s*R\s*D""")

    private fun parseOnePiece(raw: String): ScanQuery? {
        val text = fixLetterO(raw.uppercase())
        // Sellos de las versiones promo: la app elegirá esa versión (de Cardmarket) en vez de la normal
        val promo = Regex("""ANNIVERSARY|ANNIVERSAR|WINNER|FINALIST|JUDGE|CHAMPION|PRE-?RELEASE|TOURNAMENT|STORE\s?(EVENT|TOURNAMENT)""").containsMatchIn(text)
        OP_CODE.find(text)?.let {
            val code = "${it.groupValues[1]}${it.groupValues[2]}-${it.groupValues[3]}"
            return ScanQuery.ByCode(Game.ONE_PIECE, code, promoHint = promo)
        }
        OP_PROMO.find(text)?.let {
            return ScanQuery.ByCode(Game.ONE_PIECE, "${it.groupValues[1]}-${it.groupValues[2]}")
        }
        if (OP_DON.containsMatchIn(text)) return ScanQuery.ByCode(Game.ONE_PIECE, DON_CODE)
        return null
    }

    /** El OCR suele leer la O de "OP" como un cero. */
    private fun fixLetterO(s: String) = s.replace(Regex("""\b0P(?=\s?[\dO])"""), "OP")
        // y dentro del código confunde cifras con letras: «OP14-O83», «OP1A-083», «0P14-0B3»
        .replace(Regex("""\b(OP|ST|EB|PRB)\s?([0-9OIL]{2})\s?([-–—_.])\s?([0-9OILBS]{3})""")) { m ->
            fun d(x: String) = x.map { c -> when (c) { 'O' -> '0'; 'I', 'L' -> '1'; 'B' -> '8'; 'S' -> '5'; else -> c } }.joinToString("")
            m.groupValues[1] + d(m.groupValues[2]) + "-" + d(m.groupValues[4])
        }

    // -------------------------------------------------------------- Lorcana

    // Ejemplo de la línea inferior: "12/204 • EN • 3"  (número/total • idioma • set)
    // En las promos el total es el código de la colección promo: "10/P4 • EN • 13" → carta 10 del set P4
    private val LORCANA_LINE = Regex(
        """(\d{1,3})\s*/\s*(\d{1,3}|[A-Z]{1,3}\s?\d{0,2})\s*[•·.*\-]?\s*([A-Z]{2})\s*[•·.*\-]?\s*(\d{1,2})\b"""
    )
    private val LORCANA_PROMO_TYPED = Regex("""^\s*(\d{1,3})\s*/\s*([A-Za-z]{1,3}\d{1,2})\s*$""")
    private val LORCANA_TYPED = Regex("""^\s*(\d{1,2})\s*[/ -]\s*(\d{1,3})\s*$""")

    private fun parseLorcana(lines: List<OcrLine>): ScanQuery? {
        for (line in lines) {
            val m = LORCANA_LINE.find(line.text.uppercase()) ?: continue
            val number = m.groupValues[1].trimStart('0').ifEmpty { "0" }
            val total = m.groupValues[2].replace(" ", "")
            // Promo: el «total» lleva letras (P1…P4, C2, D23, CC1…)
            val set = if (total.any { it.isLetter() }) total
                else m.groupValues[4].trimStart('0').ifEmpty { "0" }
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
