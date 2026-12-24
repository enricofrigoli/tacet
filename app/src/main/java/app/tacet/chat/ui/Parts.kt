@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.tacet.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import java.util.Locale

/** The three colours that mark things apart. Each has its own shape too, so colour is never the only difference. */
enum class Accent { PRIMARY, SECONDARY, TERTIARY }

/** A page with a large title and a way back, for everything except chats and the key screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageFrame(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val colors = MaterialTheme.colorScheme.forChat()
    val background = colors.background
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        containerColor = background,
        topBar = {
            LargeFlexibleTopAppBar(
                navigationIcon = {
                    FilledTonalIconButton(
                        onClick = onBack,
                        shapes = IconButtonDefaults.shapes(),
                        modifier = Modifier.padding(horizontal = 8.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(colors.composer),
                    ) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                },
                title = { Text(title, fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = background, scrolledContainerColor = background),
                scrollBehavior = scroll,
            )
        },
    ) { padding ->
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(padding).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            content = content,
        )
    }
}

/** An icon on a small coloured shape. */
@Composable
fun IconBadge(icon: Int, accent: Accent, size: Dp = 40.dp) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (accent) {
        Accent.PRIMARY -> colors.primaryContainer to colors.onPrimaryContainer
        Accent.SECONDARY -> colors.secondaryContainer to colors.onSecondaryContainer
        Accent.TERTIARY -> colors.tertiaryContainer to colors.onTertiaryContainer
    }
    val shape = when (accent) {
        Accent.PRIMARY -> MaterialShapes.Cookie9Sided
        Accent.SECONDARY -> MaterialShapes.Cookie4Sided
        Accent.TERTIARY -> MaterialShapes.Clover4Leaf
    }
    Box(Modifier.size(size).clip(shape.toShape()).background(container), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(size * 0.5f), tint = content)
    }
}

/** The picture and the first words of a screen that has little else to show. */
@Composable
fun Hero(icon: Int, title: String, accent: Accent, note: String? = null) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconBadge(icon, accent, size = 128.dp)
        Text(
            title,
            Modifier.padding(top = 12.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        if (note != null) {
            Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** One even colour behind [content]. */
@Composable
fun Backdrop(color: Color = MaterialTheme.colorScheme.forChat().background, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(color)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content)
    }
}

/** Dates follow the phone's language, also when it changes while the app is open. */
@Composable
fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

/** The rows of a [Group]. */
class GroupScope {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    fun row(content: @Composable () -> Unit) {
        rows += content
    }
}

/** Rows that belong together: one card, cut into segments. */
@Composable
fun Group(title: String?, modifier: Modifier = Modifier, build: GroupScope.() -> Unit) {
    val rows = GroupScope().apply(build).rows
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (title != null) SectionTitle(title)
        rows.forEachIndexed { i, row ->
            Surface(
                color = MaterialTheme.colorScheme.forChat().card,
                shape = segmentShape(isFirst = i == 0, isLast = i == rows.lastIndex),
                modifier = Modifier.fillMaxWidth(),
                content = row,
            )
        }
    }
}

fun segmentShape(isFirst: Boolean, isLast: Boolean): Shape {
    val top = if (isFirst) 24.dp else 6.dp
    val bottom = if (isLast) 24.dp else 6.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
fun SectionTitle(title: String) {
    Text(
        title,
        Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** One entry of a [Group]. [below] is for buttons and choices that need the whole width. */
@Composable
fun Entry(
    icon: Int,
    accent: Accent,
    title: String,
    note: String? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (note != null) SmallNote(note)
            }
            trailing?.invoke()
        }
        below?.invoke()
    }
}

@Composable
fun SwitchEntry(
    icon: Int,
    accent: Accent,
    title: String,
    note: String,
    isOn: Boolean,
    isEnabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Entry(
        icon, accent, title, note,
        Modifier.toggleable(isOn, enabled = isEnabled, role = Role.Switch, onValueChange = onChange),
        trailing = {
            Switch(
                checked = isOn,
                onCheckedChange = null,
                enabled = isEnabled,
                thumbContent = if (isOn) {
                    { Icon(painterResource(R.drawable.ic_check), contentDescription = null, Modifier.size(16.dp)) }
                } else {
                    null
                },
            )
        },
    )
}

/** A few short options next to each other, of which exactly one is chosen. */
@Composable
fun <T> Choices(options: List<T>, chosen: T, label: @Composable (T) -> String, onChoose: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, option ->
            ToggleButton(
                checked = option == chosen,
                onCheckedChange = { onChoose(option) },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) { Text(label(option), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Like [Choices], for options that can need more than one row. */
@Composable
fun <T> WrappingChoices(
    options: List<T>,
    chosen: T,
    label: @Composable (T) -> String,
    onChoose: (T) -> Unit,
    alignment: Alignment.Horizontal = Alignment.Start,
) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, alignment),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (option in options) {
            ToggleButton(
                checked = option == chosen,
                onCheckedChange = { onChoose(option) },
                modifier = Modifier.semantics { role = Role.RadioButton },
                colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.forChat().card),
            ) { Text(label(option)) }
        }
    }
}

/** The most important action of a screen. */
@Composable
fun BigButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    isEnabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        modifier = modifier.heightIn(min = 56.dp),
        enabled = isEnabled,
    ) {
        ProvideTextStyle(MaterialTheme.typography.titleMedium) { ButtonLabel(text, icon) }
    }
}

@Composable
fun TonalButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Int? = null, isEnabled: Boolean = true) {
    FilledTonalButton(onClick = onClick, shapes = ButtonDefaults.shapes(), modifier = modifier, enabled = isEnabled) {
        ButtonLabel(text, icon)
    }
}

/** For actions that delete something. They all ask first. */
@Composable
fun DangerButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(colors.errorContainer, colors.onErrorContainer),
    ) { ButtonLabel(text, null) }
}

@Composable
private fun ButtonLabel(text: String, icon: Int?) {
    if (icon != null) {
        Icon(painterResource(icon), contentDescription = null, Modifier.padding(end = 8.dp).size(18.dp))
    }
    Text(text)
}

@Composable
fun SmallNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Opens an explanation. */
@Composable
fun InfoButton(description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, shapes = IconButtonDefaults.shapes()) {
        Icon(painterResource(R.drawable.ic_help), description, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What a sheet is about. */
@Composable
fun SheetTitle(title: String, note: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        SmallNote(note)
    }
}

@Composable
fun SearchField(search: String, hint: String, modifier: Modifier = Modifier, onSearch: (String) -> Unit) {
    TextField(
        value = search,
        onValueChange = onSearch,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(hint) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = if (search.isEmpty()) {
            null
        } else {
            { IconButton({ onSearch("") }, IconButtonDefaults.shapes()) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.search_clear)) } }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.forChat().card,
            unfocusedContainerColor = MaterialTheme.colorScheme.forChat().card,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}
