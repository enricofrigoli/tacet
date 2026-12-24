package app.tacet.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.provider.ProviderId
import java.time.ZoneId

/** Everything the app knows about one reply apart from its text. */
@Composable
fun ReplyDetails(message: ChatMessage, onDismiss: () -> Unit) {
    val receipt = message.receipt ?: return
    val timing = message.timing
    val provider = message.provider ?: ProviderId.OPENROUTER
    InfoDialog(message.model?.let { shortModelName(it) } ?: stringResource(R.string.details_title), onDismiss) {
        Fact(R.string.details_provider, provider.displayName)
        receipt.servedBy?.takeIf { it != provider.displayName }?.let { Fact(R.string.details_served_by, it) }
        if (timing != null) {
            Fact(R.string.details_sent, formatMoment(timing.sentAt, ZoneId.systemDefault(), currentLocale()))
            Fact(R.string.details_took, formatDuration(timing.durationMs))
            Fact(R.string.details_effort, effortName(timing.effort))
        }
        receipt.tokensIn?.let { Fact(R.string.details_tokens_in, formatNumber(it)) }
        receipt.tokensOut?.let { Fact(R.string.details_tokens_out, formatNumber(it)) }
        receipt.tokensThinking?.let { Fact(R.string.details_tokens_thinking, formatNumber(it)) }
        val cost = receipt.cost?.let { formatCost(it) } ?: stringResource(R.string.details_cost_unknown)
        Fact(R.string.details_cost, if (receipt.isEstimate) stringResource(R.string.receipt_estimate, cost) else cost)
    }
}

@Composable
private fun Fact(name: Int, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(name), Modifier.weight(1f))
        Text(value, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End)
    }
}
