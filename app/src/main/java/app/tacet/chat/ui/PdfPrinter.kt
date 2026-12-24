package app.tacet.chat.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.markdown.Block
import app.tacet.chat.markdown.Span
import app.tacet.chat.markdown.parseMarkdown
import app.tacet.chat.provider.Role
import java.time.LocalDate
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** What goes into a PDF: one reply, or a whole chat with its [title]. */
data class Printout(val messages: List<ChatMessage>, val title: String? = null, val name: String? = title) {
    val fileName: String
        get() = name.orEmpty().map { if (it.isISOControl() || it in "/\\:*?\"<>|") ' ' else it }.joinToString("")
            .replace(Regex(" +"), " ").trim(' ', '.').ifEmpty { "Tacet ${LocalDate.now()}" } + ".pdf"
}

/**
 * Draws messages into a PDF with the same code that shows them on the screen, but in light colours.
 *
 * Compose needs a window for that. So the content is laid out in [activity], where nobody sees it.
 */
class PdfPrinter(private val activity: Activity) {

    suspend fun print(printout: Printout): PdfDocument {
        val pages = Pages()
        if (!printout.title.isNullOrEmpty()) pages.add { Title(printout.title) }
        for (message in printout.messages) {
            if (message.role == Role.USER) {
                pages.add { PrintedQuestion(message) }
            } else {
                // A long reply comes in parts, so that no part becomes too tall to be laid out.
                val blocks = parseMarkdown(message.text)
                if (printout.title != null && blocks.isNotEmpty()) message.model?.let { pages.add { Author(it) } }
                for (part in blocks.chunked(BLOCKS_AT_ONCE)) pages.add { PrintedMarkdown(part) }
                val links = (message.sources.map { Link(it.title.ifEmpty { it.text }, it.text) } + linksIn(blocks)).distinctBy { it.address }
                if (links.isNotEmpty()) pages.add { Links(links) }
            }
        }
        return pages.finish()
    }

    private inner class Pages {
        private val pdf = PdfDocument()
        private var page: PdfDocument.Page? = null
        private var count = 0

        /** How much of the current page is in use. */
        private var used = 0

        suspend fun add(content: @Composable () -> Unit) {
            val paper = Paper()
            val view = ComposeView(activity).apply { setContent { OnPaper(paper, content) } }
            val host = Unseen(activity).apply { addView(view) }
            val window = activity.findViewById<ViewGroup>(android.R.id.content)
            window.addView(host)
            try {
                host.awaitLayout()
                draw(view, paper.breaks())
            } finally {
                window.removeView(host)
            }
        }

        private fun draw(view: View, breaks: PageBreaks) {
            var start = 0
            while (start < view.height) {
                val limit = start + ROOM - used
                val end = when {
                    limit >= view.height -> view.height
                    // Nothing fits on a whole page, so it has to be cut anywhere.
                    else -> breaks.before(limit, start) ?: if (used == 0) limit else start
                }
                if (end > start) drawPart(view, start, end)
                used += end - start
                start = end
                if (start < view.height) endPage()
            }
        }

        private fun drawPart(view: View, start: Int, end: Int) {
            val page = page ?: pdf.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, ++count).create()).also { page = it }
            page.canvas.run {
                save()
                translate(MARGIN, MARGIN)
                scale(SCALE, SCALE)
                translate(0f, used.toFloat())
                clipRect(0, 0, view.width, end - start)
                translate(0f, -start.toFloat())
                view.draw(this)
                restore()
            }
        }

        private fun endPage() {
            used = 0
            val done = page ?: return
            done.canvas.drawText("$count", PAGE_WIDTH / 2f, PAGE_HEIGHT - MARGIN / 2, NUMBER)
            pdf.finishPage(done)
            page = null
        }

        fun finish(): PdfDocument {
            endPage()
            return pdf
        }
    }

    private companion object {
        /** A4, in points. */
        const val PAGE_WIDTH = 595
        const val PAGE_HEIGHT = 842
        const val MARGIN = 48f

        /** The content is laid out larger and then made smaller, so that 1 dp becomes 0.7 points. */
        const val DENSITY = 2f
        const val SCALE = 0.7f / DENSITY
        const val WIDTH = ((PAGE_WIDTH - 2 * MARGIN) / SCALE).toInt()
        const val ROOM = ((PAGE_HEIGHT - 2 * MARGIN) / SCALE).toInt()
        const val BLOCKS_AT_ONCE = 60

        val NUMBER = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9f
            textAlign = Paint.Align.CENTER
            color = Color.GRAY
        }
    }

    /** Lays out its content as wide as the paper and as tall as it wants to be, and takes no room itself. */
    private class Unseen(context: Context) : FrameLayout(context) {
        init {
            visibility = INVISIBLE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            getChildAt(0).measure(
                MeasureSpec.makeMeasureSpec(WIDTH, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            setMeasuredDimension(0, 0)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) =
            getChildAt(0).run { layout(0, 0, measuredWidth, measuredHeight) }
    }

    /** Two frames, because positions are only told after the first one. */
    private suspend fun View.awaitLayout() = repeat(2) {
        suspendCancellableCoroutine { waiting -> postOnAnimation { post { waiting.resume(Unit) } } }
    }

    @Composable
    private fun OnPaper(paper: Paper, content: @Composable () -> Unit) {
        // Always light, and without the colours of the wallpaper.
        MaterialTheme(TacetLight) {
            CompositionLocalProvider(
                LocalPaper provides paper,
                LocalDensity provides Density(DENSITY, fontScale = 1f),
                LocalChatColors provides TacetLight.forChat(),
                LocalContentColor provides androidx.compose.ui.graphics.Color.Black,
            ) {
                Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) { content() }
            }
        }
    }
}

