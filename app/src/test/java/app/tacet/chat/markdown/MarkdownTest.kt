package app.tacet.chat.markdown

import app.tacet.chat.assertQuick
import app.tacet.chat.markdown.Block.Side
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {

    @Test
    fun `finds bold, italic, struck and code text`() {
        assertEquals("a {b:bold} c", spans("a **bold** c"))
        assertEquals("{b:bold} {i:it} {i:it} {s:gone}", spans("__bold__ *it* _it_ ~~gone~~"))
        assertEquals("{bi:both}", spans("***both***"))
        assertEquals("{b:a }{bi:b}{b: c}", spans("**a *b* c**"))
        assertEquals("{c:x = **1**}", spans("`x = **1**`"))
        assertEquals("{c:a`b}", spans("`` a`b ``"))
        assertEquals("{b:Note:} {bc:run}", spans("**Note:** **`run`**"))
    }

    @Test
    fun `leaves other uses of the same characters alone`() {
        for (text in listOf("2 * 3 * 4", "snake_case_name", "a ** b", "**open", "5~6 ~7~", "`open", "[1] [x]", "a & b < c")) {
            assertEquals(text, spans(text))
        }
        assertEquals("*not italic* `c` \\d", spans("\\*not italic\\* \\`c\\` \\d"))
        assertEquals("a < b\nc", spans("a &lt; b<br>c"))
    }

    @Test
    fun `finds links and keeps the sentence around them`() {
        assertEquals("see {<https://a.org/x_(y)>:the {docs}}.", spans("see [the {docs}](https://a.org/x_(y) \"T\")."))
        assertEquals("({<https://a.org/b>:https://a.org/b}).", spans("(https://a.org/b)."))
        assertEquals("{b<https://a.org/>:https://a.org/}", spans("**https://a.org/**"))
        assertEquals("{<https://a.org/>:https://a.org}", spans("<https://a.org>"))
        assertEquals("{<https://a.org/>:x }{b<https://a.org/>:y}", spans("[x **y**](https://a.org)"))
    }

    @Test
    fun `makes only web addresses into links`() {
        for (text in listOf("[a](javascript:alert)", "[a](intent://x)", "[a](file:///data)", "[a](#top)", "[a](tel:1)")) {
            assertEquals(text, spans(text))
        }
    }

    @Test
    fun `shows deceptive addresses as they are`() {
        // The first "a" is Cyrillic, and the second address hides a character that reverses the text.
        assertEquals("https://xn--pple-43d.com/", parseSpans("[apple](https://\u0430pple.com)").single().link)
        assertEquals("https://a.org/%E2%80%AEgpj", parseSpans("[x](https://a.org/\u202Egpj)").single().link)
    }

    @Test
    fun `turns an image into text with a link`() {
        val image = parseSpans("![a cat](https://a.org/c.png?q=secret)").single()
        assertEquals(Span("a cat", isImage = true, link = "https://a.org/c.png?q=secret"), image)
        assertEquals("https://b.org/", parseSpans("[![cat](https://a.org/c.png)](https://b.org)").single().link)
    }

    @Test
    fun `finds headings, rules and paragraphs`() {
        assertEquals("H2(Title) P(one\ntwo) RULE P(#tag) H1(C#)", blocks("## Title ##\none\ntwo\n\n---\n#tag\n# C#"))
    }

    @Test
    fun `keeps code exactly as it is`() {
        assertEquals("CODE[kotlin](  if (a) {\n\n**b**)", blocks("```kotlin\n  if (a) {\n\n**b**\n```"))
        assertEquals("P(a) CODE[](# b\n```\nc)", blocks("a\n````\n# b\n```\nc\n````"))
        assertEquals("CODE[py](still arriving)", blocks("```py\nstill arriving"))
    }

    @Test
    fun `finds lists inside lists`() {
        assertEquals("UL(P(a) UL(P(b)) | P(c))", blocks("- a\n  - b\n- c"))
        assertEquals("OL1(P(a) UL(P(b) | P(c)) | P(d))", blocks("1. a\n  - b\n  - c\n2. d"))
        assertEquals("OL1(P(a) UL(P(b)) | P(c))", blocks("1. a\n\n    * b\n\n2. c"))
        assertEquals("P(Steps:) OL1(P(a\nmore) | P(b))", blocks("Steps:\n1. a\nmore\n2. b"))
        assertEquals("OL1(P(a)) UL(P(b)) OL2(P(c))", blocks("1. a\n- b\n2. c"))
        assertEquals("UL([ ]P(todo) | [x]P(done))", blocks("- [ ] todo\n- [x] done"))
        assertEquals("P(It was\n2026. A good year)", blocks("It was\n2026. A good year"))
    }

    @Test
    fun `keeps code and text inside a list item`() {
        assertEquals("OL1(P(a) CODE[sh](ls) P(then) | P(b))", blocks("1. a\n   ```sh\n   ls\n   ```\n   then\n2. b"))
        assertEquals("OL1(P(a) CODE[](x\n  y) | P(b))", blocks("1. a\n   ```\nx\n     y\n   ```\n2. b"))
        assertEquals("UL(P(a)) P(after)", blocks("- a\n\nafter"))
    }

    @Test
    fun `finds formulas inside a sentence`() {
        assertEquals("so {f:\$x^2$} and {f:\\(a_1 * b_1\\)}.", spans("so \$x^2$ and \\(a_1 * b_1\\)."))
        assertEquals("{f:$$\\frac{1}{2}$$}, {f:\$n$}-th", spans("$$\\frac{1}{2}$$, \$n$-th"))
        assertEquals("{f:\\[ [a](b) \\]} {c:\$x$}", spans("\\[ [a](b) \\] `\$x\$`"))
        assertEquals("{f:$\\text{5\\$ or 6}$}", spans("$\\text{5\\$ or 6}$"))
    }

    @Test
    fun `does not take prices and names for formulas`() {
        for (text in listOf(
            "$5 and $10", "$5-$10", "US$5, A$6", "$5 or 10$", "from $5 to 10$ each", "\$HOME/\$USER", "a $ b $ c", "$", "$$", "$$$$",
            "$\$x", "costs $3.50.", "$1,000 a year, not 900$ a year",
        )) assertEquals(text, spans(text))
        assertEquals("$5$ (open", spans("\\$5\\$ \\(open"))
    }

    @Test
    fun `finds formulas with lines of their own`() {
        assertEquals("P(so) F(x = 1) P(then)", blocks("so\n$$\nx = 1\n$$\nthen"))
        assertEquals("F(a\n- b) F(c)", blocks("\\[\na\n- b\n\\]\n\n$\$c$$."))
        assertEquals("F(\\begin{align*}\na &= b\n\\end{align*})", blocks("\\begin{align*}\na &= b\n\\end{align*}"))
        assertEquals("OL1(P(a) F(b\n- c) P(d) | P(e))", blocks("1. a\n   $$\n   b\n   - c\n   $$\n   d\n2. e"))
        // While a reply arrives, the end is missing.
        assertEquals("P(so) F(x =)", blocks("so\n\\[ x ="))
        assertEquals("F(\\frac{1}{)", blocks("$$ \\frac{1}{"))
        assertEquals("P($$ are signs\nfor money)", blocks("$$ are signs\nfor money"))
        assertEquals("P({f:$\$x$$} is it)", blocks("$\$x$$ is it"))
    }

    @Test
    fun `keeps a formula inside its table cell`() {
        val table = parseMarkdown("| A | B |\n|---|---|\n| \$P(a|b)$ | \$5 |").single() as Block.Table
        assertEquals(listOf(Span("\$P(a|b)$", isFormula = true)), table.rows[1][0])
        assertEquals(listOf(Span("$5")), table.rows[1][1])
    }

    @Test
    fun `finds quotes`() {
        assertEquals("Q(P(a\nb\nc) UL(P(d))) P(e)", blocks("> a\n> b\nc\n>\n> - d\n\ne"))
    }

    @Test
    fun `finds tables`() {
        val table = parseMarkdown("Text\n| A | B |\n|:--|--:|\n| **1** | x \\| y |\n| 2 |\n\nafter")
        assertEquals(3, table.size)
        val expected = Block.Table(
            listOf(Side.START, Side.END),
            listOf(
                listOf(listOf(Span("A")), listOf(Span("B"))),
                listOf(listOf(Span("1", isBold = true)), listOf(Span("x | y"))),
                listOf(listOf(Span("2")), emptyList()),
            ),
        )
        assertEquals(expected, table[1])
        assertEquals("P(a | b\nc | d)", blocks("a | b\nc | d"))
    }

    @Test
    fun `stays fast and does not crash on hostile text`() {
        val parts = listOf(
            "*", "_", "**a ", "*a_ ", "`", "`a``", "[", "]", "[a](", "![a](", "[a](https://a.org/", "<http", "~~", "&",
            ">", "> ", "- ", "1. ", "  - a\n", "|", "|a\n|-\n", "```\n", "#", "\\", "https://a.org/(", "- - a ",
            "$", "$$", "$ ", "\$a", "$$\n", "$$ a\n", "$$\n\n", "\\(", "\\[", "\\[\n", "\\[\n\n", "\\[ a\n", "|\\(", "\\begin{align}\n",
        )
        for (part in parts) {
            val text = part.repeat(100_000 / part.length)
            assertQuick(2_000, part) { parseMarkdown(text) }
        }
    }

    @Test
    fun `reads every beginning of a reply and random text`() {
        val reply = "# T\n\n1. **a** `b`\n   ```kt\n   x\n   ```\n\n> q [l](https://a.org)\n\n|a|b|\n|-|-|\n|1|2|\n\n- [x] ~~z~~\n\n\$a^2$ b\n$$\nx\n$$\n"
        for (end in 0..reply.length) parseMarkdown(reply.take(end))
        val random = Random(1)
        val alphabet = "ab \n\t*_`~[]()!<>&#|-+1.:\\h$\"\u202E\uD83D"
        repeat(20_000) {
            parseMarkdown(buildString { repeat(random.nextInt(40)) { append(alphabet.random(random)) } })
        }
    }

    // A short notation, so that the expected results above stay readable.

    private fun spans(text: String) = show(parseSpans(text))

    private fun show(spans: List<Span>) = spans.joinToString("") { span ->
        val look = listOfNotNull(
            "b".takeIf { span.isBold }, "i".takeIf { span.isItalic }, "s".takeIf { span.isStruck },
            "c".takeIf { span.isCode }, "f".takeIf { span.isFormula }, span.link?.let { "<$it>" },
        ).joinToString("")
        if (look.isEmpty()) span.text else "{$look:${span.text}}"
    }

    private fun blocks(text: String) = showBlocks(parseMarkdown(text))

    private fun showBlocks(blocks: List<Block>): String = blocks.joinToString(" ") { block ->
        when (block) {
            is Block.Heading -> "H${block.level}(${show(block.text)})"
            is Block.Paragraph -> "P(${show(block.text)})"
            is Block.Code -> "CODE[${block.language}](${block.text})"
            is Block.Formula -> "F(${block.tex})"
            is Block.Quote -> "Q(${showBlocks(block.blocks)})"
            is Block.Items -> (block.start?.let { "OL$it" } ?: "UL") + block.items.joinToString(" | ", "(", ")") {
                val box = when (it.isDone) {
                    null -> ""
                    true -> "[x]"
                    false -> "[ ]"
                }
                box + showBlocks(it.blocks)
            }
            is Block.Table -> "TABLE"
            Block.Rule -> "RULE"
        }
    }
}
