package app.tacet.chat.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Is there while something is drawn for a PDF. On the screen it is null. */
val LocalPaper = staticCompositionLocalOf<Paper?> { null }

/** Remembers where everything is, so that no page ends in the middle of a line. */
class Paper {
    private val texts = mutableListOf<PaperLines>()
    private val blocks = mutableMapOf<Any, Pair<LayoutCoordinates, Int>>()

    internal fun add(text: PaperLines) {
        texts += text
    }

    /** [below] is the room that must be left under it on the same page. */
    internal fun keepWhole(key: Any, place: LayoutCoordinates, below: Int) {
        blocks[key] = place to below
    }

    fun breaks() = PageBreaks(
        lines = texts.flatMap { it.ranges() },
        blocks = blocks.values.filter { (place, _) -> place.isAttached }.map { (place, below) -> place.range(0f, place.size.height.toFloat() + below) },
    )
}

/** The lines of one text. */
class PaperLines {
    private var layout: TextLayoutResult? = null
    private var place: LayoutCoordinates? = null

    val modifier = Modifier.onGloballyPositioned { place = it }

    fun onLayout(result: TextLayoutResult) {
        layout = result
    }

    internal fun ranges(): List<IntRange> {
        val lines = layout ?: return emptyList()
        val place = place?.takeIf { it.isAttached } ?: return emptyList()
        return List(lines.lineCount) { place.range(lines.getLineTop(it), lines.getLineBottom(it)) }
    }
}

/** Also right when the content was made smaller to fit. */
private fun LayoutCoordinates.range(top: Float, bottom: Float): IntRange =
    floor(localToRoot(Offset(0f, top)).y).toInt()..ceil(localToRoot(Offset(0f, bottom)).y).toInt()

@Composable
fun rememberPaperLines(): PaperLines? {
    val paper = LocalPaper.current ?: return null
    return remember(paper) { PaperLines().also(paper::add) }
}

/** Keeps something on one page, if it fits on one. */
@Composable
fun Modifier.keptWhole(below: Int = 0): Modifier {
    val paper = LocalPaper.current ?: return this
    val key = remember { Any() }
    return onGloballyPositioned { paper.keepWhole(key, it, below) }
}

/** Makes something smaller that is too wide for the page, because nobody can scroll on paper. */
fun Modifier.shrunkToFit() = layout { content, constraints ->
    val placed = content.measure(Constraints())
    val scale = if (placed.width > constraints.maxWidth) constraints.maxWidth.toFloat() / placed.width else 1f
    layout((placed.width * scale).roundToInt(), (placed.height * scale).roundToInt()) {
        placed.placeWithLayer(0, 0) {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0f)
        }
    }
}

/** Where a long text may be cut into pages. */
class PageBreaks(private val lines: List<IntRange>, private val blocks: List<IntRange> = emptyList()) {

    /** The best place for a cut after [start] and not after [limit]. Null when it would cut through something. */
    fun before(limit: Int, start: Int): Int? =
        // A row of a table can be longer than a page. Then only its lines stay whole.
        uncut(limit, start, lines + blocks) ?: uncut(limit, start, lines)

    private fun uncut(limit: Int, start: Int, ranges: List<IntRange>): Int? {
        var cut = limit
        while (true) {
            if (cut <= start) return null
            cut = ranges.filter { it.first < cut && cut < it.last }.minOfOrNull { it.first } ?: return cut
        }
    }
}
