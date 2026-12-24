package app.tacet.chat.provider.direct

import app.tacet.chat.provider.SearchReports
import app.tacet.chat.provider.WebStep
import app.tacet.chat.provider.WebStep.Kind
import app.tacet.chat.provider.objectAt
import app.tacet.chat.provider.objectsAt
import app.tacet.chat.provider.parse
import app.tacet.chat.provider.text

/** Tinfoil writes `<tinfoil-event>{...}</tinfoil-event>` into the text, on a line of its own. It can be split anywhere. */
internal class TinfoilReports : SearchReports {
    private var waiting = ""
    private var isAfterReport = false

    override fun read(text: String, isLast: Boolean): Pair<String, List<WebStep>> {
        waiting += text
        val clean = StringBuilder()
        val steps = mutableListOf<WebStep>()
        while (true) {
            if (isAfterReport && waiting.isNotEmpty()) {
                waiting = waiting.removePrefix("\n")
                isAfterReport = false
            }
            val start = waiting.indexOf(START)
            if (start < 0) {
                val held = if (isLast) 0 else maxOf(sharedWith("\n$START"), sharedWith(START))
                clean.append(waiting.dropLast(held))
                waiting = waiting.takeLast(held)
                break
            }
            clean.append(waiting.take(start).removeSuffix("\n"))
            waiting = waiting.drop(start)
            val end = waiting.indexOf(END)
            if (end < 0) {
                // Something that never ends is not shown and must not grow without a limit.
                if (isLast || waiting.length > MAX_REPORT) waiting = ""
                break
            }
            steps += stepsIn(waiting.substring(START.length, end))
            waiting = waiting.drop(end + END.length)
            isAfterReport = true
        }
        return clean.toString() to steps
    }

    /** How many letters at the end of [waiting] could be the start of [mark]. */
    private fun sharedWith(mark: String): Int =
        (minOf(mark.length - 1, waiting.length) downTo 1).firstOrNull { waiting.endsWith(mark.take(it)) } ?: 0

    private fun stepsIn(report: String): List<WebStep> {
        val call = parse(report)?.takeIf { it.text("type") == "tinfoil.web_search_call" } ?: return emptyList()
        if (call.text("status") != "in_progress") {
            return call.objectsAt("sources").orEmpty().mapNotNull { WebStep.of(Kind.FOUND, it.text("url"), it.text("title")) }
        }
        val action = call.objectAt("action")
        val step = when (action?.text("type")) {
            "search" -> WebStep.of(Kind.SEARCH, action.text("query"))
            "open_page" -> WebStep.of(Kind.OPEN, action.text("url"))
            else -> null
        }
        return listOfNotNull(step)
    }

    private companion object {
        const val START = "<tinfoil-event>"
        const val END = "</tinfoil-event>"
        const val MAX_REPORT = 200_000
    }
}
