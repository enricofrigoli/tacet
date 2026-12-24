package app.tacet.chat.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.chat.ChatMessage.State
import app.tacet.chat.provider.WebStep
import app.tacet.chat.provider.WebStep.Kind

/** The pages that a reply names. When it names none, these are the pages that the model has got to read. */
internal val ChatMessage.sources: List<WebStep>
    get() = web.filter { it.kind == Kind.CITED }.ifEmpty { web.filter { it.kind == Kind.FOUND } }

/** What the model does on the web right now, and afterwards where the reply comes from. */
@Composable
fun WebChip(message: ChatMessage) {
    var isOpen by remember { mutableStateOf(false) }
    // The list can still grow while a reply is written, so what is shown there does not depend on the text.
    val isSearching = message.state == State.Writing && message.text.isEmpty()
    val doing = message.web.lastOrNull { it.kind == Kind.SEARCH || it.kind == Kind.OPEN }.takeIf { isSearching }
    val sources = message.sources
    Surface(
        onClick = { isOpen = true },
        shape = RoundedCornerShape(12.dp),
        color = LocalChatColors.current.chip,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_web), contentDescription = null, Modifier.size(14.dp))
            Text(
                when {
                    doing?.kind == Kind.SEARCH -> stringResource(R.string.web_searching, doing.text)
                    doing != null -> stringResource(R.string.web_opening, hostOf(doing.text))
                    sources.isNotEmpty() -> pluralStringResource(R.plurals.web_sources, sources.size, sources.size)
                    else -> stringResource(R.string.web_searched)
                },
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (isOpen) SourcesSheet(message, onDismiss = { isOpen = false })
}

/** Nothing in here loads by itself, and a tap shows the whole address first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourcesSheet(message: ChatMessage, onDismiss: () -> Unit) {
    var address by remember { mutableStateOf<String?>(null) }
    val searches = message.web.filter { it.kind == Kind.SEARCH }.map { it.text }
    val sources = message.sources
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.forChat().background) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            item {
                Column(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(8.dp)) {
                    SheetTitle(
                        stringResource(R.string.web_sources_title),
                        stringResource(if (sources.isEmpty()) R.string.web_sources_none else R.string.web_sources_note),
                    )
                    for (words in searches) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painterResource(R.drawable.ic_search), stringResource(R.string.web_words), Modifier.size(16.dp),
                                MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            SmallNote(words)
                        }
                    }
                }
            }
            itemsIndexed(sources) { i, source ->
                Source(i + 1, source, segmentShape(i == 0, i == sources.lastIndex)) { address = source.text }
            }
        }
    }
    address?.let { LinkDialog(it, onDismiss = { address = null }) }
}

@Composable
private fun Source(number: Int, source: WebStep, shape: androidx.compose.ui.graphics.Shape, onClick: () -> Unit) {
    val host = hostOf(source.text)
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
        shape = shape,
        color = MaterialTheme.colorScheme.forChat().card,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(8.dp)) {
            Text(
                "$number",
                Modifier.widthIn(min = 24.dp),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleSmall,
            )
            Column {
                Text(source.title.ifEmpty { host }, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(host, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun hostOf(address: String) = Uri.parse(address).host.orEmpty().removePrefix("www.")
