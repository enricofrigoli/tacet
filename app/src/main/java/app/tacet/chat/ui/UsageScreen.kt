package app.tacet.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tacet.chat.R
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.spending.Comparison
import app.tacet.chat.spending.KeyReport
import app.tacet.chat.spending.UsageSum

/** What everything cost in a month. [unknown] is what the OpenRouter key spent elsewhere, if that needs a warning. */
@Composable
fun UsageScreen(
    model: UsageViewModel,
    keys: Set<ProviderId>,
    unknown: Double,
    onBack: () -> Unit,
    onOpen: (ProviderId) -> Unit,
) {
    LaunchedEffect(Unit) { model.openThisMonth() }
    val byProvider = model.sums?.groupBy { it.provider }
    PageFrame(stringResource(R.string.usage_title), onBack) {
        MonthCard(model, model.sums)
        if (unknown > 0) {
            Column(Modifier.padding(top = 16.dp)) {
                Notice(stringResource(R.string.usage_unknown_short, formatAmount(unknown)), Modifier.clickable { onOpen(ProviderId.OPENROUTER) })
            }
        }
        if (byProvider != null) {
            Group(stringResource(R.string.usage_providers)) {
                for (provider in ProviderId.entries.filter { it in keys || it in byProvider }) {
                    val sums = byProvider[provider].orEmpty()
                    row {
                        Entry(
                            R.drawable.ic_usage, Accent.PRIMARY, provider.displayName, repliesIn(sums),
                            Modifier.clickable { onOpen(provider) },
                            trailing = { Text(costOf(sums), style = MaterialTheme.typography.titleMedium) },
                        )
                    }
                }
            }
        }
    }
}

/** What one provider cost in a month, and for OpenRouter whether the key was used elsewhere, too. */
@Composable
fun ProviderUsageScreen(
    model: UsageViewModel,
    hasKey: Boolean,
    unknown: Double,
    onBack: () -> Unit,
    onKnown: (KeyReport) -> Unit,
    onReplaceKey: () -> Unit,
) {
    val provider = model.provider
    val report by model.report.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val sums = model.sums?.filter { it.provider == provider }
    val browser = LocalUriHandler.current
    val canCompare = provider == ProviderId.OPENROUTER && hasKey
    if (canCompare) LaunchedEffect(Unit) { model.check() }

    PageFrame(provider.displayName, onBack) {
        MonthCard(model, sums)
        if (canCompare) {
            report?.let { KeyTotals(it, unknown, onKnown = { onKnown(it) }, onReplaceKey) }
            problem?.let { Column(Modifier.padding(top = 16.dp)) { ProblemText(it, provider) } }
        }
        if (!sums.isNullOrEmpty()) {
            Group(stringResource(R.string.usage_models)) {
                for (sum in sums.sortedByDescending { it.cost }) row { ModelUse(sum) }
            }
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), Arrangement.spacedBy(8.dp)) {
            val withoutCost = sums.orEmpty().sumOf { it.withoutCost }
            if (withoutCost > 0) SmallNote(pluralStringResource(R.plurals.usage_without_cost, withoutCost, withoutCost))
            if (sums.orEmpty().any { it.isEstimate }) SmallNote(stringResource(R.string.usage_estimate, provider.displayName))
        }
        TextButton(
            onClick = {
                try {
                    browser.openUri(provider.usagePage)
                } catch (_: IllegalArgumentException) {
                    // There is no browser on this phone.
                }
            },
            modifier = Modifier.padding(horizontal = 4.dp),
        ) { Text(stringResource(R.string.usage_open_page, provider.site)) }
    }
}

/** The total of a month, with arrows to the months before and after. */
@Composable
private fun MonthCard(model: UsageViewModel, sums: List<UsageSum>?) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp), MaterialTheme.colorScheme.forChat().card) {
        Column(Modifier.padding(8.dp, 8.dp, 8.dp, 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Arrow(R.string.usage_earlier, turn = 90f, model.hasEarlier) { model.show(model.month.minusMonths(1)) }
                Text(
                    formatMonth(model.month, currentLocale()),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Arrow(R.string.usage_later, turn = -90f, model.hasLater) { model.show(model.month.plusMonths(1)) }
            }
            // The empty text keeps the height while the numbers are loaded.
            Text(
                sums?.let { costOf(it) }.orEmpty(),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            SmallNote(sums?.let { repliesIn(it) }.orEmpty())
        }
    }
}

@Composable
private fun Arrow(description: Int, turn: Float, isEnabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick, IconButtonDefaults.shapes(), enabled = isEnabled) {
        Icon(painterResource(R.drawable.ic_expand), stringResource(description), Modifier.rotate(turn))
    }
}

