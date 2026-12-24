package app.tacet.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tacet.chat.R
import app.tacet.chat.chat.ChatSession
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    model: ChatViewModel,
    onSettings: () -> Unit,
    onUsage: () -> Unit,
    hasWarning: Boolean,
    onChooseImages: () -> Unit,
    onChooseDocuments: () -> Unit,
    onSavePdf: (Printout) -> Unit,
) {
    val chat by model.chat.collectAsStateWithLifecycle()
    val chats by model.chats.collectAsStateWithLifecycle()
    val replying by model.replying.collectAsStateWithLifecycle()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    fun closeDrawer(action: () -> Unit) {
        action()
        scope.launch { drawer.close() }
    }
    BackHandler(enabled = drawer.isOpen) { closeDrawer {} }
    // Closes the keyboard of the search.
    LaunchedEffect(drawer.targetValue) { if (drawer.targetValue == DrawerValue.Closed) focus.clearFocus() }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            HistoryDrawer(
                chats = chats,
                openChat = chat.id,
                replying = replying.mapNotNull { it.id }.toSet(),
                onNew = { closeDrawer(model::newChat) },
                onOpen = { id, message -> closeDrawer { model.open(id, message) } },
                onDelete = model::delete,
                onSettings = onSettings,
                onUsage = onUsage,
                hasWarning = hasWarning,
                search = model.search,
                found = model.found,
                onSearch = model::searchFor,
            )
        },
    ) {
        // Another chat is another screen, with its own scroll position.
        key(chat) {
            val colors = MaterialTheme.colorScheme.forChat(chat.isTemporary)
            IncognitoKeyboard(isOn = chat.isTemporary) {
                CompositionLocalProvider(LocalChatColors provides colors) {
                    Backdrop(colors.background) {
                        ChatContent(
                            model = model,
                            chat = chat,
                            isReplying = chat in replying,
                            hasWarning = hasWarning,
                            onChooseImages = onChooseImages,
                            onChooseDocuments = onChooseDocuments,
                            onSavePdf = onSavePdf,
                            onMenu = {
                                focus.clearFocus()
                                scope.launch { drawer.open() }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatContent(
    model: ChatViewModel,
    chat: ChatSession,
    isReplying: Boolean,
    hasWarning: Boolean,
    onChooseImages: () -> Unit,
    onChooseDocuments: () -> Unit,
    onSavePdf: (Printout) -> Unit,
    onMenu: () -> Unit,
) {
    val tree by chat.tree.collectAsStateWithLifecycle()
    val messages = tree.path
    val title by chat.title.collectAsStateWithLifecycle()
    val choice by chat.choice.collectAsStateWithLifecycle()
    val models by model.models.collectAsStateWithLifecycle()
    val searchesWeb by chat.searchesWeb.collectAsStateWithLifecycle()
    val saveFailed by chat.saveFailed.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = {
            ChatBar(
                title = when {
                    messages.isEmpty() -> ""
                    chat.isTemporary -> stringResource(R.string.chat_temporary)
                    else -> title?.ifEmpty { stringResource(R.string.chat_only_images) } ?: stringResource(R.string.chat_new)
                },
                hasMessages = messages.isNotEmpty(),
                hasWarning = hasWarning,
                onMenu = onMenu,
            ) {
                TemporaryButton(model, chat)
                NewChatButton(model, chat.isTemporary, isEnabled = messages.isNotEmpty())
            }
        },
        bottomBar = {
            // Covers the keyboard too, so everything here moves up with it.
            val edges = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            val background = LocalChatColors.current.background
            Column(
                (if (messages.isEmpty()) Modifier else Modifier.fade(background, isTop = false))
                    .windowInsetsPadding(edges)
                    .padding(12.dp, 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (saveFailed) Warning(stringResource(R.string.chat_not_saved))
                Composer(model, choice, isReplying, onChooseImages, onChooseDocuments)
            }
            model.toConfirm?.let { wanted ->
                LessPrivateDialog(
                    provider = wanted.provider,
                    onContinue = model::confirmChoice,
                    // A new chat would delete the temporary one.
                    onStartNew = if (chat.isTemporary) null else model::startNewWithChoice,
                    onDismiss = model::cancelChoice,
                )
            }
        },
    ) { padding ->
        if (messages.isEmpty()) {
            EmptyChat(chat.isTemporary, padding)
        } else {
            // The branch on the screen is the one that a running reply belongs to.
            val canChange = !isReplying
            // A model that cannot see the images in this chat would only answer with an error.
            val block = remember(models, choice, messages, searchesWeb) {
                models.blockFor(choice, messages.flatMap { it.allPictures }, messages.sumOf { it.tokens }, searchesWeb)
            }
            val canAsk = canChange && block == null
            val actions = MessageActions(
                onRetry = if (canAsk) model::retry else null,
                onEdit = if (canChange) model::edit else null,
                onShowVersion = if (canChange) model::showVersion else null,
                onSavePdf = { reply ->
                    val name = title.takeUnless { chat.isTemporary }
                    onSavePdf(if (reply == null) Printout(messages, title.orEmpty(), name) else Printout(listOf(reply), name = name))
                },
            )
            MessageList(messages, tree, actions, model.target, model::reachedTarget, padding)
        }
    }
}

internal val SOFT_EDGE = 16.dp

/** Messages scroll under the bars. They fade out next to a bar, and nothing shines through behind its text. */
private fun Modifier.fade(background: Color, isTop: Boolean) = drawBehind {
    val soft = SOFT_EDGE.toPx()
    drawRect(background, size = size)
    drawRect(
        brush = if (isTop) {
            Brush.verticalGradient(listOf(background, Color.Transparent), startY = size.height, endY = size.height + soft)
        } else {
            Brush.verticalGradient(listOf(Color.Transparent, background), startY = -soft, endY = 0f)
        },
        topLeft = Offset(0f, if (isTop) size.height else -soft),
        size = Size(size.width, soft),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatBar(
    title: String,
    hasMessages: Boolean,
    /** Shows a dot, because the menu leads to something that the user should see. */
    hasWarning: Boolean,
    onMenu: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val background = LocalChatColors.current.background
    CenterAlignedTopAppBar(
        modifier = if (hasMessages) Modifier.fade(background, isTop = true) else Modifier,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
            BadgedBox(
                badge = { if (hasWarning) Badge(Modifier.offset((-8).dp, 8.dp).size(10.dp)) },
                modifier = Modifier.padding(start = 8.dp),
            ) {
                FilledTonalIconButton(onMenu, shapes = IconButtonDefaults.shapes(), colors = barButtonColors()) {
                    val name = if (hasWarning) R.string.history_open_warning else R.string.history_open
                    Icon(painterResource(R.drawable.ic_menu), stringResource(name))
                }
            }
        },
        title = {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        actions = {
            Row(Modifier.padding(end = 8.dp), content = actions)
        },
    )
}

@Composable
private fun barButtonColors() = IconButtonDefaults.filledTonalIconButtonColors(
    containerColor = LocalChatColors.current.composer,
    contentColor = MaterialTheme.colorScheme.onSurface,
    disabledContainerColor = LocalChatColors.current.composer.copy(alpha = 0.5f),
)

/** Switches between the temporary chat and the saved one. A dot shows that a temporary chat is waiting. */
@Composable
private fun TemporaryButton(model: ChatViewModel, chat: ChatSession) {
    val temporary by model.temporary.collectAsStateWithLifecycle()
    val messages = temporary?.messages?.collectAsStateWithLifecycle()?.value.orEmpty()
    val isWaiting = !chat.isTemporary && messages.isNotEmpty()
    BadgedBox(
        badge = {
            if (isWaiting) Badge(Modifier.offset((-8).dp, 8.dp).size(10.dp), MaterialTheme.colorScheme.primary)
        },
    ) {
        FilledTonalIconToggleButton(
            checked = chat.isTemporary,
            onCheckedChange = model::showTemporary,
            shapes = IconButtonDefaults.toggleableShapes(),
            colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                containerColor = LocalChatColors.current.composer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                checkedContainerColor = MaterialTheme.colorScheme.secondary,
                checkedContentColor = MaterialTheme.colorScheme.onSecondary,
            ),
        ) {
            Icon(
                painterResource(R.drawable.ic_temporary),
                stringResource(if (isWaiting) R.string.chat_temporary_return else R.string.chat_temporary),
            )
        }
    }
}

/** Starts another chat of the same kind. There is only one temporary chat, so the new one replaces it. */
@Composable
private fun NewChatButton(model: ChatViewModel, isTemporary: Boolean, isEnabled: Boolean) {
    var isAsking by remember { mutableStateOf(false) }
    FilledTonalIconButton(
        onClick = { if (isTemporary) isAsking = true else model.newChat() },
        shapes = IconButtonDefaults.shapes(),
        enabled = isEnabled,
        colors = barButtonColors(),
    ) {
        Icon(
            painterResource(R.drawable.ic_add),
            stringResource(if (isTemporary) R.string.chat_temporary_new else R.string.chat_new),
        )
    }
    if (isAsking) {
        ConfirmDialog(
            title = stringResource(R.string.chat_temporary_new_title),
            note = stringResource(R.string.chat_temporary_new_note),
            confirm = stringResource(R.string.delete),
            onConfirm = {
                isAsking = false
                model.startNewTemporary()
            },
            onDismiss = { isAsking = false },
        )
    }
}

@Composable
private fun EmptyChat(isTemporary: Boolean, padding: PaddingValues) {
    // On a small screen or with the keyboard open, this scrolls.
    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        if (isTemporary) {
            val note = stringResource(R.string.chat_empty_temporary)
            Hero(R.drawable.ic_temporary, stringResource(R.string.chat_temporary), Accent.SECONDARY, note)
        } else {
            Hero(R.drawable.ic_logo, stringResource(R.string.chat_empty_title), Accent.PRIMARY)
        }
    }
}
