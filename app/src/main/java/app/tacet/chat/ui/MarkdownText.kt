package app.tacet.chat.ui

import android.content.ClipData
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.markdown.Block
import app.tacet.chat.markdown.Item
import app.tacet.chat.markdown.Span
import app.tacet.chat.markdown.parseMarkdown
import kotlinx.coroutines.launch

/**
 * Shows a reply with its formatting.
 *
 * Nothing in it can reach the internet by itself. An image is only described, and a link shows its full
 * address first, because an address can carry text from the chat to someone else's server.
 */
@Composable
fun MarkdownText(text: String) {
    val blocks = remember(text) { parseMarkdown(text) }
    var address by remember { mutableStateOf<String?>(null) }
    SelectionContainer {
        Blocks(blocks, onLink = { address = it })
    }
    address?.let { LinkDialog(it, onDismiss = { address = null }) }
}

/** The same for a PDF. */
@Composable
fun PrintedMarkdown(blocks: List<Block>) = Blocks(blocks, onLink = {})

@Composable
fun LinkDialog(address: String, onDismiss: () -> Unit) {
    val browser = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.link_title, Uri.parse(address).host.orEmpty())) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.link_note))
                SelectionContainer(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    Text(address, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    try {
                        browser.openUri(address)
                    } catch (_: IllegalArgumentException) {
                        // There is no browser on this phone.
                    }
                },
            ) { Text(stringResource(R.string.link_open)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Blocks(blocks: List<Block>, onLink: (String) -> Unit, spacing: Dp = 12.dp) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) {
        for (block in blocks) OneBlock(block, onLink)
    }
}

@Composable
private fun OneBlock(block: Block, onLink: (String) -> Unit) {
    when (block) {
        is Block.Paragraph -> RichText(block.text, onLink)
        is Block.Heading -> RichText(
            block.text,
            onLink,
            // Its text must not begin on the next page.
            Modifier.padding(top = 4.dp).keptWhole(below = with(LocalDensity.current) { 48.dp.roundToPx() }).semantics { heading() },
            when (block.level) {
                1 -> MaterialTheme.typography.headlineSmall
                2 -> MaterialTheme.typography.titleLarge
                else -> MaterialTheme.typography.titleMedium
            },
        )
        is Block.Code -> Code(block)
        is Block.Formula -> OwnFormula(block.tex)
        is Block.Quote -> Quote(block, onLink)
        is Block.Items -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            block.items.forEachIndexed { i, item -> ListItem(item, block.start?.plus(i), onLink) }
        }
        is Block.Table -> Table(block, onLink)
        Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
    }
}

@Composable
private fun ListItem(item: Item, number: Int?, onLink: (String) -> Unit) {
    val marker = when (item.isDone) {
        true -> "☑"
        false -> "☐"
        null -> if (number == null) "•" else "$number."
    }
    Row {
        Text(
            marker,
            Modifier.widthIn(min = 24.dp).padding(end = 6.dp),
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        Blocks(item.blocks, onLink, spacing = 6.dp)
    }
}

@Composable
private fun Quote(quote: Block.Quote, onLink: (String) -> Unit) {
    val bar = MaterialTheme.colorScheme.primary
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
        Column(
            Modifier
                .drawBehind { drawRoundRect(bar, size = Size(4.dp.toPx(), size.height), cornerRadius = CornerRadius(2.dp.toPx())) }
                .padding(start = 14.dp),
        ) {
            Blocks(quote.blocks, onLink)
        }
    }
}

