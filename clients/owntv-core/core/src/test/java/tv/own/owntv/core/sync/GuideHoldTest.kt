package tv.own.owntv.core.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideHoldTest {
    @Test fun `the app's own load needs the open playlist on screen`() {
        assertTrue(GuideHold.mayStart(manual = false, foreground = true, gate = false, open = true))
        assertFalse(GuideHold.mayStart(manual = false, foreground = false, gate = false, open = true))
        assertFalse(GuideHold.mayStart(manual = false, foreground = true, gate = true, open = true))
        assertFalse(GuideHold.mayStart(manual = false, foreground = true, gate = false, open = false))
    }

    @Test fun `a load asked for by hand starts for any playlist but not off screen`() {
        assertTrue(GuideHold.mayStart(manual = true, foreground = true, gate = true, open = false))
        assertFalse(GuideHold.mayStart(manual = true, foreground = false, gate = false, open = true))
        assertEquals(listOf(true, true, true, true, false, false), listOf("manual_resync", "manual_feed", "add", "update", "auto_refresh", "catalog_follow").map(GuideHold::isManual))
    }
}
