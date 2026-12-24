package app.tacet.chat.ui

import android.content.ClipData
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.chat.ChatMessage.State
import app.tacet.chat.chat.MessageTree
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Role
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What can be done with a message. A function is null while it is not possible. */
class MessageActions(
    val onRetry: ((ChatMessage) -> Unit)?,
    val onEdit: ((ChatMessage) -> Unit)?,
    val onShowVersion: ((Long) -> Unit)?,
    /** Saves one reply as a PDF, or the whole chat when there is no message. */
    val onSavePdf: (ChatMessage?) -> Unit,
)

/** The branch on the screen. */
@Composable
fun MessageList(
    messages: List<ChatMessage>,
    tree: MessageTree,
    actions: MessageActions,
    target: Target?,
    onReachedTarget: () -> Unit,
    padding: PaddingValues,
) {
    val listState = rememberLazyListState()
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    // The list is laid out from the bottom, so a growing reply stays in view by itself. Another version of an old
    // message adds nothing to the tree, so the list stays where it is.
    LaunchedEffect(tree.all.size) { if (target == null) listState.scrollToItem(0) }
    LaunchedEffect(target, messages) {
        if (target == null) return@LaunchedEffect
        val place = messages.asReversed().indexOfFirst { it.id == target.message }
        // The branch with this message may need another moment.
        if (place < 0) return@LaunchedEffect
        if (target.showsEnd) {
            listState.scrollToItem(place)
        } else {
            // The keyboard of the search may still be closing, and then the list grows.
            withTimeoutOrNull(600.milliseconds) { snapshotFlow { keyboard.getBottom(density) }.first { it == 0 } }
            listState.scrollToItem(place)
            listState.moveToStartOf(place)
        }
        onReachedTarget()
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            // Clear of the soft edges of both bars.
            top = padding.calculateTopPadding() + SOFT_EDGE,
            bottom = padding.calculateBottomPadding() + SOFT_EDGE,
        ),
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(messages.asReversed(), key = { it.id }) { message ->
            // Only the arrival is animated. Moving along with a growing reply would make the text tremble.
            Box(Modifier.animateItem(placementSpec = null)) {
                val versions = tree.versionsOf(message)
                if (message.role == Role.USER) {
                    Question(message, versions, actions)
                } else {
                    Reply(message, versions, actions, isLast = message.id == messages.last().id)
                }
            }
        }
    }
}

/**
 * The list runs from the bottom up, so `scrollToItem` shows the end of a message. This moves its start to the top.
 * All distances count from the bottom of the list.
 */
private suspend fun LazyListState.moveToStartOf(place: Int) {
    val item = layoutInfo.visibleItemsInfo.find { it.index == place } ?: return
    val top = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
    scrollBy((item.offset + item.size - top).toFloat())
}

