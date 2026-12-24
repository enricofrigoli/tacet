package app.tacet.chat.formula

import app.tacet.chat.formula.Formula.Face
import app.tacet.chat.formula.Formula.Grid
import app.tacet.chat.formula.Formula.Kind
import app.tacet.chat.formula.Formula.Mark

/** The room that a text needs at a font size of 1. [above] and [below] end where the ink ends. */
class Ink(val width: Float, val above: Float, val below: Float)

/** What the layout has to know about the phone's fonts. */
interface Letters {
    fun measure(text: String, face: Face): Ink

    /** Whether the fonts have a sign for every letter of [text]. */
    fun canShow(text: String): Boolean
}

/**
 * A finished part of a formula. Its origin is on the line that the letters stand on, at the left. [above] and
 * [below] say how far it reaches from there, so [below] is negative for a part that floats above the line.
 */
class Drawing(val width: Float, val above: Float, val below: Float, val pieces: List<Piece> = emptyList()) {
    val height get() = above + below

    /** Everything that is drawn. Downwards is positive, as on the screen. */
    sealed interface Piece
    class Part(val x: Float, val y: Float, val drawing: Drawing) : Piece
    class Text(val text: String, val face: Face, val size: Float, val x: Float = 0f, val y: Float = 0f) : Piece

    /** A line through [steps], drawn with a round pen. */
    class Stroke(val steps: List<Step>, val thickness: Float) : Piece

    sealed interface Step {
        data class Move(val x: Float, val y: Float) : Step
        data class Line(val x: Float, val y: Float) : Step
        data class Curve(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val x: Float, val y: Float) : Step
    }
}

/** Places the parts of a formula, after the rules that TeX uses. All lengths are multiples of the font size. */
class FormulaLayout(private val letters: Letters) {

    /** [level] is 0 for normal text, 1 for small text next to it, and 2 for even smaller text. */
    private data class Style(val level: Int, val isLarge: Boolean)

    private val Style.em get() = SCALES[level]
    private val Style.pen get() = em * 0.05f
    private val Style.smaller get() = Style(minOf(level + 1, SCALES.lastIndex), isLarge = false)

    /** The height of the minus sign. Fractions and tall brackets are centred there. */
    private val axis = letters.measure("−", Face.UPRIGHT).let { (it.above - it.below) / 2 }.coerceIn(0.15f, 0.4f)
    private val Style.axis get() = this@FormulaLayout.axis * em

    /** [isLarge] is for a formula of its own. Inside a sentence, everything is flatter. */
    fun layOut(formula: Formula, isLarge: Boolean): Drawing = draw(formula, Style(0, isLarge))

    /**
     * Places a formula inside a sentence. A long one is cut after signs such as "=" and "+", so that it can go on in
     * the next line. Each drawing comes with the number of [parts] in it.
     */
    fun layOutInText(parts: List<Formula>): List<Pair<Drawing, Int>> {
        val placed = place(parts, Style(0, isLarge = false))
        val isShort = placed.sumOf { (part, _) -> (part.x + part.drawing.width).toDouble() } < SHORT
        val pieces = mutableListOf<Pair<Drawing, Int>>()
        var start = 0
        placed.forEachIndexed { i, (_, kind) ->
            val canCut = !isShort && (kind == Kind.RELATION || kind == Kind.BINARY)
            if (canCut || i == placed.lastIndex) {
                val piece = placed.subList(start, i + 1).map { it.first }.toMutableList()
                // The space at a cut stays at the end, so that the next line does not begin with it.
                if (start > 0) piece[0] = Drawing.Part(0f, 0f, piece[0].drawing)
                placed.getOrNull(i + 1)?.let { (next, _) -> piece += Drawing.Part(0f, 0f, Drawing(next.x, 0f, 0f)) }
                pieces += join(piece) to i + 1 - start
                start = i + 1
            }
        }
        return pieces
    }

