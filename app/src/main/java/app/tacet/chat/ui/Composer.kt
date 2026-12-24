package app.tacet.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tacet.chat.R
import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.chat.ModelChoice
import app.tacet.chat.document.roughTokens
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Picture
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.ui.ChatViewModel.AttachProblem

/** The message box: what will be sent on top, and the choices about it below. */
@Composable
fun Composer(model: ChatViewModel, choice: ModelChoice, isReplying: Boolean, onChooseImages: () -> Unit, onChooseDocuments: () -> Unit) {
    val chat by model.chat.collectAsStateWithLifecycle()
    val messages by chat.messages.collectAsStateWithLifecycle()
    val instructions by chat.instructions.collectAsStateWithLifecycle()
    val searchesWeb by chat.searchesWeb.collectAsStateWithLifecycle()
    val models by model.models.collectAsStateWithLifecycle()
    val draft = model.draft
    val editing = model.editing
    // The next request carries everything on the screen, up to the message that is edited.
    val before = remember(messages, editing) { messages.takeWhile { it.id != editing?.question?.id } }
    val pictures = before.flatMap { it.allPictures } + draft.documents.flatMap { it.document.pages } + draft.pictures
    val tokens = remember(before) { before.sumOf { it.tokens } } + draft.documents.sumOf { it.document.tokens }
    val block = models.blockFor(choice, pictures, tokens, searchesWeb)
    var showsInstructions by rememberSaveable { mutableStateOf(false) }

    // Text that did not come from the keyboard gets the cursor at its end.
    var field by remember { mutableStateOf(TextFieldValue()) }
    if (field.text != draft.text) field = TextFieldValue(draft.text, TextRange(draft.text.length))
    val focus = remember { FocusRequester() }
    LaunchedEffect(editing?.question?.id) { if (editing != null) focus.requestFocus() }

    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp), LocalChatColors.current.composer, shadowElevation = 3.dp) {
        Column {
            if (editing != null) EditingBar(model::stopEditing)
            if (draft.pictures.isNotEmpty()) {
                DraftPictures(draft.pictures, onRemove = { model.draft = draft.copy(pictures = draft.pictures - it) })
            }
            if (draft.documents.isNotEmpty() || model.isReading) {
                DraftDocuments(
                    draft.documents,
                    model.isReading,
                    onRemove = { model.draft = draft.copy(documents = draft.documents - it) },
                    onAsImages = model::readAgain,
                )
            }
            val problem = when (block) {
                SendBlock.TOO_MANY_IMAGES -> stringResource(R.string.chat_images_full)
                SendBlock.BLIND -> stringResource(R.string.chat_blind, models.nameOf(choice))
                SendBlock.NO_SEARCH -> stringResource(R.string.chat_no_search, models.nameOf(choice))
                SendBlock.TOO_LONG -> stringResource(R.string.chat_too_long, formatTokens(tokens), models.nameOf(choice))
                null -> when (model.attachProblem) {
                    AttachProblem.IMAGE_UNREADABLE -> stringResource(R.string.images_unreadable)
                    AttachProblem.TOO_MANY_IMAGES -> stringResource(R.string.images_too_many, MAX_PICTURES)
                    AttachProblem.DOCUMENT_UNREADABLE -> stringResource(R.string.document_unreadable)
                    AttachProblem.DOCUMENT_TOO_LARGE -> stringResource(R.string.document_too_large)
                    null -> null
                }
            }
            if (problem != null) {
                Text(
                    problem,
                    Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            TextField(
                value = field,
                onValueChange = {
                    field = it
                    model.draft = model.draft.copy(text = it.text)
                },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text(stringResource(R.string.chat_message)) },
                maxLines = 6,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
            Row(
                Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AddButton(
                    onChooseImages, onChooseDocuments, searchesWeb, onSearchWeb = model::searchWeb,
                    onInstructions = { showsInstructions = true },
                )
                Box(Modifier.weight(1f)) {
                    ChoiceBar(
                        lists = models,
                        choice = choice,
                        recent = model.recentModels,
                        needsSight = pictures.isNotEmpty(),
                        searchesWeb = searchesWeb,
                        onStopSearching = { model.searchWeb(false) },
                        instructions = instructions,
                        onOpen = model::loadRecentModels,
                        onChoose = model::choose,
                        onReload = model::loadModels,
                        onInstructions = { showsInstructions = true },
                    )
                }
                SendButton(isReplying, canSend = !draft.isEmpty && block == null && !model.isReading, model::send, model::stop)
            }
        }
    }
    if (showsInstructions) InstructionsSheet(model, instructions, onDismiss = { showsInstructions = false })
}

/** Why a request cannot be sent. */
enum class SendBlock { BLIND, TOO_MANY_IMAGES, NO_SEARCH, TOO_LONG }

/** [tokens] is a rough guess for all the text that goes along. */
fun Map<ProviderId, ModelList>.blockFor(
    choice: ModelChoice, pictures: List<Picture>, tokens: Int = 0, searchesWeb: Boolean = false,
): SendBlock? {
    // Without a list of models, nobody knows. The provider then has the last word.
    val model = this[choice.provider].find(choice.model)
    val room = model?.contextLength
    return when {
        pictures.sumOf { it.jpeg.size.toLong() } > MAX_PICTURE_BYTES -> SendBlock.TOO_MANY_IMAGES
        pictures.isNotEmpty() && model?.seesPictures == false -> SendBlock.BLIND
        searchesWeb && model?.canSearch == false -> SendBlock.NO_SEARCH
        // Only when it is far too long, because the guess can be wrong.
        room != null && tokens * 0.7 > room -> SendBlock.TOO_LONG
        else -> null
    }
}

private fun Map<ProviderId, ModelList>.nameOf(choice: ModelChoice) =
    shortModelName(this[choice.provider].find(choice.model)?.name ?: choice.model)

/** About how much of a request this message takes, without its images. */
val ChatMessage.tokens: Int get() = roughTokens(text) + documents.sumOf { it.tokens }

/** Every request carries all images of the chat. With more than this, the phone could run out of memory. */
private const val MAX_PICTURE_BYTES = 40_000_000L

@Composable
private fun EditingBar(onCancel: () -> Unit) {
    Row(Modifier.padding(start = 18.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_edit), contentDescription = null, Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.chat_editing),
            Modifier.weight(1f).padding(start = 8.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        IconButton(onCancel, IconButtonDefaults.shapes()) {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.chat_editing_cancel), Modifier.size(20.dp))
        }
    }
}