@Composable
private fun Question(message: ChatMessage, versions: List<Long>, actions: MessageActions) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp), Alignment.End) {
        for (document in message.documents) DocumentCard(document)
        if (message.pictures.isNotEmpty()) SentPictures(message.pictures, Modifier.padding(start = 48.dp, bottom = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SmallButton(R.drawable.ic_edit, R.string.question_edit, actions.onEdit?.let { { it(message) } })
            if (message.text.isNotEmpty()) {
                Surface(
                    modifier = Modifier.weight(1f, fill = false),
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(24.dp, 24.dp, 6.dp, 24.dp),
                ) {
                    SelectionContainer {
                        Text(
                            message.text,
                            Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
        Versions(message, versions, actions.onShowVersion)
    }
}

/** Steps through the versions of a message, if there is more than one. */
@Composable
private fun Versions(message: ChatMessage, versions: List<Long>, onShow: ((Long) -> Unit)?) {
    if (versions.size < 2) return
    val place = versions.indexOf(message.id)
    Row(verticalAlignment = Alignment.CenterVertically) {
        fun showing(id: Long?) = if (id != null && onShow != null) ({ onShow(id) }) else null
        SmallButton(R.drawable.ic_expand, R.string.version_before, showing(versions.getOrNull(place - 1)), turn = 90f)
        Text(
            stringResource(R.string.version_position, place + 1, versions.size),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SmallButton(R.drawable.ic_expand, R.string.version_after, showing(versions.getOrNull(place + 1)), turn = -90f)
    }
}

/** A quiet button next to a message. Without [onClick], it is there but cannot be used. */
@Composable
private fun SmallButton(icon: Int, description: Int, onClick: (() -> Unit)?, turn: Float = 0f) {
    IconButton(onClick = { onClick?.invoke() }, shapes = IconButtonDefaults.shapes(), Modifier.size(36.dp), enabled = onClick != null) {
        Icon(
            painterResource(icon),
            stringResource(description),
            Modifier.size(16.dp).rotate(turn),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (onClick == null) 0.3f else 0.8f),
        )
    }
}

@Composable
private fun Reply(message: ChatMessage, versions: List<Long>, actions: MessageActions, isLast: Boolean) {
    // Replies from before there was a choice came from OpenRouter.
    val provider = message.provider ?: ProviderId.OPENROUTER
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(6.dp, 24.dp, 24.dp, 24.dp),
        color = LocalChatColors.current.card,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Author(message)
            if (message.thinking.isNotEmpty()) Thinking(message)
            if (message.web.isNotEmpty()) WebChip(message)
            if (message.text.isNotEmpty()) MarkdownText(message.text)
            when (val state = message.state) {
                is State.Failed -> ProblemText(state.problem, provider)
                State.Writing, State.Done, State.Stopped -> Unit
            }
            if (message.state != State.Writing) {
                val retry = actions.onRetry?.let { { it(message) } }
                val isUnfinished = message.state != State.Done && isLast
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // A reply that was declined or broke off can cost something too.
                    Box(Modifier.weight(1f)) { ReceiptLine(message) }
                    Versions(message, versions, actions.onShowVersion)
                    if (message.text.isNotEmpty()) {
                        CopyButton(message.text)
                        SavePdfButton(message, actions.onSavePdf)
                    }
                    if (!isUnfinished) SmallButton(R.drawable.ic_refresh, R.string.reply_retry, retry)
                }
                if (isUnfinished && retry != null) {
                    TonalButton(stringResource(R.string.reply_retry), retry, icon = R.drawable.ic_refresh)
                }
            }
        }
    }
}

/** Copies a whole reply as the model wrote it. A long press on the text copies a part of it. */
@Composable
private fun CopyButton(text: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    SmallButton(
        R.drawable.ic_copy, R.string.reply_copy,
        onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", text))) } },
    )
}

@Composable
private fun SavePdfButton(message: ChatMessage, onSave: (ChatMessage?) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        SmallButton(R.drawable.ic_export, R.string.pdf_save, onClick = { isOpen = true })
        DropdownMenu(isOpen, onDismissRequest = { isOpen = false }, shape = RoundedCornerShape(16.dp)) {
            Text(
                stringResource(R.string.pdf_save),
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for ((name, what) in listOf(R.string.pdf_reply to message, R.string.pdf_chat to null)) {
                DropdownMenuItem(
                    text = { Text(stringResource(name)) },
                    onClick = {
                        isOpen = false
                        onSave(what)
                    },
                )
            }
        }
    }
}

/** Who answers. While the reply arrives, a moving shape takes the place of the icon. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Author(message: ChatMessage) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (message.state == State.Writing) {
            LoadingIndicator(Modifier.size(32.dp))
        } else {
            IconBadge(R.drawable.ic_model, Accent.PRIMARY, size = 32.dp)
        }
        Column {
            message.model?.let { Text(shortModelName(it), style = MaterialTheme.typography.titleSmall) }
            val isWaiting = message.state == State.Writing && message.text.isEmpty()
            val note = when {
                isWaiting && message.thinking.isEmpty() -> stringResource(R.string.reply_waiting)
                else -> message.receipt?.servedBy
            }
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Thinking(message: ChatMessage) {
    var isOpen by rememberSaveable(message.id) { mutableStateOf(false) }
    val isThinking = message.state == State.Writing && message.text.isEmpty()
    val turn by animateFloatAsState(if (isOpen) 180f else 0f, MaterialTheme.motionScheme.fastSpatialSpec())
    Surface(shape = RoundedCornerShape(12.dp), color = LocalChatColors.current.chip) {
        Column(Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())) {
            Row(
                Modifier.clickable { isOpen = !isOpen }.padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_thinking), contentDescription = null, Modifier.size(14.dp))
                Text(
                    stringResource(
                        when {
                            isOpen -> R.string.thinking_hide
                            isThinking -> R.string.thinking_now
                            else -> R.string.thinking_show
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                )
                Icon(painterResource(R.drawable.ic_expand), contentDescription = null, Modifier.size(14.dp).rotate(turn))
            }
            if (isOpen) {
                SelectionContainer(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) { SmallNote(message.thinking) }
            }
        }
    }
}

/** Why a reply ended early and what it used, in small print below its text. A tap shows the rest. */
@Composable
private fun ReceiptLine(message: ChatMessage) {
    var showsDetails by remember { mutableStateOf(false) }
    val receipt = message.receipt
    val tokensIn = receipt?.tokensIn
    val tokensOut = receipt?.tokensOut
    val facts = listOfNotNull(
        stringResource(R.string.reply_stopped).takeIf { message.state == State.Stopped },
        stringResource(R.string.receipt_length_limit).takeIf { receipt?.hitLengthLimit == true },
        if (tokensIn != null && tokensOut != null) stringResource(R.string.receipt_tokens, tokensIn, tokensOut) else null,
        receipt?.cost?.let {
            val cost = formatCost(it)
            if (receipt.isEstimate) stringResource(R.string.receipt_estimate, cost) else cost
        },
    )
    if (facts.isEmpty()) return
    Text(
        facts.joinToString(" · "),
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = receipt != null, stringResource(R.string.details_open)) { showsDetails = true }
            .padding(vertical = 4.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontStyle = FontStyle.Italic,
        style = MaterialTheme.typography.bodySmall,
    )
    if (showsDetails) ReplyDetails(message, onDismiss = { showsDetails = false })
}
