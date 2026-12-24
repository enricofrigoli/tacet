package app.tacet.chat.formula

import app.tacet.chat.formula.Formula.Face
import app.tacet.chat.formula.Formula.Grid
import app.tacet.chat.formula.Formula.Grid.Look
import app.tacet.chat.formula.Formula.Grid.Side
import app.tacet.chat.formula.Formula.Kind
import app.tacet.chat.formula.Formula.Mark
import app.tacet.chat.formula.Formula.Symbol

/** Deeper parts are shown as plain text, so a hostile reply cannot exhaust the stack. */
private const val MAX_DEPTH = 24

/**
 * Reads the LaTeX that models write in formulas.
 *
 * It never fails. A command that it does not know is shown by its name, and a missing bracket ends with the text,
 * which is normal while a reply still arrives.
 */
fun parseFormula(tex: String): Formula = FormulaParser(tex).parse()

/**
 * Reads a formula inside a sentence. Every part comes with the text it was made from, so that a long formula can be
 * cut and still be copied as it was written.
 */
fun parseFormulaParts(tex: String): List<Pair<Formula, String>> = FormulaParser(tex).parseParts()

private class FormulaParser(private val text: String) {
    private var at = 0
    private var depth = 0

    /** Set inside commands such as `\mathbf`. */
    private var face: Face? = null
    private var alphabet: Alphabet? = null

    private val isAtEnd get() = at >= text.length

    fun parse(): Formula {
        val rows = readRows(isAlone = true)
        return rows.singleOrNull()?.singleOrNull() ?: aligned(rows)
    }

    fun parseParts(): List<Pair<Formula, String>> {
        val parts = mutableListOf<Formula>()
        val ends = mutableListOf<Int>()
        readParts(parts, onPart = {
            while (ends.size > parts.size) ends.removeAt(ends.lastIndex)
            while (ends.size < parts.size) ends += at
            if (ends.isNotEmpty()) ends[ends.lastIndex] = at
        })
        // Rows and leftovers need the whole view.
        if (!isAtEnd) return listOf(FormulaParser(text).parse() to text)
        return parts.mapIndexed { i, part -> part to text.substring(if (i == 0) 0 else ends[i - 1], ends[i]) }
    }

    // Rows and cells

    /** Reads up to the end of an environment or of the text. `&` starts a new cell and `\\` a new row. */
    private fun readRows(isAlone: Boolean = false): List<List<Formula>> {
        val rows = mutableListOf(mutableListOf<Formula>())
        while (true) {
            rows.last() += readRow()
            when {
                isAtEnd || text.startsWith("\\end", at) && !isAlone -> break
                text[at] == '&' -> {
                    at++
                    continue
                }
                text.startsWith("\\\\", at) || text.startsWith("\\cr", at) -> {
                    at += if (text[at + 1] == '\\') 2 else 3
                    if (peek() == '*') at++
                    // The distance to the next row, as in \\[4pt]. A matrix can start with a bracket, too.
                    ROW_DISTANCE.matchAt(text, at)?.let { at = it.range.last + 1 }
                    rows += mutableListOf<Formula>()
                }
                // A bracket or an end without a beginning.
                text[at] == '\\' -> {
                    readCommandName()
                    if (peek() == '{') readRaw()
                }
                else -> at++
            }
        }
        if (rows.size > 1 && rows.last().all { it == EMPTY }) rows.removeAt(rows.lastIndex)
        return rows
    }

    /** Reads one cell. It stops before anything that ends it and leaves that to the caller. */
    private fun readRow(end: Char? = null): Formula {
        val parts = mutableListOf<Formula>()
        readParts(parts, end)
        return parts.singleOrNull() ?: Formula.Row(parts)
    }

    private fun readParts(parts: MutableList<Formula>, end: Char? = null, onPart: () -> Unit = {}) {
        while (true) {
            skipBlanks()
            if (isAtEnd || text[at] == '}' || text[at] == '&' || text[at] == end) break
            if (text[at] == '\\' && STOPS.any { isCommand(it) }) break
            when (text[at]) {
                '^', '_' -> {
                    val isAbove = text[at++] == '^'
                    attach(parts, readArgument(), isAbove)
                }
                '\'' -> {
                    val start = at
                    while (peek() == '\'') at++
                    attach(parts, Symbol("′".repeat(at - start)), isAbove = true)
                }
                else -> readPart(parts)?.let { parts += it }
            }
            onPart()
        }
    }

