package tv.own.owntv.core.account

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceNewsTest {
    private val day = 24 * 3600_000L

    @Test fun `the first look has no news`() {
        assertEquals(emptyList<String>(), SourceNews.fresh(listOf(SourceNews.Item("A")), emptySet(), 0L))
    }

    @Test fun `only unseen names that are not old pages`() {
        val seen = setOf(SourceNews.key("Old"))
        val items = listOf(
            SourceNews.Item("old "), SourceNews.Item("New"), SourceNews.Item("Fetched late", 1L),
            SourceNews.Item("Fresh", 10 * day), SourceNews.Item("New"),
        )
        assertEquals(listOf("New", "Fresh"), SourceNews.fresh(items, seen, 10 * day))
    }
}
