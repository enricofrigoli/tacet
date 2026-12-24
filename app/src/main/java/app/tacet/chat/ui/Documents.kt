package app.tacet.chat.ui

import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.document.Document

/** A document in the message box. [file] is null when the document comes from an earlier message. */
data class Attachment(val document: Document, val file: Uri? = null)

/** The documents that go along with the next message. Each can still be removed. */
@Composable
fun DraftDocuments(
    attachments: List<Attachment>,
    isReading: Boolean,
    onRemove: (Attachment) -> Unit,
    onAsImages: (Attachment, Boolean) -> Unit,
) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 14.dp),
        Arrangement.spacedBy(8.dp),
        Alignment.CenterVertically,
    ) {
        for (attachment in attachments) {
            val canChange = attachment.file != null && attachment.document.pageCount != null
            DocumentCard(
                attachment.document,
                onRemove = { onRemove(attachment) },
                onAsImages = if (canChange) ({ onAsImages(attachment, it) }) else null,
            )
        }
        if (isReading) Reading()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Reading() {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        LoadingIndicator(Modifier.size(32.dp))
        SmallNote(stringResource(R.string.document_reading))
    }
}

/** The name and the size of a document. A tap shows what the model gets. */
@Composable
fun DocumentCard(document: Document, onRemove: (() -> Unit)? = null, onAsImages: ((Boolean) -> Unit)? = null) {
    var isOpen by remember { mutableStateOf(false) }
    Surface(
        onClick = { isOpen = true },
        shape = RoundedCornerShape(16.dp),
        color = LocalChatColors.current.chip,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = if (onRemove == null) 16.dp else 4.dp, top = 8.dp, bottom = 8.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_document), contentDescription = null, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
            Column(Modifier.widthIn(max = 200.dp)) {
                Text(document.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(sizeOf(document), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onRemove != null) {
                IconButton(onRemove, IconButtonDefaults.shapes(), Modifier.size(32.dp)) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.document_remove), Modifier.size(16.dp))
                }
            }
        }
    }
    if (isOpen) DocumentSheet(document, onAsImages, onDismiss = { isOpen = false })
}

@Composable
private fun sizeOf(document: Document): String {
    val all = document.pageCount
    val pages = when {
        all == null -> null
        document.pages.isEmpty() || document.pages.size == all -> pluralStringResource(R.plurals.document_pages, all, all)
        else -> stringResource(R.string.document_first_pages, document.pages.size, all)
    }
    val tokens = if (document.pages.isEmpty()) stringResource(R.string.document_tokens, formatTokens(document.tokens)) else null
    return listOfNotNull(pages, tokens).joinToString(" · ")
}

/** Everything that the model gets from a document. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocumentSheet(document: Document, onAsImages: ((Boolean) -> Unit)?, onDismiss: () -> Unit) {
    // One long text would be slow to show, so it comes in pieces.
    val pieces = remember(document) { piecesOf(document.text) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.forChat().background,
    ) {
        LazyColumn(Modifier.fillMaxHeight(0.92f).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { SheetTitle(document.name, sizeOf(document)) }
            if (onAsImages != null) item { PageSwitch(document.pages.isNotEmpty(), onAsImages) }
            items(document.pages) { WidePicture(it) }
            items(pieces) { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun PageSwitch(isOn: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(isOn, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.document_as_images), style = MaterialTheme.typography.titleSmall)
            SmallNote(stringResource(R.string.document_as_images_note))
        }
        Switch(isOn, onCheckedChange = null)
    }
}

/** Cuts a text at the ends of lines, or anywhere when a line is very long. */
internal fun piecesOf(text: String, length: Int = 1_500): List<String> = buildList {
    var start = 0
    while (start < text.length) {
        val limit = minOf(start + length, text.length)
        val line = if (limit == text.length) limit else text.lastIndexOf('\n', limit - 1)
        val end = if (line > start) line else limit
        add(text.substring(start, end).trim('\n'))
        start = end
    }
}.filter { it.isNotBlank() }