    private fun attach(parts: MutableList<Formula>, script: Formula, isAbove: Boolean) {
        val last = parts.removeLastOrNull()
        val isBrace = last is Formula.Marked && last.mark == if (isAbove) Mark.OVERBRACE else Mark.UNDERBRACE
        parts += when {
            isBrace -> if (isAbove) Formula.Stack(last, above = script) else Formula.Stack(last, below = script)
            last is Formula.Scripts && isAbove && last.above == null -> last.copy(above = script)
            last is Formula.Scripts && !isAbove && last.below == null -> last.copy(below = script)
            // As in f'^2, where both belong above.
            last is Formula.Scripts && isAbove && last.above is Symbol -> last.copy(above = Formula.Row(listOf(last.above, script)))
            // A second one that has no place anymore. Putting it around the first one could nest without end.
            last is Formula.Scripts -> {
                parts += last
                if (isAbove) Formula.Scripts(null, above = script) else Formula.Scripts(null, below = script)
            }
            isAbove -> Formula.Scripts(last, above = script)
            else -> Formula.Scripts(last, below = script)
        }
    }

    // One part

    private fun readPart(before: MutableList<Formula>): Formula? {
        val char = text[at]
        return when {
            char == '\\' -> readCommand(before)
            char == '{' -> readGroup()
            char in '0'..'9' -> Symbol(readNumber(), face = face ?: Face.UPRIGHT)
            char == '~' -> Formula.Space(SPACES.getValue(" ")).also { at++ }
            char == '$' -> null.also { at++ }
            else -> signFor(readCharacter())
        }
    }

    private fun readNumber(): String {
        val start = at
        while (!isAtEnd && (text[at] in '0'..'9' || (text[at] in ".," && text.getOrNull(at + 1) in '0'..'9'))) at++
        return text.substring(start, at)
    }

    /** Some signs consist of two halves. */
    private fun readCharacter(): String {
        val length = if (text[at].isHighSurrogate() && at + 1 < text.length) 2 else 1
        return text.substring(at, at + length).also { at += length }
    }

    private fun signFor(char: String): Symbol = when (char) {
        "-" -> Symbol("−", Kind.BINARY, plain = "-")
        "*" -> Symbol("∗", Kind.BINARY, plain = "*")
        "+", "±", "×", "·", "÷", "∪", "∩", "⊕", "⊗", "∧", "∨" -> Symbol(char, Kind.BINARY)
        "(", "[" -> Symbol(char, Kind.OPEN)
        ")", "]", "!", "?" -> Symbol(char, Kind.CLOSE)
        ",", ";" -> Symbol(char, Kind.COMMA)
        "=", "<", ">", ":", "≤", "≥", "≠", "≈", "∈", "→", "⇒", "⇔", "≡", "∼", "⊂", "⊆" -> Symbol(char, Kind.RELATION)
        else -> letter(char)
    }

    private fun letter(char: String): Symbol {
        val first = char.first()
        val isMathLetter = first in 'a'..'z' || first in 'A'..'Z' || first in 'α'..'ω'
        val wanted = face ?: if (isMathLetter) Face.ITALIC else Face.UPRIGHT
        val special = alphabet?.takeIf { char.length == 1 }?.let { letterIn(it, first) }
        return if (special == null || special == char) {
            Symbol(char, face = wanted)
        } else {
            Symbol(special, plain = char, face = if (alphabet == Alphabet.SCRIPT) Face.ITALIC else Face.BOLD)
        }
    }

    // Groups and arguments

    private fun readGroup(): Formula = deeper {
        at++
        val content = readRow()
        // A row that ended early, for example at an "&" that is out of place.
        val rest = mutableListOf<Formula>()
        while (!isAtEnd && text[at] != '}' && !isCommand("end") && !isCommand("right")) {
            if (text[at] == '&') at++ else readCommandName()
            rest += readRow()
        }
        if (peek() == '}') at++
        if (rest.isEmpty()) content else Formula.Row(listOf(content) + rest)
    }