@Composable
private fun AddButton(
    onImages: () -> Unit,
    onDocuments: () -> Unit,
    searchesWeb: Boolean,
    onSearchWeb: (Boolean) -> Unit,
    onInstructions: () -> Unit,
) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        FilledTonalIconButton(
            onClick = { isOpen = true },
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(36.dp),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = LocalChatColors.current.chip,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
        ) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.chat_add), Modifier.size(20.dp)) }
        DropdownMenu(isOpen, onDismissRequest = { isOpen = false }, shape = RoundedCornerShape(20.dp)) {
            fun choosing(work: () -> Unit) = {
                isOpen = false
                work()
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.images_add)) },
                onClick = choosing(onImages),
                leadingIcon = { Icon(painterResource(R.drawable.ic_image), contentDescription = null) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.document_add)) },
                onClick = choosing(onDocuments),
                leadingIcon = { Icon(painterResource(R.drawable.ic_document), contentDescription = null) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.web_search)) },
                onClick = choosing { onSearchWeb(!searchesWeb) },
                modifier = Modifier.semantics { toggleableState = ToggleableState(searchesWeb) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_web), contentDescription = null) },
                trailingIcon = if (searchesWeb) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null) }) else null,
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.instructions_title)) },
                onClick = choosing(onInstructions),
                leadingIcon = { Icon(painterResource(R.drawable.ic_instructions), contentDescription = null) },
            )
        }
    }
}

/** Round for sending and square for stopping. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SendButton(isReplying: Boolean, canSend: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    FilledIconButton(
        onClick = if (isReplying) onStop else onSend,
        shapes = IconButtonDefaults.shapes(
            shape = if (isReplying) RoundedCornerShape(14.dp) else CircleShape,
            pressedShape = RoundedCornerShape(10.dp),
        ),
        modifier = Modifier.size(48.dp),
        enabled = isReplying || canSend,
    ) {
        if (isReplying) {
            Icon(painterResource(R.drawable.ic_stop), stringResource(R.string.chat_stop))
        } else {
            Icon(painterResource(R.drawable.ic_send), stringResource(R.string.chat_send))
        }
    }
}