@Composable
private fun PrintedCode(code: Block.Code) {
    val lines = rememberPaperLines()
    Text(
        code.text,
        Modifier
            .fillMaxWidth()
            .background(LocalChatColors.current.code, RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .then(lines?.modifier ?: Modifier),
        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        onTextLayout = { lines?.onLayout(it) },
    )
}

@Composable
private fun Code(code: Block.Code) {
    if (LocalPaper.current != null) return PrintedCode(code)
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Surface(color = LocalChatColors.current.code, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth()) {
            DisableSelection {
                Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        code.language,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconButton(
                        onClick = {
                            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, code.text))) }
                        },
                        shapes = IconButtonDefaults.shapes(),
                    ) { Icon(painterResource(R.drawable.ic_copy), stringResource(R.string.code_copy), Modifier.size(18.dp)) }
                }
            }
            Text(
                code.text,
                Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                softWrap = false,
            )
        }
    }
}

/** A formula in the middle. It is part of a text, so that it can be selected and copied. A wide one scrolls sideways. */
@Composable
private fun OwnFormula(tex: String) {
    if (tex.isEmpty()) return
    val middle = middleOf(LocalTextStyle.current)
    val drawing = remember(tex) { drawingAlone(tex) }
    val text = remember(tex) { buildAnnotatedString { appendInlineContent(FORMULA, "$$ ${tex.oneLine()} $$") } }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text,
            Modifier.keptWhole().scrolledOrShrunk().padding(vertical = 4.dp),
            softWrap = false,
            inlineContent = mapOf(FORMULA to inText(drawing, middle)),
            style = LocalTextStyle.current.growing(),
        )
    }
}

@Composable
private fun Modifier.scrolledOrShrunk() =
    if (LocalPaper.current == null) horizontalScroll(rememberScrollState()) else shrunkToFit()

private const val FORMULA = "formula"

/** The text behind a drawing is what gets copied. A line break in it would cut the drawing into pieces. */
private fun String.oneLine() = replace('\n', ' ')

/** The height of the middle of a line above its base line, as a multiple of the font size. */
@Composable
private fun middleOf(style: TextStyle): Float {
    val typeface = LocalFontFamilyResolver.current
        .resolve(style.fontFamily, style.fontWeight ?: FontWeight.Normal, style.fontStyle ?: FontStyle.Normal).value
    return remember(typeface) {
        val metrics = Paint().apply {
            textSize = 200f
            this.typeface = typeface as? Typeface
        }.fontMetrics
        -(metrics.ascent + metrics.descent) / 2 / 200f
    }
}

/** Lets a line become taller than the others when a formula needs it. */
private fun TextStyle.growing() =
    copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None, LineHeightStyle.Mode.Minimum))

/** Columns are as wide as their text, up to a limit. A wide table scrolls sideways. */
@Composable
private fun Table(table: Block.Table, onLink: (String) -> Unit) {
    val columns = table.columns.size
    var room by remember { mutableIntStateOf(Constraints.Infinity) }
    val fits = if (LocalPaper.current == null) Modifier else Modifier.layout { content, constraints ->
        room = constraints.maxWidth
        content.measure(constraints).run { layout(width, height) { place(0, 0) } }
    }
    Layout(
        modifier = fits.scrolledOrShrunk(),
        content = {
            table.rows.forEachIndexed { i, row ->
                row.forEachIndexed { column, cell ->
                    val style = with(MaterialTheme.typography) { if (i == 0) titleSmall else bodyMedium }
                    val align = when (table.columns[column]) {
                        Block.Side.START -> TextAlign.Start
                        Block.Side.CENTER -> TextAlign.Center
                        Block.Side.END -> TextAlign.End
                    }
                    RichText(
                        cell, onLink, Modifier.keptWhole().padding(end = 16.dp, top = 8.dp, bottom = 8.dp), style.copy(textAlign = align),
                    )
                }
            }
            repeat(table.rows.size - 1) { HorizontalDivider() }
        },
    ) { children, _ ->
        val cells = children.take(table.rows.size * columns)
        fun widest(column: Int, width: (Measurable) -> Int) =
            (column until cells.size step columns).maxOf { width(cells[it]) }.coerceAtMost(260.dp.roundToPx())
        val wanted = List(columns) { column -> widest(column) { it.maxIntrinsicWidth(Constraints.Infinity) } }
        val widths = if (wanted.sum() <= room) wanted else {
            narrowed(wanted, List(columns) { column -> widest(column) { it.minIntrinsicWidth(Constraints.Infinity) } }, room)
        }
        val rows = cells.mapIndexed { i, cell -> cell.measure(Constraints.fixedWidth(widths[i % columns])) }.chunked(columns)
        val heights = rows.map { row -> row.maxOf { it.height } }
        val lines = children.drop(cells.size).map { it.measure(Constraints.fixedWidth(widths.sum())) }
        layout(widths.sum(), heights.sum()) {
            var y = 0
            rows.forEachIndexed { i, row ->
                var x = 0
                row.forEachIndexed { column, cell ->
                    cell.placeRelative(x, y)
                    x += widths[column]
                }
                y += heights[i]
                lines.getOrNull(i)?.placeRelative(0, y)
            }
        }
    }
}

