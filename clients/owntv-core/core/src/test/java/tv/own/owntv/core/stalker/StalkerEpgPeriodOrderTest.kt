package tv.own.owntv.core.stalker

import org.junit.Assert.assertEquals
import org.junit.Test

class StalkerEpgPeriodOrderTest {
    @Test fun `a longer guide is asked for only when it can arrive`() {
        // The owner's portal 25.12: about 28 MB for 10 hours, so 72 hours run past every limit and a day fits.
        fun mb(hours: Long) = StalkerEpgLoader.expectedBytes(28_000_000, 10, hours) / 1_000_000
        assertEquals(listOf(168L, 72L, 48L), listOf(168L, 72L, 48L, 24L).filter { mb(it) > StalkerEpgLoader.MAX_LONGER_MB })
    }

    @Test fun `a portal that counts in hours is asked for as many as fit`() {
        assertEquals(28, StalkerEpgLoader.fittingHours(28_000_000, 10)) // 80 MB at 2.8 MB an hour
        assertEquals(null, StalkerEpgLoader.fittingHours(75_000_000, 10)) // hardly more than there is
        assertEquals(28, StalkerEpgLoader.periodOrder(28).first())
    }

    @Test fun `the reason in the log names no address`() {
        val why = tv.own.owntv.core.util.GuideTrace.why(java.io.IOException("Failed to connect to portal.example.org/10.0.0.1:80"))
        assertEquals("IOException Failed to connect to …", why)
    }

    @Test fun `the period that worked last time is asked first and none is lost`() {
        assertEquals(StalkerEpgLoader.PERIODS, StalkerEpgLoader.periodOrder(null))
        assertEquals(StalkerEpgLoader.PERIODS, StalkerEpgLoader.periodOrder(5))
        val order = StalkerEpgLoader.periodOrder(168)
        assertEquals(168, order.first())
        assertEquals(StalkerEpgLoader.PERIODS.sorted(), order.sorted())
    }
}
