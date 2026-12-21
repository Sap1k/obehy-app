package cz.obehy.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformTest {
    @Test
    fun `a platform is written with its sector`() {
        assertEquals("2/3J", platformName("2/3", "J"))
        assertEquals("2 B-D", platformName("2", "B-D"))
        assertEquals("4", platformName("4", null))
        assertNull(platformName(null, "J"))
    }

    @Test
    fun `only another platform is a change`() {
        assertTrue(platformChanged("2/3", "1/1"))
        assertTrue(platformChanged("4", "2/3"))
        assertFalse(platformChanged("2/3", "2/3"))
        assertFalse(platformChanged("3", "2/3"))
        assertFalse(platformChanged("2/3", "2"))
        assertFalse(platformChanged(null, "2/3"))
        assertFalse(platformChanged("2/3", null))
    }
}