@Composable
private fun PaperText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val lines = rememberPaperLines()
    Text(text, modifier.then(lines?.modifier ?: Modifier), style = style, onTextLayout = { lines?.onLayout(it) })
}

@Composable
private fun Title(title: String) = PaperText(title, MaterialTheme.typography.headlineMedium, Modifier.padding(bottom = 8.dp))

@Composable
private fun Author(model: String) = Text(
    shortModelName(model),
    // The reply begins on the same page.
    Modifier.padding(top = 4.dp).keptWhole(below = with(LocalDensity.current) { 48.dp.roundToPx() }),
    color = MaterialTheme.colorScheme.primary,
    style = MaterialTheme.typography.labelLarge,
)

@Composable
private fun PrintedQuestion(message: ChatMessage) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(8.dp),
    ) {
        for (document in message.documents) PaperText(document.name, MaterialTheme.typography.labelLarge)
        for (picture in message.pictures) PrintedPicture(picture)
        if (message.text.isNotEmpty()) PaperText(message.text, MaterialTheme.typography.bodyLarge)
    }
}

/** On paper, nobody can tap a link, so its address is written out below the reply. */
@Composable
private fun Links(links: List<Link>) {
    Column(Modifier.padding(top = 4.dp), Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.pdf_links),
            Modifier.keptWhole(below = with(LocalDensity.current) { 24.dp.roundToPx() }),
            style = MaterialTheme.typography.labelLarge,
        )
        for (link in links) {
            PaperText(if (link.text.trimEnd('/') == link.address.trimEnd('/')) link.address else "${link.text}: ${link.address}", MaterialTheme.typography.bodySmall)
        }
    }
}

internal data class Link(val text: String, val address: String)

/** Each address once. */
internal fun linksIn(blocks: List<Block>): List<Link> {
    fun textsIn(block: Block): List<List<Span>> = when (block) {
        is Block.Paragraph -> listOf(block.text)
        is Block.Heading -> listOf(block.text)
        is Block.Quote -> block.blocks.flatMap(::textsIn)
        is Block.Items -> block.items.flatMap { item -> item.blocks.flatMap(::textsIn) }
        is Block.Table -> block.rows.flatten()
        is Block.Code, is Block.Formula, Block.Rule -> emptyList()
    }
    return blocks.flatMap(::textsIn).flatten().mapNotNull { span -> span.link?.let { Link(span.text.trim(), it) } }.distinctBy { it.address }
}
