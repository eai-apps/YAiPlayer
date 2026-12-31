package tv.own.owntv.core.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DamagedSearchIndexTest {

    @Test
    fun onlyADamagedVirtualTableIsRepaired() {
        assertTrue(SyncManager.isDamagedSearchIndex("Error code: 267, message: database disk image is malformed"))
        assertFalse(SyncManager.isDamagedSearchIndex("Error code: 2670, message: other"))
        assertFalse(SyncManager.isDamagedSearchIndex("Error code: 11, message: database disk image is malformed"))
        assertFalse(SyncManager.isDamagedSearchIndex(null))
    }
}