    /** Reads `{...}`, or a single letter, digit or command without brackets. */
    private fun readArgument(): Formula {
        skipBlanks()
        if (isAtEnd || text[at] in "}&") return EMPTY
        if (text[at] in '0'..'9') return Symbol(text[at++].toString(), face = face ?: Face.UPRIGHT)
        if (text[at] == '\\' && STOPS.any { isCommand(it) }) return EMPTY
        return deeper { readPart(mutableListOf()) ?: EMPTY }
    }

    private fun <T> withFace(face: Face?, alphabet: Alphabet? = null, read: () -> T): T {
        val before = this.face to this.alphabet
        this.face = face
        this.alphabet = alphabet
        return read().also {
            this.face = before.first
            this.alphabet = before.second
        }
    }

    /** Reads `[...]` if it is there. */
    private fun readOption(): Formula? {
        skipBlanks()
        if (peek() != '[') return null
        at++
        return deeper { readRow(end = ']') }.also { if (peek() == ']') at++ }
    }

    /** Reads `{...}` as it is written. */
    private fun readRaw(): String {
        skipBlanks()
        if (peek() != '{') return if (isAtEnd) "" else readCharacter()
        val start = ++at
        var open = 1
        while (!isAtEnd) {
            when (text[at]) {
                '\\' -> at++
                '{' -> open++
                '}' -> if (--open == 0) return text.substring(start, at++)
            }
            at++
        }
        at = text.length
        return text.substring(minOf(start, at))
    }

    private fun deeper(read: () -> Formula): Formula {
        if (depth >= MAX_DEPTH) return Symbol(text.substring(at)).also { at = text.length }
        depth++
        return read().also { depth-- }
    }

    // Commands

    private fun readCommandName(): String {
        val start = ++at
        while (!isAtEnd && (text[at] in 'a'..'z' || text[at] in 'A'..'Z')) at++
        if (at == start && !isAtEnd) return readCharacter()
        return text.substring(start, at)
    }

    private fun isCommand(name: String): Boolean {
        if (!text.startsWith(name, at + 1) || text[at] != '\\') return false
        val after = text.getOrNull(at + 1 + name.length)
        return !name.last().isLetter() || after == null || !(after in 'a'..'z' || after in 'A'..'Z')
    }

