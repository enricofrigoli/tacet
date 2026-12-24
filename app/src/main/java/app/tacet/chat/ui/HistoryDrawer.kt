package app.tacet.chat.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.chat.ChatSummary
import app.tacet.chat.chat.Found
import app.tacet.chat.chat.Search
import java.time.ZoneId

/** The list of saved chats, opened from the side of the chat screen. */
@Composable
fun HistoryDrawer(
    chats: List<ChatSummary>,
    openChat: Long?,
    replying: Set<Long>,
    onNew: () -> Unit,
    onOpen: (chat: Long, message: Long?) -> Unit,
    onDelete: (Long) -> Unit,
    onSettings: () -> Unit,
    onUsage: () -> Unit,
    /** Whether the usage page has something that the user should see. */
    hasWarning: Boolean,
    search: String,
    /** The chats that the search found, or null when there is no search. */
    found: List<Found>?,
    onSearch: (String) -> Unit,
) {
    var toDelete by remember { mutableStateOf<ChatSummary?>(null) }
    // On a phone that lies on its side, the chats need the room more than the logo.
    val isLow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 480.dp
    val newChat = @Composable { modifier: Modifier -> BigButton(stringResource(R.string.chat_new), onNew, modifier.fillMaxWidth(), R.drawable.ic_add) }

    ModalDrawerSheet(
        drawerShape = RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp),
        drawerContainerColor = MaterialTheme.colorScheme.forChat().background,
        modifier = Modifier.imePadding(),
    ) {
        // The menu gives the focus to the first thing that takes it. The search would open the keyboard.
        Box(Modifier.focusable())
        if (!isLow) Row(
            Modifier.padding(start = 20.dp, top = 20.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(R.drawable.ic_logo, Accent.PRIMARY, size = 48.dp)
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (!isLow) newChat(Modifier.padding(horizontal = 16.dp))
        if (chats.isNotEmpty()) {
            SearchField(search, stringResource(R.string.history_search), Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), onSearch)
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (isLow && found == null) item { newChat(Modifier.padding(top = 12.dp)) }
            if (chats.isEmpty()) {
                item { Box(Modifier.padding(16.dp, 24.dp)) { SmallNote(stringResource(R.string.history_empty)) } }
            }
            if (found != null) {
                // A chat that was deleted from the results is gone from [chats] at once.
                val hits = found.filter { hit -> chats.any { it.id == hit.chat.id } }
                if (hits.isEmpty()) item { Box(Modifier.padding(16.dp, 24.dp)) { SmallNote(stringResource(R.string.history_nothing_found)) } }
                items(hits, key = { it.chat.id }) { hit ->
                    ChatRow(
                        chat = hit.chat,
                        isOpen = hit.chat.id == openChat,
                        isReplying = hit.chat.id in replying,
                        onOpen = { onOpen(hit.chat.id, hit.messageId) },
                        onDelete = { toDelete = hit.chat },
                        excerpt = hit.excerpt?.let { marked(it, search) },
                    )
                }
                return@LazyColumn
            }
            val now = System.currentTimeMillis()
            for ((age, group) in chats.groupBy { ageOf(it.changedAt, now, ZoneId.systemDefault()) }) {
                item(age) { SectionTitle(stringResource(age.title)) }
                items(group, key = { it.id }) { chat ->
                    ChatRow(
                        chat = chat,
                        isOpen = chat.id == openChat,
                        isReplying = chat.id in replying,
                        onOpen = { onOpen(chat.id, null) },
                        onDelete = { toDelete = chat },
                    )
                }
            }
        }
        // Makes room for the results above the keyboard.
        if (found == null) Row(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            val size = Modifier.weight(1f).heightIn(min = 48.dp)
            BadgedBox(badge = { if (hasWarning) Badge(Modifier.size(10.dp)) }, size) {
                TonalButton(stringResource(R.string.usage_title), onUsage, Modifier.fillMaxWidth().heightIn(min = 48.dp), R.drawable.ic_usage)
            }
            TonalButton(stringResource(R.string.settings_title), onSettings, size, R.drawable.ic_settings)
        }
    }

    toDelete?.let { chat ->
        ConfirmDialog(
            title = stringResource(R.string.history_delete_title),
            note = stringResource(R.string.history_delete_note, chat.name()),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                toDelete = null
                onDelete(chat.id)
            },
            onDismiss = { toDelete = null },
        )
    }
}

private val Age.title
    get() = when (this) {
        Age.TODAY -> R.string.history_today
        Age.THIS_WEEK -> R.string.history_week
        Age.OLDER -> R.string.history_older
    }

@Composable
private fun ChatSummary.name() = title.ifEmpty { stringResource(R.string.chat_only_images) }

/** Makes the words of a search stand out. */
private fun marked(text: String, search: String) = buildAnnotatedString {
    append(text)
    for (hit in Search(search).hitsIn(text)) addStyle(SpanStyle(fontWeight = FontWeight.Bold), hit.first, hit.last + 1)
}

@Composable
private fun ChatRow(
    chat: ChatSummary,
    isOpen: Boolean,
    isReplying: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    /** The words around what a search found. They take the place of the time. */
    excerpt: AnnotatedString? = null,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).semantics { selected = isOpen },
        shape = RoundedCornerShape(20.dp),
        color = if (isOpen) colors.secondaryContainer else Color.Transparent,
        contentColor = if (isOpen) colors.onSecondaryContainer else colors.onSurface,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(chat.name(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                val changed = formatChanged(
                    chat.changedAt, System.currentTimeMillis(), ZoneId.systemDefault(), currentLocale(),
                )
                Text(
                    if (isReplying) AnnotatedString(stringResource(R.string.history_writing)) else excerpt ?: AnnotatedString(changed),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isReplying) colors.primary else colors.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDelete, shapes = IconButtonDefaults.shapes()) {
                Icon(
                    painterResource(R.drawable.ic_delete),
                    contentDescription = stringResource(R.string.history_delete),
                    modifier = Modifier.size(20.dp),
                    tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

/** Asks before something is deleted for good. */
@Composable
fun ConfirmDialog(title: String, note: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { IconBadge(R.drawable.ic_delete, Accent.TERTIARY, size = 48.dp) },
        title = { Text(title) },
        text = { Text(note) },
        confirmButton = {
            DangerButton(confirm, onConfirm)
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