    private fun draw(formula: Formula?, style: Style): Drawing = when (formula) {
        null -> NOTHING
        is Formula.Symbol -> symbol(formula, style)
        is Formula.Row -> join(place(formula.parts, style).map { it.first })
        is Formula.Fraction -> fraction(formula, style)
        is Formula.Root -> root(formula, style)
        is Formula.Scripts -> scripts(formula, style)
        is Formula.Stack -> stack(draw(formula.base, style), small(formula.above, style), small(formula.below, style), style)
        is Formula.Operator -> operator(formula, style)
        is Formula.Fence -> fence(formula, style)
        is Formula.Bracket -> bracket(formula.text, formula.height * style.em, style)
        is Formula.Marked -> marked(formula, style)
        is Grid -> grid(formula, style)
        is Formula.Arrow -> arrow(formula, style)
        is Formula.Space -> Drawing(formula.width * style.em, 0f, 0f)
        is Formula.Frame -> frame(draw(formula.content, style), style)
    }

    // Text and rows

    private fun text(text: String, face: Face, size: Float): Drawing {
        val ink = letters.measure(text, face)
        return Drawing(ink.width * size, ink.above * size, ink.below * size, listOf(Drawing.Text(text, face, size)))
    }

    private fun symbol(symbol: Formula.Symbol, style: Style): Drawing {
        val plain = symbol.plain
        return text(if (plain != null && !letters.canShow(symbol.text)) plain else symbol.text, symbol.face, style.em)
    }

    /** Puts the parts next to each other. The spaces between them are part of the positions. */
    private fun place(parts: List<Formula>, style: Style): List<Pair<Drawing.Part, Kind>> {
        val kinds = kindsOf(parts)
        var before: Kind? = null
        return parts.mapIndexed { i, part ->
            val kind = kinds[i]
            val isSpace = part is Formula.Space
            val space = if (isSpace) 0f else spaceBetween(before, kind, style)
            if (!isSpace) before = kind
            Drawing.Part(space, 0f, draw(part, style)) to kind
        }
    }

    /** Joins parts whose position is the distance to the part before. */
    private fun join(parts: List<Drawing.Part>): Drawing {
        if (parts.isEmpty()) return NOTHING
        var x = 0f
        val placed = parts.map { part ->
            x += part.x
            Drawing.Part(x, part.y, part.drawing).also { x += part.drawing.width }
        }
        // An empty part, such as a space, says nothing about the height.
        val visible = placed.filter { it.drawing.pieces.isNotEmpty() }
        return Drawing(
            width = x,
            above = visible.maxOfOrNull { it.drawing.above - it.y } ?: 0f,
            below = visible.maxOfOrNull { it.drawing.below + it.y } ?: 0f,
            pieces = visible,
        )
    }

    /** A plus or minus is a sign, and not a calculation, when there is nothing in front of it. */
    private fun kindsOf(parts: List<Formula>): List<Kind> {
        val kinds = parts.map { kindOf(it) }.toMutableList()
        var before: Kind? = null
        for (i in kinds.indices) {
            if (parts[i] is Formula.Space) continue
            if (kinds[i] == Kind.BINARY && (before == null || before in BEFORE_A_SIGN)) kinds[i] = Kind.ORDINARY
            val last = before
            before = kinds[i]
            val isCut = last == Kind.BINARY && kinds[i] in AFTER_A_SIGN
            if (isCut) kinds[(i - 1 downTo 0).first { parts[it] !is Formula.Space }] = Kind.ORDINARY
        }
        return kinds
    }

    private fun kindOf(formula: Formula?): Kind = when (formula) {
        is Formula.Symbol -> formula.kind
        is Formula.Operator -> Kind.OPERATOR
        is Formula.Scripts -> kindOf(formula.base)
        is Formula.Stack -> kindOf(formula.base)
        is Formula.Bracket -> formula.kind
        is Formula.Arrow -> Kind.RELATION
        is Formula.Fence, is Formula.Fraction -> Kind.INNER
        else -> Kind.ORDINARY
    }

    private fun spaceBetween(left: Kind?, right: Kind, style: Style): Float {
        if (left == null) return 0f
        val code = SPACING[left.ordinal][right.ordinal]
        // Small text has room only for the spaces around operators.
        if (style.level > 0 && code != 'o') return 0f
        return style.em * when (code) {
            'o', 't' -> 3 / 18f
            'm' -> 4 / 18f
            'r' -> 5 / 18f
            else -> 0f
        }
    }

    // Fractions and roots