    private fun readCommand(before: MutableList<Formula>): Formula? {
        val name = readCommandName()
        SYMBOLS[name]?.let { symbol ->
            val isBold = face == Face.BOLD || face == Face.BOLD_ITALIC
            return if (isBold) symbol.copy(face = if (symbol.face == Face.ITALIC) Face.BOLD_ITALIC else Face.BOLD) else symbol
        }
        OPERATORS[name]?.let { operator ->
            return operator.copy(
                hasLimits = when {
                    skipCommand("limits") -> true
                    skipCommand("nolimits") -> false
                    else -> operator.hasLimits
                },
            )
        }
        SPACES[name]?.let { return Formula.Space(it) }
        MARKS[name]?.let { return Formula.Marked(readArgument(), it) }
        FACES[name]?.let { return withFace(it) { readArgument() } }
        ALPHABETS[name]?.let { return withFace(face, it) { readArgument() } }
        TEXT_FACES[name]?.let { return words(readRaw(), it) }
        BRACKET_SIZES[name.trimEnd('l', 'r', 'm').ifEmpty { name }]?.let { return readBracket(name, it) }
        return when (name) {
            "frac", "cfrac" -> Formula.Fraction(readArgument(), readArgument())
            "dfrac" -> Formula.Fraction(readArgument(), readArgument(), isLarge = true)
            "tfrac" -> Formula.Fraction(readArgument(), readArgument(), isLarge = false)
            "binom", "dbinom", "tbinom" ->
                Formula.Fence("(", listOf(Formula.Fraction(readArgument(), readArgument(), hasLine = false)), ")")
            "sqrt" -> {
                val degree = readOption()
                Formula.Root(readArgument(), degree)
            }
            "left" -> readFence()
            "begin" -> readEnvironment()
            "operatorname" -> {
                val hasLimits = peek() == '*'
                if (hasLimits) at++
                Formula.Operator(readRaw().replace("\\,", " ").replace("\\", ""), isWord = true, hasLimits)
            }
            "overset", "stackrel" -> readArgument().let { above -> Formula.Stack(readArgument(), above = above) }
            "underset" -> readArgument().let { below -> Formula.Stack(readArgument(), below = below) }
            "xrightarrow", "xRightarrow", "xmapsto" -> readOption().let { Formula.Arrow(readArgument(), it, pointsLeft = false) }
            "xleftarrow", "xLeftarrow" -> readOption().let { Formula.Arrow(readArgument(), it, pointsLeft = true) }
            "boxed", "fbox" -> Formula.Frame(readArgument())
            "substack" -> readSubstack()
            "not" -> negated(readArgument())
            "bmod" -> Formula.Operator("mod", isWord = true, hasLimits = false)
            "mod" -> Formula.Row(listOf(Formula.Space(1f), upright("mod"), Formula.Space(0.3f)))
            "pmod" -> Formula.Row(
                listOf(Formula.Space(1f), Symbol("("), upright("mod"), Formula.Space(0.3f), readArgument(), Symbol(")")),
            )
            "tag" -> {
                if (peek() == '*') at++
                Formula.Row(listOf(Formula.Space(2f), Symbol("("), words(readRaw(), Face.UPRIGHT), Symbol(")")))
            }
            "ce" -> chemistry(readRaw())
            "color" -> null.also { readRaw() }
            "textcolor", "colorbox" -> readRaw().let { readArgument() }
            "phantom", "hphantom", "vphantom", "label", "hspace", "vspace", "rule", "cline", "arraystretch" -> null.also { readRaw() }
            "smash", "mathop", "mathrel", "mathbin", "mathord", "mathopen", "mathclose", "mathinner", "ensuremath" -> readArgument()
            "middle" -> null.also { readDelimiter() }
            "over" -> Formula.Fraction(Formula.Row(before.toList()).also { before.clear() }, deeper { readRow() })
            "{", "}", "|", "%", "$", "#", "&", "_" -> Symbol(
                if (name == "|") "‖" else name,
                when (name) {
                    "{" -> Kind.OPEN
                    "}" -> Kind.CLOSE
                    else -> Kind.ORDINARY
                },
            )
            in IGNORED, "" -> null
            // Not known here. Its name says more than an empty space.
            else -> upright("\\$name")
        }
    }

    private fun skipCommand(name: String): Boolean {
        skipBlanks()
        return (peek() == '\\' && isCommand(name)).also { if (it) at += name.length + 1 }
    }

    private fun upright(text: String) = Symbol(text, face = Face.UPRIGHT)

    /** Ordinary words. They can contain a formula again, between dollar signs. */
    private fun words(raw: String, face: Face): Formula {
        val parts = raw.split('$').mapIndexedNotNull { i, part ->
            when {
                part.isEmpty() -> null
                i % 2 == 0 -> Symbol(part.replace("~", " ").replace(ESCAPED, "$1"), face = face)
                depth >= MAX_DEPTH -> upright(part)
                else -> FormulaParser(part).also { it.depth = depth + 1 }.parse()
            }
        }
        return parts.singleOrNull() ?: Formula.Row(parts)
    }

    private fun negated(formula: Formula): Formula {
        val opposite = (formula as? Symbol)?.let { NEGATED[it.text] }
        return if (opposite != null) formula.copy(text = opposite, plain = null) else Formula.Marked(formula, Mark.CANCEL)
    }

    /** Numbers after a letter are small and low, and so are charges, but high. */
    private fun chemistry(raw: String): Formula = FormulaParser(
        raw.replace("<=>", "\\rightleftharpoons ").replace("->", "\\rightarrow ")
            .replace(Regex("(?<=[A-Za-z)\\]])(\\d+)"), "_{$1}")
            .replace(Regex("\\^(\\d*[+-])"), "^{$1}"),
    ).also {
        it.depth = depth + 1
        it.face = Face.UPRIGHT
    }.let { if (depth >= MAX_DEPTH) upright(raw) else it.parse() }

    // Brackets that grow

