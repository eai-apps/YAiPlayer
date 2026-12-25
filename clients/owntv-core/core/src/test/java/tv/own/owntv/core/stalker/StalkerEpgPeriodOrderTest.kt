package tv.own.owntv.core.stalker

import org.junit.Assert.assertEquals
import org.junit.Test

class StalkerEpgPeriodOrderTest {
    @Test fun `the period that worked last time is asked first and none is lost`() {
        assertEquals(StalkerEpgLoader.PERIODS, StalkerEpgLoader.periodOrder(null))
        assertEquals(StalkerEpgLoader.PERIODS, StalkerEpgLoader.periodOrder(5))
        val order = StalkerEpgLoader.periodOrder(168)
        assertEquals(168, order.first())
        assertEquals(StalkerEpgLoader.PERIODS.sorted(), order.sorted())
    }
}