    private fun fraction(fraction: Formula.Fraction, style: Style): Drawing {
        val isLarge = fraction.isLarge ?: style.isLarge
        val inner = if (isLarge) style.copy(isLarge = false) else style.smaller
        val top = draw(fraction.top, inner)
        val bottom = draw(fraction.bottom, inner)
        val em = style.em
        val pen = if (fraction.hasLine) style.pen else 0f
        val gap = em * if (isLarge) 0.16f else 0.1f
        val up = maxOf(em * if (isLarge) 0.68f else 0.4f, style.axis + pen / 2 + gap + top.below)
        val down = maxOf(em * if (isLarge) 0.69f else 0.35f, bottom.above + gap + pen / 2 - style.axis)
        val side = em * 0.1f
        val width = maxOf(top.width, bottom.width) + 2 * side
        return Drawing(
            width = width + 2 * side,
            above = up + top.above,
            below = down + bottom.below,
            pieces = listOfNotNull(
                Drawing.Part(side + (width - top.width) / 2, -up, top),
                Drawing.Part(side + (width - bottom.width) / 2, down, bottom),
                line(side, -style.axis, side + width, -style.axis, pen).takeIf { fraction.hasLine },
            ),
        )
    }

    private fun root(root: Formula.Root, style: Style): Drawing {
        val em = style.em
        val pen = style.pen
        val content = draw(root.content, style.copy(isLarge = false))
        val top = maxOf(content.above, em * 0.6f) + em * 0.14f + pen
        val bottom = maxOf(content.below, 0f) + em * 0.04f
        val height = top + bottom
        val tick = minOf(height * 0.5f, em * 0.55f)
        val sign = em * 0.62f
        val degree = root.degree?.let { draw(it, style.copy(level = SCALES.lastIndex, isLarge = false)) }
        val left = maxOf(0f, (degree?.width ?: 0f) - em * 0.22f)
        val width = left + sign + content.width + em * 0.08f
        val degreeUp = tick - bottom + em * 0.12f + (degree?.below ?: 0f)
        return Drawing(
            width = width + em * 0.06f,
            above = maxOf(top, if (degree == null) 0f else degreeUp + degree.above),
            below = bottom,
            pieces = listOfNotNull(
                Drawing.Stroke(
                    listOf(
                        Drawing.Step.Move(left + em * 0.04f, bottom - tick * 0.82f),
                        Drawing.Step.Line(left + em * 0.16f, bottom - tick),
                        Drawing.Step.Line(left + em * 0.34f, bottom - pen / 2),
                        Drawing.Step.Line(left + sign - em * 0.06f, -top + pen / 2),
                        Drawing.Step.Line(width, -top + pen / 2),
                    ),
                    pen,
                ),
                Drawing.Part(left + sign, 0f, content),
                degree?.let { Drawing.Part(left + em * 0.22f - it.width, -degreeUp, it) },
            ),
        )
    }

    // Text above, below and at the side

    private fun scripts(scripts: Formula.Scripts, style: Style): Drawing {
        val base = scripts.base
        if (base is Formula.Operator && base.hasLimits && style.isLarge) {
            return stack(draw(base, style), small(scripts.above, style), small(scripts.below, style), style)
        }
        val em = style.em
        val drawn = draw(base, style)
        val above = small(scripts.above, style)
        val below = small(scripts.below, style)
        val isLetter = base is Formula.Symbol || (base is Formula.Operator && base.isWord)
        val small = style.smaller.em
        var up = maxOf(if (isLetter) 0f else drawn.above - small * 0.45f, em * if (style.isLarge) 0.42f else 0.37f)
        if (above != null) up = maxOf(up, above.below + em * 0.12f)
        var down = maxOf(if (isLetter) 0f else drawn.below + small * 0.05f, em * if (above == null) 0.16f else 0.25f)
        if (below != null) down = maxOf(down, below.above - em * 0.36f)
        if (above != null && below != null) {
            val gap = (up - above.below) - (below.above - down)
            if (gap < em * 0.16f) down += em * 0.16f - gap
        }
        // A slanted letter leans over what is above it, and an integral stands away from what is below it.
        val isSlanted = (base as? Formula.Symbol)?.face.let { it == Face.ITALIC || it == Face.BOLD_ITALIC }
        val isIntegral = base is Formula.Operator && !base.isWord && !base.hasLimits
        val aboveX = drawn.width + em * if (isSlanted) 0.07f else 0.03f
        val belowX = drawn.width + em * if (isIntegral) -0.12f else 0.02f
        return Drawing(
            width = maxOf(drawn.width, (above?.width ?: 0f) + aboveX, (below?.width ?: 0f) + belowX) + em * 0.05f,
            above = maxOf(drawn.above, above?.let { it.above + up } ?: 0f),
            below = maxOf(drawn.below, below?.let { it.below + down } ?: drawn.below),
            pieces = listOfNotNull(
                Drawing.Part(0f, 0f, drawn),
                above?.let { Drawing.Part(aboveX, -up, it) },
                below?.let { Drawing.Part(belowX, down, it) },
            ),
        )
    }

