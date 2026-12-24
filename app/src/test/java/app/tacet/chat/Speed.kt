package app.tacet.chat

import org.junit.Assert.assertTrue

/**
 * Fails when [work] takes longer than [limitMs] three times in a row. Text that makes a parser slow does so every time, but a
 * busy computer does not.
 */
internal fun assertQuick(limitMs: Long, name: String, work: () -> Unit) {
    val times = mutableListOf<Long>()
    do {
        val start = System.nanoTime()
        work()
        times += (System.nanoTime() - start) / 1_000_000
    } while (times.last() >= limitMs && times.size < 3)
    assertTrue("$times ms for $name", times.last() < limitMs)
}
