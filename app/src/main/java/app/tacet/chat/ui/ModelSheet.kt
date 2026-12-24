package app.tacet.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.chat.ModelChoice
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.ModelInfo
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.ProviderId

/** Chooses the model and how long it thinks, for the open chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(
    lists: Map<ProviderId, ModelList>,
    choice: ModelChoice,
    recent: List<ModelChoice>,
    /** Whether the chat has images, so that only some models can go on with it. */
    needsSight: Boolean,
    searchesWeb: Boolean,
    onChoose: (ModelChoice) -> Unit,
    onReload: () -> Unit,
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    // Starts with the provider of this chat. Looking at another one does not change the chat.
    var shown by remember { mutableStateOf(choice.provider) }
    val list = lists[shown]
    fun ModelInfo.isUsable() = (seesPictures || !needsSight) && (canSearch || !searchesWeb)
    val found = remember(list, search, needsSight, searchesWeb) {
        (list as? ModelList.Loaded)?.models.orEmpty().filter { it.isUsable() && it.matches(search) }
    }
    val used = remember(lists, recent, needsSight, searchesWeb) {
        recent.mapNotNull { lists[it.provider].find(it.model) }.filter { it.isUsable() }.take(5)
    }

    fun choose(model: ModelInfo) =
        onChoose(ModelChoice(model.provider, model.id, choice.effort.takeIf { it in model.efforts }))

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.forChat().background,
    ) {
        LazyColumn(Modifier.fillMaxHeight(0.92f).padding(horizontal = 16.dp)) {
            item { Efforts(lists[choice.provider], choice, onChoose) }
            if (used.isNotEmpty()) section(R.string.model_recent, "recent", used, choice, isMixed = true, ::choose)
            item {
                Column(Modifier.padding(top = 28.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Sources(lists.keys, shown) { shown = it }
                    if (needsSight) SmallNote(stringResource(R.string.model_only_sight))
                    if (searchesWeb) SmallNote(stringResource(searchNote(shown)))
                    SearchField(search, stringResource(R.string.model_search)) { search = it }
                }
            }
            when {
                list == null -> item { Warning(stringResource(R.string.model_no_provider, shown.displayName)) }
                list == ModelList.Loading -> item { LoadingModels() }
                list is ModelList.Failed -> item {
                    ProblemText(list.problem, shown)
                    TonalButton(
                        stringResource(R.string.model_reload), onReload, Modifier.padding(top = 12.dp), R.drawable.ic_refresh,
                    )
                }
                found.isEmpty() -> item { Text(stringResource(R.string.model_none), Modifier.padding(vertical = 16.dp)) }
                else -> section(title = null, "all", found, choice, isMixed = false, ::choose)
            }
        }
    }
}

/** What a search costs, because the providers differ a lot. */
private fun searchNote(provider: ProviderId) = when (provider) {
    ProviderId.OPENROUTER -> R.string.model_search_openrouter
    ProviderId.TINFOIL -> R.string.model_search_tinfoil
    ProviderId.ANTHROPIC, ProviderId.OPENAI -> R.string.model_search_none
}

/** Says whose models the list shows. */
@Composable
private fun Sources(providers: Set<ProviderId>, shown: ProviderId, onShow: (ProviderId) -> Unit) {
    val note = when (shown) {
        ProviderId.OPENROUTER, ProviderId.TINFOIL -> R.string.model_note
        ProviderId.ANTHROPIC, ProviderId.OPENAI -> R.string.model_note_estimate
    }
    SheetTitle(stringResource(R.string.model_title), stringResource(note))
    if (providers.size > 1) WrappingChoices(providers.toList(), shown, label = { it.displayName }, onShow)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LoadingModels() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LoadingIndicator(Modifier.size(64.dp))
        SmallNote(stringResource(R.string.model_loading))
    }
}

private fun ModelInfo.matches(search: String) =
    search.trim().split(' ').all { name.contains(it, ignoreCase = true) || id.contains(it, ignoreCase = true) }

