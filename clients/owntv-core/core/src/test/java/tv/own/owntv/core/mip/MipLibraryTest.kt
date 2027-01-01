package tv.own.owntv.core.mip

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MipLibraryTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 100 * day

    @Test fun neverLoadedIsAlwaysDue() = MipLibraryMode.entries.forEach { assertTrue(MipLibrary.due(it, null, now)) }

    @Test fun daily() = assertTrue(MipLibrary.due(MipLibraryMode.DAILY, now - 1000, now))

    @Test fun weekly() {
        assertFalse(MipLibrary.due(MipLibraryMode.WEEKLY, now - 6 * day, now))
        assertTrue(MipLibrary.due(MipLibraryMode.WEEKLY, now - 7 * day, now))
    }

    @Test fun manual() = assertFalse(MipLibrary.due(MipLibraryMode.MANUAL, now - 30 * day, now))
}
