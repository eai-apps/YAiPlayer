package tv.own.owntv.core.account

import org.junit.Assert.assertEquals
import org.junit.Test

class UserRemovalsTest {
    private fun link(localId: Long, rev: Int) = AccountStore.SourceLink(localId, rev, "f", "p1")

    @Test
    fun `only a playlist the account knows is remembered`() {
        val links = mapOf("a" to link(1, 5), "b" to link(2, 0), "c" to link(3, 7))
        assertEquals(setOf("a"), UserRemovals.recordsOf(links, 1))
        assertEquals(emptySet<String>(), UserRemovals.recordsOf(links, 2))
        assertEquals(emptySet<String>(), UserRemovals.recordsOf(links, 9))
    }

    @Test
    fun `a removal the server took is forgotten`() {
        assertEquals(setOf("a"), UserRemovals.stillPending(setOf("a", "b"), mapOf("a" to link(1, 5))))
    }
}