    private fun readDelimiter(): String {
        skipBlanks()
        if (isAtEnd) return "."
        if (text[at] != '\\') return readCharacter()
        val name = readCommandName()
        return when (name) {
            "{", "}" -> name
            "|" -> "‖"
            else -> SYMBOLS[name]?.text ?: "."
        }
    }

    private fun readBracket(name: String, height: Float): Formula {
        val sign = readDelimiter()
        val kind = when {
            name.endsWith("l") -> Kind.OPEN
            name.endsWith("r") -> Kind.CLOSE
            name.endsWith("m") -> Kind.RELATION
            sign in "([{⟨⌊⌈" -> Kind.OPEN
            sign in ")]}⟩⌋⌉" -> Kind.CLOSE
            else -> Kind.ORDINARY
        }
        return Formula.Bracket(sign, height, kind)
    }

    private fun readFence(): Formula = deeper {
        val left = readDelimiter()
        val parts = mutableListOf<Formula>()
        val separators = mutableListOf<String>()
        var part = mutableListOf(readRow())
        while (!isAtEnd && !isCommand("right") && !isCommand("end") && text[at] != '}') {
            if (isCommand("middle")) {
                readCommandName()
                parts += part.singleOrNull() ?: Formula.Row(part)
                separators += readDelimiter()
                part = mutableListOf()
            } else if (text[at] == '&') {
                at++
            } else {
                readCommandName()
            }
            part += readRow()
        }
        parts += part.singleOrNull() ?: Formula.Row(part)
        val right = if (skipCommand("right")) readDelimiter() else "."
        Formula.Fence(left, parts, right, separators)
    }

    // Environments

    private fun readEnvironment(): Formula = deeper {
        val name = readRaw().trim().trimEnd('*')
        val columns = if (name == "array" || name == "alignedat" || name == "alignat") {
            readOption()
            readRaw()
        } else {
            ""
        }
        val rows = readRows()
        if (isCommand("end")) {
            readCommandName()
            readRaw()
        }
        when (name) {
            "matrix", "smallmatrix" -> matrix(rows, if (name == "matrix") Look.NORMAL else Look.SMALL)
            "pmatrix" -> Formula.Fence("(", listOf(matrix(rows)), ")")
            "bmatrix" -> Formula.Fence("[", listOf(matrix(rows)), "]")
            "Bmatrix" -> Formula.Fence("{", listOf(matrix(rows)), "}")
            "vmatrix" -> Formula.Fence("|", listOf(matrix(rows)), "|")
            "Vmatrix" -> Formula.Fence("‖", listOf(matrix(rows)), "‖")
            "cases", "dcases" -> Formula.Fence("{", listOf(cases(rows, name)), ".")
            "rcases", "drcases" -> Formula.Fence(".", listOf(cases(rows, name)), "}")
            "array" -> {
                val sides = columns.mapNotNull { mapOf('l' to Side.START, 'c' to Side.CENTER, 'r' to Side.END)[it] }
                grid(rows, sides.ifEmpty { listOf(Side.CENTER) }, Look.NORMAL, List(sides.size) { 1f })
            }
            "gather", "gathered", "multline" -> grid(rows, listOf(Side.CENTER), Look.LARGE)
            "equation", "displaymath", "math" -> rows.singleOrNull()?.singleOrNull() ?: aligned(rows)
            "eqnarray" -> grid(rows, listOf(Side.END, Side.CENTER, Side.START), Look.LARGE, listOf(0.25f, 0.25f))
            else -> aligned(rows)
        }
    }

    private fun readSubstack(): Formula = deeper {
        skipBlanks()
        if (peek() != '{') return@deeper readArgument()
        val raw = readRaw()
        val rows = FormulaParser(raw).also { it.depth = depth + 1 }.readRows(isAlone = true)
        matrix(rows, Look.SMALL)
    }

    private fun matrix(rows: List<List<Formula>>, look: Look = Look.NORMAL) =
        grid(rows, listOf(Side.CENTER), look, List(rows.maxOf { it.size }) { if (look == Look.SMALL) 0.6f else 1f })

    private fun cases(rows: List<List<Formula>>, name: String) =
        grid(rows, listOf(Side.START), if (name.startsWith("d")) Look.LARGE else Look.NORMAL, listOf(1f))

