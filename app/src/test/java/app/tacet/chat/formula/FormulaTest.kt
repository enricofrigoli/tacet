package app.tacet.chat.formula

import app.tacet.chat.assertQuick
import app.tacet.chat.formula.Formula.Face
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormulaTest {

    // Reading

    @Test
    fun `reads fractions, roots and small text`() {
        assertEquals("frac(a+b, 2)", read("\\frac{a + b}{2}"))
        assertEquals("frac(1, 2)x", read("\\frac12x"))
        assertEquals("root(x^2)root[3](y)", read("\\sqrt{x^2}\\sqrt[3]{y}"))
        assertEquals("x_i^2", read("x_i^2"))
        assertEquals("x_i^2", read("x^2_i"))
        assertEquals("e^(−x)f^′", read("e^{-x} f'"))
        assertEquals("frac(a, b)", read("{a \\over b}"))
        assertEquals("12.5a", read("12.5a"))
    }

    @Test
    fun `reads signs, words and alphabets`() {
        assertEquals("α≤β∈ℝ", read("\\alpha \\leq \\beta \\in \\mathbb{R}"))
        assertEquals("∑_(i=1)^ni", read("\\sum_{i=1}^{n} i"))
        assertEquals("lim_(x→0)sinx", read("\\lim_{x \\to 0} \\sin x"))
        assertEquals("x if y^2", read("x \\text{ if \$y^2\$}"))
        assertEquals("a≠b∉c", read("a \\not= b \\not\\in c"))
        assertEquals("H_2O", read("\\ce{H2O}"))
        assertEquals("\\unknowna", read("\\unknown{a}"))
        val bold = parseFormula("\\mathbf{v}") as Formula.Symbol
        assertEquals(Face.BOLD, bold.face)
    }

    @Test
    fun `reads brackets and matrices`() {
        assertEquals("fence((: frac(a, b) :))", read("\\left( \\frac{a}{b} \\right)"))
        assertEquals("fence({: x | x>0 :})", read("\\left\\{ x \\middle| x > 0 \\right\\}"))
        assertEquals("fence([: grid(1, 2; 3, 4) :])", read("\\begin{bmatrix} 1 & 2 \\\\ 3 & 4 \\end{bmatrix}"))
        assertEquals("fence({: grid(0, x<0; 1, ) :.)", read("\\begin{cases} 0 & x < 0 \\\\[4pt] 1 \\end{cases}"))
        assertEquals("grid(a, =b; , =c)", read("\\begin{align*} a &= b \\\\ &= c \\\\ \\end{align*}"))
        assertEquals("grid(a, =b; c, =d)", read("a &= b \\\\ c &= d"))
    }

    @Test
    fun `accepts every beginning of a formula`() {
        for (tex in SAMPLES) for (end in 0..tex.length) check(tex.take(end))
    }

    @Test
    fun `survives random and hostile text`() {
        val random = Random(1)
        val words = listOf(
            "\\frac", "\\sqrt", "[", "]", "{", "}", "^", "_", "'", "a", "12", " ", "&", "\\\\", "\\left", "\\right", "\\middle",
            "(", ")", "|", ".", "\\begin{matrix}", "\\begin{array}{lcr}", "\\end{matrix}", "\\over", "\\text{", "$", "\\sum", "\\limits",
            "\\not", "\\hat", "\\underbrace", "\\ce{", "\\big", "\\substack{", "\\", "\\mathbb", "+", "=", "\\xrightarrow", "\\boxed", "\uD83D",
        )
        repeat(20_000) { check(buildString { repeat(random.nextInt(25)) { append(words.random(random)) } }) }
        // A formula in a reply is never longer than this.
        for (word in words + listOf("x^1", "{a\\over", "\\sqrt[", "\\text{$", "a_b", "\\left(", "\\frac{", "\\hat{")) {
            assertQuick(1_000, word) { check(word.repeat(5_000 / word.length)) }
        }
    }

    // Placing

    @Test
    fun `puts the parts where they belong`() {
        val fraction = layout.layOut(parseFormula("\\frac{a}{b}"), isLarge = true)
        val (top, bottom) = texts(fraction)
        assertTrue(top.y < 0 && bottom.y > 0)
        assertEquals(top.x, bottom.x, 0.001f)

        val (base, below, above) = texts(layout.layOut(parseFormula("x_1^2"), isLarge = false)).sortedByDescending { it.size }
            .let { listOf(it[0]) + it.drop(1).sortedByDescending { small -> small.y } }
        assertEquals(0f, base.y, 0.001f)
        assertTrue(below.y > 0 && above.y < 0 && below.x > base.x)
        assertTrue(above.size < base.size)
    }

    @Test
    fun `puts limits above and below only when there is room`() {
        val alone = layout.layOut(parseFormula("\\sum_{i}^{n}"), isLarge = true)
        val inText = layout.layOut(parseFormula("\\sum_{i}^{n}"), isLarge = false)
        assertTrue(alone.height > inText.height)
        assertTrue(alone.width < inText.width)
    }

    @Test
    fun `gives signs the space they need`() {
        assertTrue(width("a=b") > width("ab") + width("="))
        // A minus sign without a number before it belongs to the number behind it.
        assertEquals(width("−") + width("a"), width("-a"), 0.001f)
        assertTrue(width("b-a") > width("b") + width("-a"))
        assertEquals(1f, width("a\\quad b") - width("ab"), 0.001f)
    }

    @Test
    fun `makes brackets as tall as their content`() {
        val content = layout.layOut(parseFormula("\\frac{\\frac{a}{b}}{\\frac{c}{d}}"), isLarge = true)
        val fence = layout.layOut(parseFormula("\\left(\\frac{\\frac{a}{b}}{\\frac{c}{d}}\\right)"), isLarge = true)
        assertTrue(fence.width > content.width)
        assertEquals(content.height, fence.height, 0.3f)
    }

    @Test
    fun `lines up the columns of aligned rows`() {
        val drawing = layout.layOut(parseFormula("\\begin{aligned} abc &= d \\\\ e &= fgh \\end{aligned}"), isLarge = true)
        val signs = texts(drawing).filter { it.text == "=" }
        assertEquals(signs[0].x, signs[1].x, 0.001f)
        assertTrue(signs[0].y < signs[1].y)
    }

    @Test
    fun `cuts a long formula in a sentence after its signs`() {
        val tex = "a + b + c + d + e = f + g + h"
        val parts = parseFormulaParts(tex)
        assertEquals(tex, parts.joinToString("") { it.second })
        val pieces = layout.layOutInText(parts.map { it.first })
        assertEquals(listOf(2, 2, 2, 2, 2, 2, 2, 1), pieces.map { it.second })
        val whole = layout.layOut(parseFormula(tex), isLarge = false)
        assertEquals(whole.width.toDouble(), pieces.sumOf { it.first.width.toDouble() }, 0.001)
        assertEquals(1, layout.layOutInText(parseFormulaParts("a+b").map { it.first }).size)
    }

    @Test
    fun `replaces a sign that the phone does not have`() {
        val poor = FormulaLayout(object : Letters by fonts {
            override fun canShow(text: String) = text.all { it.code < 0x2200 }
        })
        assertEquals("≤", texts(FormulaLayout(fonts).layOut(parseFormula("\\le"), false)).single().text)
        assertEquals("R", texts(FormulaLayout(object : Letters by fonts {
            override fun canShow(text: String) = text.all { it.code < 128 }
        }).layOut(parseFormula("\\mathbb{R}"), false)).single().text)
        assertEquals("→", texts(poor.layOut(parseFormula("\\longrightarrow"), false)).single().text)
    }

    /** Reads and places the text. Everything must have a size that can be drawn. */
    private fun check(tex: String) {
        val formula = parseFormula(tex)
        val drawings = listOf(layout.layOut(formula, isLarge = true), layout.layOut(formula, isLarge = false)) +
            layout.layOutInText(parseFormulaParts(tex).map { it.first }).map { it.first }
        for (drawing in drawings) {
            assertTrue(tex, drawing.width.isFinite() && drawing.above.isFinite() && drawing.below.isFinite())
        }
        assertEquals(tex, parseFormulaParts(tex).joinToString("") { it.second }.trimEnd(), tex.trimEnd().takeIf { parseFormulaParts(tex).isNotEmpty() }.orEmpty())
    }

    /** Every letter is half as wide as the font size and stands on the line. */
    private val fonts = object : Letters {
        override fun measure(text: String, face: Face) = Ink(text.length * 0.5f, if (text == "−") 0.3f else 0.7f, if (text == "−") -0.25f else 0f)
        override fun canShow(text: String) = true
    }
    private val layout = FormulaLayout(fonts)

    private fun width(tex: String) = layout.layOut(parseFormula(tex), isLarge = false).width

    private fun texts(drawing: Drawing, x: Float = 0f, y: Float = 0f): List<Drawing.Text> = drawing.pieces.flatMap {
        when (it) {
            is Drawing.Part -> texts(it.drawing, x + it.x, y + it.y)
            is Drawing.Text -> listOf(Drawing.Text(it.text, it.face, it.size, x + it.x, y + it.y))
            is Drawing.Stroke -> emptyList()
        }
    }

    // A short notation, so that the expected results above stay readable.

    private fun read(tex: String) = show(parseFormula(tex))

    private fun show(formula: Formula?): String = when (formula) {
        null -> ""
        is Formula.Symbol -> formula.text
        is Formula.Row -> formula.parts.joinToString("") { show(it) }
        is Formula.Fraction -> "frac(${show(formula.top)}, ${show(formula.bottom)})"
        is Formula.Root -> "root${formula.degree?.let { "[${show(it)}]" }.orEmpty()}(${show(formula.content)})"
        is Formula.Scripts -> show(formula.base) + small("_", formula.below) + small("^", formula.above)
        is Formula.Stack -> "stack(${show(formula.above)}, ${show(formula.base)}, ${show(formula.below)})"
        is Formula.Operator -> formula.text
        is Formula.Fence ->
            formula.parts.mapIndexed { i, part -> show(part) + formula.separators.getOrNull(i)?.let { " $it " }.orEmpty() }
                .joinToString("", "fence(${formula.left}: ", " :${formula.right})")
        is Formula.Bracket -> formula.text
        is Formula.Marked -> "${formula.mark}(${show(formula.content)})"
        is Formula.Grid -> formula.rows.joinToString("; ", "grid(", ")") { row -> row.joinToString(", ") { show(it) } }
        is Formula.Arrow -> "arrow(${show(formula.above)})"
        is Formula.Space -> ""
        is Formula.Frame -> "frame(${show(formula.content)})"
    }

    private fun small(mark: String, formula: Formula?): String {
        val text = show(formula ?: return "")
        return if (text.length == 1) mark + text else "$mark($text)"
    }

    private companion object {
        val SAMPLES = listOf(
            "x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}",
            "\\int_{-\\infty}^{\\infty} e^{-x^2} \\, dx = \\sqrt{\\pi}",
            "\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix}^{-1} \\underbrace{x + y}_{\\text{sum of \$a$}}",
            "\\left\\{ x \\in \\mathbb{R} \\middle| \\hat{x} > 0 \\right\\} \\xrightarrow[n]{k} \\boxed{\\ce{SO4^2-}}",
        )
    }
}
