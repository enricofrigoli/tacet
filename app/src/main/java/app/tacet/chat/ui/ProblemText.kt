package app.tacet.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.tacet.chat.R
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.ProviderId

/** Says what went wrong and what to do next, followed by the provider's own words. */
@Composable
fun ProblemText(problem: Problem, provider: ProviderId) =
    Warning(stringResource(adviceFor(problem.kind), provider.displayName, provider.site), problem.detail)

@Composable
fun Warning(text: String, detail: String? = null) = Notice(text) {
    if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall)
}

/** Something that needs the user's attention, with room for buttons below. */
@Composable
fun Notice(text: String, modifier: Modifier = Modifier, below: @Composable () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(16.dp), colors.errorContainer, colors.onErrorContainer) {
        Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, Modifier.size(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                below()
            }
        }
    }
}

@Composable
fun ErrorText(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error)
}

private fun adviceFor(kind: Kind): Int = when (kind) {
    Kind.NO_USABLE_KEY -> R.string.problem_no_usable_key
    Kind.KEY_REJECTED -> R.string.problem_key_rejected
    Kind.OUT_OF_CREDIT -> R.string.problem_out_of_credit
    Kind.BLOCKED -> R.string.problem_blocked
    Kind.NO_ZDR_PROVIDER -> R.string.problem_no_zdr_provider
    Kind.ZDR_UNKNOWN -> R.string.problem_zdr_unknown
    Kind.MODEL_NOT_FOUND -> R.string.problem_model_not_found
    Kind.RATE_LIMITED -> R.string.problem_rate_limited
    Kind.PROVIDER_DOWN -> R.string.problem_provider_down
    Kind.UNREACHABLE -> R.string.problem_unreachable
    Kind.CONNECTION_LOST -> R.string.problem_connection_lost
    Kind.INTERRUPTED -> R.string.problem_interrupted
    Kind.DECLINED -> R.string.problem_declined
    Kind.NOT_ACCEPTED -> R.string.problem_not_accepted
    Kind.NOT_ALLOWED -> R.string.problem_not_allowed
    Kind.NOT_VERIFIED -> R.string.problem_not_verified
    Kind.MODELS_UNKNOWN -> R.string.problem_models_unknown
    Kind.UNEXPECTED -> R.string.problem_unexpected
}