private fun LazyListScope.section(
    title: Int?,
    key: String,
    models: List<ModelInfo>,
    choice: ModelChoice,
    /** Whether the models come from different providers, so that each has to say from which. */
    isMixed: Boolean,
    onChoose: (ModelInfo) -> Unit,
) {
    if (title != null) item(key) { SectionTitle(stringResource(title)) }
    itemsIndexed(models, key = { _, model -> "$key ${model.provider} ${model.id}" }) { i, model ->
        val isChosen = model.provider == choice.provider && model.id == choice.model
        ModelRow(model, isChosen, isMixed, segmentShape(i == 0, i == models.lastIndex)) { onChoose(model) }
    }
}

@Composable
private fun ModelRow(model: ModelInfo, isChosen: Boolean, isMixed: Boolean, shape: Shape, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp).semantics { selected = isChosen },
        shape = if (isChosen) RoundedCornerShape(24.dp) else shape,
        color = if (isChosen) colors.primaryContainer else colors.forChat().card,
        contentColor = if (isChosen) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Row(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            // OpenRouter puts the company in front of the name.
            val maker = if (model.provider == ProviderId.OPENROUTER) model.name.substringBefore(": ", "") else model.provider.displayName
            Initial(maker.ifEmpty { model.name }, isChosen)
            Column(Modifier.weight(1f)) {
                Text(shortModelName(model.name), style = MaterialTheme.typography.titleSmall)
                val price = if (model.priceIn == null || model.priceOut == null) {
                    null
                } else {
                    stringResource(R.string.model_price, formatPrice(model.priceIn), formatPrice(model.priceOut))
                }
                val context = model.contextLength?.let { stringResource(R.string.model_context, formatTokens(it)) }
                Text(
                    (if (isMixed) listOf(model.provider.displayName, price) else listOf(maker.ifEmpty { null }, price, context))
                        .filterNotNull().joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isChosen) colors.onPrimaryContainer else colors.onSurfaceVariant,
                )
            }
            if (isChosen) Icon(painterResource(R.drawable.ic_check), contentDescription = null)
        }
    }
}

/** The first letter of the company, in place of a logo that would have to be loaded from somewhere. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Initial(maker: String, isChosen: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(36.dp)
            .clip(MaterialShapes.Cookie9Sided.toShape())
            .background(if (isChosen) colors.primary else colors.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            maker.take(1).uppercase(),
            style = MaterialTheme.typography.titleSmall,
            color = if (isChosen) colors.onPrimary else colors.onSecondaryContainer,
        )
    }
}

@Composable
private fun Efforts(list: ModelList?, choice: ModelChoice, onChoose: (ModelChoice) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val model = list.find(choice.model)
        if (model == null) {
            // Without a list, nobody knows whether the model is still there.
            if (list is ModelList.Loaded) Warning(stringResource(R.string.model_gone, choice.model))
            return@Column
        }
        val note = if (model.efforts.isEmpty()) R.string.effort_none_offered else R.string.effort_note
        SheetTitle(stringResource(R.string.effort_title), stringResource(note))
        WrappingChoices(
            options = if (model.efforts.isEmpty()) emptyList() else listOf(null) + model.efforts,
            chosen = choice.effort,
            label = { effort ->
                if (effort == null && model.defaultEffort != null) {
                    stringResource(R.string.effort_default_is, effortName(model.defaultEffort))
                } else {
                    effortName(effort)
                }
            },
            onChoose = { onChoose(choice.copy(effort = it)) },
        )
    }
}

@Composable
fun effortName(effort: Effort?): String = stringResource(
    when (effort) {
        null -> R.string.effort_default
        Effort.NONE -> R.string.effort_none
        Effort.MINIMAL -> R.string.effort_minimal
        Effort.LOW -> R.string.effort_low
        Effort.MEDIUM -> R.string.effort_medium
        Effort.HIGH -> R.string.effort_high
        Effort.XHIGH -> R.string.effort_xhigh
        Effort.MAX -> R.string.effort_max
    },
)