    private fun small(formula: Formula?, style: Style): Drawing? = formula?.let { draw(it, style.smaller) }

    private fun stack(base: Drawing, top: Drawing?, bottom: Drawing?, style: Style): Drawing {
        val gap = style.em * 0.14f
        val width = maxOf(base.width, top?.width ?: 0f, bottom?.width ?: 0f)
        val up = base.above + gap + (top?.below ?: 0f)
        val down = base.below + gap + (bottom?.above ?: 0f)
        return Drawing(
            width = width,
            above = if (top == null) base.above else up + top.above,
            below = if (bottom == null) base.below else down + bottom.below,
            pieces = listOfNotNull(
                Drawing.Part((width - base.width) / 2, 0f, base),
                top?.let { Drawing.Part((width - it.width) / 2, -up, it) },
                bottom?.let { Drawing.Part((width - it.width) / 2, down, it) },
            ),
        )
    }

    private fun operator(operator: Formula.Operator, style: Style): Drawing {
        if (operator.isWord) return text(operator.text, Face.UPRIGHT, style.em)
        val isIntegral = operator.text in "∫∬∭∮∯"
        val wanted = when {
            style.isLarge -> if (isIntegral) 2.1f else 1.4f
            else -> if (isIntegral) 1.35f else 1.05f
        }
        val ink = letters.measure(operator.text, Face.UPRIGHT)
        val size = style.em * wanted / (ink.above + ink.below).coerceAtLeast(0.3f)
        return centred(text(operator.text, Face.UPRIGHT, size), style)
    }

    /** Moves a drawing so that its middle is at the height of the minus sign. */
    private fun centred(drawing: Drawing, style: Style): Drawing {
        val y = (drawing.above - drawing.below) / 2 - style.axis
        return Drawing(drawing.width, drawing.above - y, drawing.below + y, listOf(Drawing.Part(0f, y, drawing)))
    }

    // Brackets

    private fun fence(fence: Formula.Fence, style: Style): Drawing {
        val parts = fence.parts.map { draw(it, style) }
        val reach = parts.maxOf { maxOf(it.above - style.axis, it.below + style.axis) }
        val height = maxOf(reach * 2 * 0.98f, style.em)
        val row = mutableListOf(bracket(fence.left, height, style))
        parts.forEachIndexed { i, part ->
            row += part
            if (i < fence.separators.size) row += bracket(fence.separators[i], height, style)
        }
        row += bracket(fence.right, height, style)
        return join(row.map { Drawing.Part(0f, 0f, it) })
    }

    /** A bracket of about the height of a letter comes from the font. A taller one is drawn, so it does not get thicker. */
    private fun bracket(sign: String, height: Float, style: Style): Drawing {
        val em = style.em
        if (sign == ".") return Drawing(em * 0.1f, 0f, 0f)
        val steps = if (height > em * 1.15f) stepsOf(sign, height, em) else null
        if (steps == null) {
            val plain = SYMBOL_FALLBACKS[sign]?.takeIf { !letters.canShow(sign) }
            return centred(text(plain ?: sign, Face.UPRIGHT, em), style)
        }
        val (width, lines) = steps
        val top = -style.axis - height / 2
        val moved = lines.map { line ->
            line.map { step ->
                when (step) {
                    is Drawing.Step.Move -> step.copy(y = step.y + top)
                    is Drawing.Step.Line -> step.copy(y = step.y + top)
                    is Drawing.Step.Curve -> step.copy(y1 = step.y1 + top, y2 = step.y2 + top, y = step.y + top)
                }
            }
        }
        val pen = em * 0.06f
        return Drawing(width, -top, height + top, moved.map { Drawing.Stroke(it, pen) })
    }