@Composable
private fun ModelUse(sum: UsageSum) {
    Row(
        Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(shortModelName(sum.model), style = MaterialTheme.typography.titleMedium)
            val tokens = stringResource(R.string.usage_tokens, formatTokens(sum.tokensIn), formatTokens(sum.tokensOut))
            SmallNote("${repliesIn(listOf(sum))} · $tokens")
        }
        Text(costOf(listOf(sum)), style = MaterialTheme.typography.titleMedium)
    }
}

/** OpenRouter's own totals for the key next to what this app has sent. */
@Composable
private fun KeyTotals(report: KeyReport, unknown: Double, onKnown: () -> Unit, onReplaceKey: () -> Unit) {
    var showsInfo by remember { mutableStateOf(false) }
    val periods = listOf(
        R.string.usage_today to report.today,
        R.string.usage_this_week to report.thisWeek,
        R.string.usage_this_month to report.thisMonth,
    )
    val hasGap = periods.any { it.second.unknown > 0 }
    if (unknown > 0) {
        Column(Modifier.padding(top = 16.dp)) {
            Notice(stringResource(R.string.usage_unknown, formatAmount(unknown), ProviderId.OPENROUTER.site)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TonalButton(stringResource(R.string.usage_known), onKnown)
                    TextButton(onReplaceKey, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) {
                        Text(stringResource(R.string.usage_replace_key))
                    }
                }
            }
        }
    }
    Group(stringResource(R.string.usage_key, report.keyEnding)) {
        row {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Amounts(
                        "", stringResource(R.string.usage_whole_key), stringResource(R.string.usage_this_app),
                        stringResource(R.string.usage_elsewhere).takeIf { hasGap }, isHeader = true,
                    )
                }
                for ((name, period) in periods) Row { Compared(stringResource(name), period, hasGap, isWarning = unknown > 0) }
            }
        }
        row {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { KeyLimits(report.status, ProviderId.OPENROUTER) }
                InfoButton(stringResource(R.string.usage_key_info_title), onClick = { showsInfo = true })
            }
        }
    }
    if (showsInfo) {
        InfoDialog(stringResource(R.string.usage_key_info_title), onDismiss = { showsInfo = false }) {
            Text(stringResource(R.string.usage_key_info))
        }
    }
}

@Composable
private fun RowScope.Compared(name: String, period: Comparison, hasGap: Boolean, isWarning: Boolean) = Amounts(
    name, formatCost(period.total), formatCost(period.byApp),
    when {
        !hasGap -> null
        period.unknown == 0.0 -> "–"
        period.unknown < 0.01 -> formatCost(period.unknown)
        else -> formatAmount(period.unknown)
    },
    isWarning = isWarning && period.unknown > 0,
)

@Composable
private fun RowScope.Amounts(
    name: String,
    total: String,
    byApp: String,
    elsewhere: String?,
    isHeader: Boolean = false,
    isWarning: Boolean = false,
) {
    val style = with(MaterialTheme.typography) { if (isHeader) labelMedium else bodyMedium }
    val color = if (isHeader) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Text(name, Modifier.weight(1.1f), style = style)
    Text(total, Modifier.weight(1f), color, style = style, textAlign = TextAlign.End)
    Text(byApp, Modifier.weight(1f), color, style = style, textAlign = TextAlign.End)
    if (elsewhere != null) {
        val important = if (isWarning) MaterialTheme.colorScheme.error else color
        Text(elsewhere, Modifier.weight(1f), important, style = style, textAlign = TextAlign.End)
    }
}

/** A total is an estimate as soon as a part of it is one. */
@Composable
private fun costOf(sums: List<UsageSum>): String {
    val cost = formatCost(sums.sumOf { it.cost })
    return if (sums.any { it.isEstimate }) stringResource(R.string.receipt_estimate, cost) else cost
}

@Composable
private fun repliesIn(sums: List<UsageSum>): String {
    val count = sums.sumOf { it.replies }
    return pluralStringResource(R.plurals.usage_replies, count, count)
}
