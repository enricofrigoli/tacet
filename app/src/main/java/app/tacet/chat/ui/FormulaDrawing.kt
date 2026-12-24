package app.tacet.chat.ui

import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.em
import app.tacet.chat.formula.Drawing
import app.tacet.chat.formula.Formula.Face
import app.tacet.chat.formula.FormulaLayout
import app.tacet.chat.formula.Ink
import app.tacet.chat.formula.Letters
import app.tacet.chat.formula.parseFormula
import app.tacet.chat.formula.parseFormulaParts
import app.tacet.chat.markdown.withoutMarks

/** The phone's own fonts. Letters are measured once, because the same ones come again and again. */
private object PhoneLetters : Letters {
    private const val SIZE = 200f
    private val paints = Face.entries.associateWith { face ->
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = when (face) {
                Face.UPRIGHT -> Typeface.SERIF
                Face.ITALIC -> Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                Face.BOLD -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
                Face.BOLD_ITALIC -> Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
                Face.SANS -> Typeface.SANS_SERIF
                Face.MONO -> Typeface.MONOSPACE
            }
        }
    }
    private val measured = LruCache<Pair<String, Face>, Ink>(2000)

    fun paint(face: Face, size: Float): Paint = paints.getValue(face).apply { textSize = size }

    override fun measure(text: String, face: Face): Ink = measured[text to face] ?: run {
        val paint = paint(face, SIZE)
        val ink = Rect().also { paint.getTextBounds(text, 0, text.length, it) }
        Ink(paint.measureText(text) / SIZE, -ink.top / SIZE, ink.bottom / SIZE).also { measured.put(text to face, it) }
    }

    override fun canShow(text: String): Boolean = paints.getValue(Face.UPRIGHT).hasGlyph(text)
}

private val layout = FormulaLayout(PhoneLetters)

/** The parts of a formula inside a sentence, each with its share of the source. */
fun drawingsInText(formula: String): List<Pair<Drawing, String>> {
    val parts = parseFormulaParts(withoutMarks(formula))
    val drawings = layout.layOutInText(parts.map { it.first })
    if (drawings.size < 2) return drawings.map { it.first to formula }
    val mark = formula.substringBefore(withoutMarks(formula))
    var used = 0
    return drawings.mapIndexed { i, (drawing, count) ->
        val source = parts.subList(used, used + count).joinToString("") { it.second }.trim()
        used += count
        // The next line can begin after a space.
        drawing to if (i == 0) "$mark$source " else if (i < drawings.lastIndex) "$source " else source + formula.takeLast(mark.length)
    }
}

/** A formula with a line of its own. */
fun drawingAlone(tex: String): Drawing = layout.layOut(parseFormula(tex), isLarge = true)

/**
 * Makes room for a formula in a line of text. [middle] is the height of the text's middle above its base line, because
 * that is where Compose puts the middle of the room. It must reach equally far up and down from there.
 */
fun inText(drawing: Drawing, middle: Float): InlineTextContent {
    val reach = maxOf(drawing.above - middle, drawing.below + middle, 0.1f)
    val room = Placeholder(maxOf(drawing.width, 0.01f).em, (2 * reach).em, PlaceholderVerticalAlign.TextCenter)
    return InlineTextContent(room) { FormulaCanvas(drawing, baseline = (reach + middle) / (2 * reach)) }
}

/** [baseline] says where the letters stand, as a part of the height. */
@Composable
private fun FormulaCanvas(drawing: Drawing, baseline: Float) {
    val color = LocalContentColor.current.toArgb()
    Canvas(Modifier.fillMaxSize()) {
        val scale = size.width / maxOf(drawing.width, 0.01f)
        drawIntoCanvas { it.draw(drawing, 0f, size.height * baseline, scale, color) }
    }
}

/** [scale] is the font size in pixels. */
private fun Canvas.draw(drawing: Drawing, x: Float, y: Float, scale: Float, color: Int) {
    for (piece in drawing.pieces) {
        when (piece) {
            is Drawing.Part -> draw(piece.drawing, x + piece.x * scale, y + piece.y * scale, scale, color)
            is Drawing.Text -> {
                val paint = PhoneLetters.paint(piece.face, piece.size * scale)
                paint.color = color
                nativeCanvas.drawText(piece.text, x + piece.x * scale, y + piece.y * scale, paint)
            }
            is Drawing.Stroke -> {
                val path = Path()
                for (step in piece.steps) {
                    when (step) {
                        is Drawing.Step.Move -> path.moveTo(x + step.x * scale, y + step.y * scale)
                        is Drawing.Step.Line -> path.lineTo(x + step.x * scale, y + step.y * scale)
                        is Drawing.Step.Curve -> path.cubicTo(
                            x + step.x1 * scale, y + step.y1 * scale, x + step.x2 * scale, y + step.y2 * scale,
                            x + step.x * scale, y + step.y * scale,
                        )
                    }
                }
                strokes.color = color
                strokes.strokeWidth = maxOf(piece.thickness * scale, 1f)
                nativeCanvas.drawPath(path, strokes)
            }
        }
    }
}

private val strokes = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
}