    /** The width of a tall bracket and its lines, from the top at 0 down to [height]. */
    private fun stepsOf(sign: String, height: Float, em: Float): Pair<Float, List<List<Drawing.Step>>>? {
        fun move(x: Float, y: Float) = Drawing.Step.Move(x * em, y)
        fun line(x: Float, y: Float) = Drawing.Step.Line(x * em, y)
        fun curve(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) =
            Drawing.Step.Curve(x1 * em, y1, x2 * em, y2, x * em, y)

        val middle = height / 2
        val bend = minOf(height / 4, em * 0.5f)
        val left: Pair<Float, List<List<Drawing.Step>>> = when (sign) {
            "(", ")" -> 0.42f to listOf(listOf(move(0.34f, 0f), curve(0.04f, height * 0.28f, 0.04f, height * 0.72f, 0.34f, height)))
            "[", "]" -> 0.38f to listOf(listOf(move(0.32f, 0f), line(0.12f, 0f), line(0.12f, height), line(0.32f, height)))
            "⌊", "⌋" -> 0.4f to listOf(listOf(move(0.12f, 0f), line(0.12f, height), line(0.34f, height)))
            "⌈", "⌉" -> 0.4f to listOf(listOf(move(0.34f, 0f), line(0.12f, 0f), line(0.12f, height)))
            "⟨", "⟩" -> 0.42f to listOf(listOf(move(0.34f, 0f), line(0.1f, middle), line(0.34f, height)))
            "{", "}" -> 0.55f to listOf(
                listOf(
                    move(0.48f, 0f),
                    curve(0.28f, 0f, 0.28f, bend * 0.4f, 0.28f, bend),
                    line(0.28f, middle - bend),
                    curve(0.28f, middle - bend * 0.4f, 0.24f, middle, 0.08f, middle),
                    curve(0.24f, middle, 0.28f, middle + bend * 0.4f, 0.28f, middle + bend),
                    line(0.28f, height - bend),
                    curve(0.28f, height - bend * 0.4f, 0.28f, height, 0.48f, height),
                ),
            )
            "|" -> 0.28f to listOf(listOf(move(0.14f, 0f), line(0.14f, height)))
            "‖" -> 0.42f to listOf(listOf(move(0.13f, 0f), line(0.13f, height)), listOf(move(0.29f, 0f), line(0.29f, height)))
            "/" -> 0.55f to listOf(listOf(move(0.5f, 0f), line(0.05f, height)))
            "\\" -> 0.55f to listOf(listOf(move(0.05f, 0f), line(0.5f, height)))
            else -> return null
        }
        val (width, lines) = left
        val isRight = sign in ")]⌋⌉⟩}"
        return width * em to if (isRight) lines.map { line -> line.map { it.mirrored(width * em) } } else lines
    }

    private fun Drawing.Step.mirrored(width: Float): Drawing.Step = when (this) {
        is Drawing.Step.Move -> copy(x = width - x)
        is Drawing.Step.Line -> copy(x = width - x)
        is Drawing.Step.Curve -> copy(x1 = width - x1, x2 = width - x2, x = width - x)
    }

    // Marks, arrows and frames

