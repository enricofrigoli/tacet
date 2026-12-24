package app.tacet.chat.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.tacet.chat.chat.StoreException
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.spending.KeyWatch
import app.tacet.chat.spending.UsageLog
import app.tacet.chat.spending.UsageSum
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.launch

class UsageViewModel(private val log: UsageLog, private val watch: KeyWatch) : ViewModel() {

    val report = watch.report
    val problem = watch.problem

    /** The provider that the second usage page is about. */
    var provider by mutableStateOf(ProviderId.OPENROUTER)

    var month: YearMonth by mutableStateOf(YearMonth.now())
        private set

    /** What was used in [month]. Null until it is loaded. */
    var sums by mutableStateOf<List<UsageSum>?>(null)
        private set

    /** The month of the first reply in the log. */
    private var first by mutableStateOf<YearMonth?>(null)

    val hasEarlier get() = first?.let { it < month } == true
    val hasLater get() = month < YearMonth.now()

    fun openThisMonth() = show(YearMonth.now())

    fun show(month: YearMonth) {
        this.month = month
        viewModelScope.launch {
            val zone = ZoneId.systemDefault()
            fun startOf(month: YearMonth) = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val loaded = try {
                first = log.firstUse()?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(zone)) }
                log.sums(startOf(month), startOf(month.plusMonths(1)))
            } catch (_: StoreException) {
                // The chat screen says that the phone cannot read or save anything.
                emptyList()
            }
            // The user can be faster than the database.
            if (month == this@UsageViewModel.month) sums = loaded
        }
    }

    fun check() {
        viewModelScope.launch {
            watch.check()
            // The check can add the cost of a stopped reply.
            show(month)
        }
    }

    fun checkIfOld() {
        viewModelScope.launch { watch.checkIfOld() }
    }
}