/** Makes the widest columns narrower until all of them fit. No column gets narrower than its longest word, see [least]. */
internal fun narrowed(wanted: List<Int>, least: List<Int>, room: Int): List<Int> {
    val widths = wanted.toMutableList()
    var left = room
    val fromNarrow = wanted.indices.sortedBy { wanted[it] }
    fromNarrow.forEachIndexed { done, column ->
        widths[column] = wanted[column].coerceAtMost(maxOf(left / (wanted.size - done), least[column]))
        left -= widths[column]
    }
    return widths
}

@Composable
private fun RichText(
    spans: List<Span>,
    onLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
) {
    val linkStyle = SpanStyle(MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline)
    val codeStyle = SpanStyle(
        fontFamily = FontFamily.Monospace,
        background = LocalChatColors.current.chip,
    )
    val image = stringResource(R.string.image)
    val hasFormula = spans.any { it.isDrawn }
    val formulas = remember(spans) { spans.map { if (it.isDrawn) drawingsInText(it.text) else emptyList() } }
    val text = remember(spans, linkStyle, codeStyle, image, onLink) {
        buildAnnotatedString {
            spans.forEachIndexed { i, span ->
                if (span.isDrawn) {
                    formulas[i].forEachIndexed { part, (_, source) -> appendInlineContent("$i.$part", source.oneLine()) }
                } else {
                    add(span, linkStyle, codeStyle, image, onLink)
                }
            }
        }
    }
    val lines = rememberPaperLines()
    val place = modifier.then(lines?.modifier ?: Modifier)
    if (!hasFormula) {
        Text(text, place, style = style, onTextLayout = { lines?.onLayout(it) })
        return
    }
    val middle = middleOf(style)
    val drawn = remember(formulas, middle) {
        formulas.flatMapIndexed { i, parts -> parts.mapIndexed { part, (drawing, _) -> "$i.$part" to inText(drawing, middle) } }
    }
    Text(text, place, inlineContent = drawn.toMap(), style = style.growing(), onTextLayout = { lines?.onLayout(it) })
}

/** A formula inside the text of a link stays text, so that the link can be tapped. */
private val Span.isDrawn get() = isFormula && link == null

private fun AnnotatedString.Builder.add(
    span: Span,
    linkStyle: SpanStyle,
    codeStyle: SpanStyle,
    image: String,
    onLink: (String) -> Unit,
) {
    var look = if (span.isCode) codeStyle else SpanStyle()
    if (span.isBold) look = look.copy(fontWeight = FontWeight.Bold)
    if (span.isItalic) look = look.copy(fontStyle = FontStyle.Italic)
    if (span.isStruck) look = look.copy(textDecoration = TextDecoration.LineThrough)
    val text = if (span.isImage) "[$image: ${span.text}]" else span.text
    val link = span.link
    if (link == null) {
        withStyle(look) { append(text) }
    } else {
        withLink(LinkAnnotation.Clickable(link, TextLinkStyles(look.merge(linkStyle))) { onLink(link) }) { append(text) }
    }
}