    private fun marked(marked: Formula.Marked, style: Style): Drawing {
        val content = draw(marked.content, style)
        val em = style.em
        val pen = style.pen
        val lean = if ((marked.content as? Formula.Symbol)?.face == Face.ITALIC) em * 0.06f else 0f
        val middle = content.width / 2 + lean
        val top = -maxOf(content.above, em * 0.45f) - em * 0.12f
        val short = minOf(em * 0.42f, maxOf(content.width, em * 0.3f))
        val below = maxOf(content.below, 0f) + em * 0.12f
        fun wide(isWide: Boolean) = if (isWide) maxOf(content.width, short) else short
        val (height, lines) = when (val mark = marked.mark) {
            Mark.HAT, Mark.WIDE_HAT -> {
                val half = wide(mark == Mark.WIDE_HAT) / 2
                val rise = em * 0.17f
                rise to listOf(
                    listOf(
                        Drawing.Step.Move(middle - half, top), Drawing.Step.Line(middle, top - rise),
                        Drawing.Step.Line(middle + half, top),
                    ),
                )
            }
            Mark.TILDE, Mark.WIDE_TILDE -> {
                val half = wide(mark == Mark.WIDE_TILDE) / 2
                val rise = em * 0.2f
                rise * 0.7f to listOf(
                    listOf(
                        Drawing.Step.Move(middle - half, top),
                        Drawing.Step.Curve(middle - half * 0.3f, top - rise, middle + half * 0.3f, top + rise * 0.5f, middle + half, top - rise * 0.6f),
                    ),
                )
            }
            Mark.BAR, Mark.OVERLINE -> {
                val half = if (mark == Mark.BAR) short / 2 else content.width / 2
                val centre = if (mark == Mark.BAR) middle else content.width / 2
                0f to listOf(listOf(Drawing.Step.Move(centre - half, top), Drawing.Step.Line(centre + half, top)))
            }
            Mark.UNDERLINE -> 0f to listOf(listOf(Drawing.Step.Move(0f, below), Drawing.Step.Line(content.width, below)))
            Mark.VECTOR, Mark.WIDE_ARROW -> {
                val half = wide(mark == Mark.WIDE_ARROW) / 2
                val centre = if (mark == Mark.VECTOR) middle else content.width / 2
                val head = em * 0.1f
                head to arrowSteps(centre - half, centre + half, top - head * 0.6f, head, pointsLeft = false)
            }
            // A line without length, drawn with a round pen, is a dot.
            Mark.DOT -> 0f to listOf(dot(middle, top))
            Mark.TWO_DOTS -> 0f to listOf(dot(middle - em * 0.12f, top), dot(middle + em * 0.12f, top))
            Mark.OVERBRACE -> em * 0.3f to listOf(brace(content.width, top, -em * 0.3f))
            Mark.UNDERBRACE -> 0f to listOf(brace(content.width, below, em * 0.3f))
            Mark.CANCEL -> 0f to listOf(
                listOf(Drawing.Step.Move(0f, content.below + em * 0.05f), Drawing.Step.Line(content.width, -content.above - em * 0.05f)),
            )
        }
        val isBelow = marked.mark == Mark.UNDERLINE || marked.mark == Mark.UNDERBRACE
        val isAcross = marked.mark == Mark.CANCEL
        val thickness = if (marked.mark == Mark.DOT || marked.mark == Mark.TWO_DOTS) em * 0.11f else pen
        return Drawing(
            width = content.width,
            above = if (isBelow || isAcross) content.above else -top + height + thickness / 2,
            below = when {
                marked.mark == Mark.UNDERBRACE -> below + em * 0.3f
                isBelow -> below + thickness / 2
                else -> content.below
            },
            pieces = listOf(Drawing.Part(0f, 0f, content)) + lines.map { Drawing.Stroke(it, thickness) },
        )
    }

    private fun dot(x: Float, y: Float) = listOf(Drawing.Step.Move(x, y), Drawing.Step.Line(x + 0.01f, y))

    /** A lying bracket whose tip points away from the content, [tip] from its ends. */
    private fun brace(width: Float, y: Float, tip: Float): List<Drawing.Step> {
        val half = tip / 2
        val bend = minOf(width / 4, kotlin.math.abs(tip))
        val middle = width / 2
        return listOf(
            Drawing.Step.Move(0f, y),
            Drawing.Step.Curve(0f, y + half, bend * 0.4f, y + half, bend, y + half),
            Drawing.Step.Line(middle - bend, y + half),
            Drawing.Step.Curve(middle - bend * 0.4f, y + half, middle, y + half, middle, y + tip),
            Drawing.Step.Curve(middle, y + half, middle + bend * 0.4f, y + half, middle + bend, y + half),
            Drawing.Step.Line(width - bend, y + half),
            Drawing.Step.Curve(width - bend * 0.4f, y + half, width, y + half, width, y),
        )
    }

    private fun arrowSteps(from: Float, to: Float, y: Float, head: Float, pointsLeft: Boolean): List<List<Drawing.Step>> {
        val tip = if (pointsLeft) from else to
        val back = if (pointsLeft) from + head * 1.2f else to - head * 1.2f
        return listOf(
            listOf(Drawing.Step.Move(from, y), Drawing.Step.Line(to, y)),
            listOf(Drawing.Step.Move(back, y - head), Drawing.Step.Line(tip, y), Drawing.Step.Line(back, y + head)),
        )
    }