    /** In aligned rows, every second column begins at an equals sign and touches the one before it. */
    private fun aligned(rows: List<List<Formula>>): Formula {
        val columns = rows.maxOf { it.size }
        if (columns == 1) return grid(rows, listOf(Side.CENTER), Look.LARGE)
        // An empty part in front gives the sign the same space as in the middle of a formula.
        val spaced = rows.map { row -> row.mapIndexed { i, cell -> if (i % 2 == 0) cell else Formula.Row(listOf(EMPTY) + partsOf(cell)) } }
        return grid(spaced, List(columns) { if (it % 2 == 0) Side.END else Side.START }, Look.LARGE)
    }

    private fun partsOf(formula: Formula) = (formula as? Formula.Row)?.parts ?: listOf(formula)

    /** Makes all rows equally long. The last entry of [sides] and [gaps] counts for all further columns. */
    private fun grid(rows: List<List<Formula>>, sides: List<Side>, look: Look, gaps: List<Float> = emptyList()): Formula {
        val columns = rows.maxOf { it.size }
        return Grid(
            rows = rows.map { row -> List(columns) { row.getOrElse(it) { EMPTY } } },
            sides = List(columns) { sides.getOrElse(it) { sides.last() } },
            gaps = List(columns - 1) { gap -> gaps.getOrNull(gap) ?: gaps.lastOrNull() ?: if (gap % 2 == 0) 0f else 2f },
            look = look,
        )
    }

    private fun peek(): Char? = text.getOrNull(at)

    private fun skipBlanks() {
        while (!isAtEnd && text[at].isWhitespace()) at++
    }

    private companion object {
        val EMPTY = Formula.Row(emptyList())

        /** These end a cell. The backslash stands for the end of a row. */
        val STOPS = listOf("\\", "cr", "end", "right", "middle")
        val ROW_DISTANCE = Regex("\\s*\\[\\s*-?[\\d.]+\\s*[a-z]{2}\\s*]")
        val ESCAPED = Regex("\\\\([{}%$#&_ ])")

        val FACES = mapOf(
            "mathrm" to Face.UPRIGHT, "mathbf" to Face.BOLD, "mathit" to Face.ITALIC, "mathsf" to Face.SANS,
            "mathtt" to Face.MONO, "boldsymbol" to Face.BOLD_ITALIC, "bm" to Face.BOLD_ITALIC, "pmb" to Face.BOLD_ITALIC,
            "mathnormal" to Face.ITALIC, "symbf" to Face.BOLD,
        )
        val ALPHABETS = mapOf(
            "mathbb" to Alphabet.DOUBLE, "Bbb" to Alphabet.DOUBLE, "mathcal" to Alphabet.SCRIPT, "mathscr" to Alphabet.SCRIPT,
            "mathfrak" to Alphabet.FRAKTUR,
        )
        val TEXT_FACES = mapOf(
            "text" to Face.UPRIGHT, "textrm" to Face.UPRIGHT, "textnormal" to Face.UPRIGHT, "mbox" to Face.UPRIGHT,
            "hbox" to Face.UPRIGHT, "textbf" to Face.BOLD, "textit" to Face.ITALIC, "textsf" to Face.SANS,
            "texttt" to Face.MONO, "emph" to Face.ITALIC,
        )
        val BRACKET_SIZES = mapOf("big" to 1.2f, "Big" to 1.8f, "bigg" to 2.4f, "Bigg" to 3f)
        val MARKS = mapOf(
            "hat" to Mark.HAT, "widehat" to Mark.WIDE_HAT, "check" to Mark.HAT, "tilde" to Mark.TILDE, "widetilde" to Mark.WIDE_TILDE,
            "bar" to Mark.BAR, "overline" to Mark.OVERLINE, "underline" to Mark.UNDERLINE, "vec" to Mark.VECTOR,
            "overrightarrow" to Mark.WIDE_ARROW, "dot" to Mark.DOT, "ddot" to Mark.TWO_DOTS, "overbrace" to Mark.OVERBRACE,
            "underbrace" to Mark.UNDERBRACE, "cancel" to Mark.CANCEL, "bcancel" to Mark.CANCEL, "xcancel" to Mark.CANCEL,
        )
    }
}