    private fun arrow(arrow: Formula.Arrow, style: Style): Drawing {
        val em = style.em
        // Drawn only once. Twice would double the work with every arrow inside another one.
        val above = small(arrow.above, style)
        val below = small(arrow.below, style)
        val text = maxOf(above?.width ?: 0f, below?.width ?: 0f)
        val width = maxOf(em * 1.6f, text + em * 0.7f)
        val head = em * 0.13f
        val lines = arrowSteps(em * 0.05f, width - em * 0.05f, -style.axis, head, arrow.pointsLeft)
        val line = Drawing(width, style.axis + head, head - style.axis, lines.map { Drawing.Stroke(it, style.pen) })
        return stack(line, above, below, style)
    }

    private fun frame(content: Drawing, style: Style): Drawing {
        val room = style.em * 0.3f
        val width = content.width + 2 * room
        val top = -content.above - room
        val bottom = content.below + room
        val lines = listOf(
            Drawing.Step.Move(0f, top), Drawing.Step.Line(width, top), Drawing.Step.Line(width, bottom),
            Drawing.Step.Line(0f, bottom), Drawing.Step.Line(0f, top),
        )
        return Drawing(width, -top, bottom, listOf(Drawing.Part(room, 0f, content), Drawing.Stroke(lines, style.pen)))
    }

    // Matrices and aligned rows

    private fun grid(grid: Grid, style: Style): Drawing {
        val inner = when (grid.look) {
            Grid.Look.SMALL -> style.smaller
            Grid.Look.NORMAL -> style.copy(isLarge = false)
            Grid.Look.LARGE -> style.copy(isLarge = true)
        }
        val em = inner.em
        val cells = grid.rows.map { row -> row.map { draw(it, inner) } }
        val widths = grid.sides.indices.map { column -> cells.maxOf { it[column].width } }
        val rowGap = em * if (grid.look == Grid.Look.LARGE) 0.55f else 0.4f
        // Rows of low letters still get the height of a normal line.
        val above = cells.map { row -> maxOf(em * 0.68f, row.maxOf { it.above }) }
        val below = cells.map { row -> maxOf(em * 0.18f, row.maxOf { it.below }) }
        val height = above.sum() + below.sum() + rowGap * (cells.size - 1)
        val top = -style.axis - height / 2
        val pieces = mutableListOf<Drawing.Piece>()
        var y = top
        cells.forEachIndexed { i, row ->
            y += above[i]
            var x = 0f
            row.forEachIndexed { column, cell ->
                val room = widths[column] - cell.width
                val indent = when (grid.sides[column]) {
                    Grid.Side.START -> 0f
                    Grid.Side.CENTER -> room / 2
                    Grid.Side.END -> room
                }
                pieces += Drawing.Part(x + indent, y, cell)
                x += widths[column] + (grid.gaps.getOrNull(column) ?: 0f) * em
            }
            y += below[i] + rowGap
        }
        return Drawing(widths.sum() + grid.gaps.sum() * em, -top, height + top, pieces)
    }

    private fun line(x1: Float, y1: Float, x2: Float, y2: Float, thickness: Float) =
        Drawing.Stroke(listOf(Drawing.Step.Move(x1, y1), Drawing.Step.Line(x2, y2)), thickness)

    private companion object {
        val NOTHING = Drawing(0f, 0f, 0f)
        val SCALES = listOf(1f, 0.72f, 0.58f)

        /** A formula up to this width stays in one line. */
        const val SHORT = 7f
        val BEFORE_A_SIGN = setOf(Kind.BINARY, Kind.OPERATOR, Kind.RELATION, Kind.OPEN, Kind.COMMA)
        val AFTER_A_SIGN = setOf(Kind.RELATION, Kind.CLOSE, Kind.COMMA)
        val SYMBOL_FALLBACKS = mapOf("⟨" to "〈", "⟩" to "〉")

        /**
         * The space between two neighbours, one line for each kind on the left and one letter for each on the right,
         * both in the order of [Kind]. `o` and `t` are thin, `m` is medium and `r` is for relations.
         */
        val SPACING = listOf("-omr---t", "oo-r---t", "mm--m--m", "rr--r--r", "--------", "-omr---t", "tt-ttttt", "tomrt-tt")
    }
}
