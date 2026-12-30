package dev.odinseye.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTest {
    private fun isFromOutside(scheme: String?, authority: String?) = isFromOutside(scheme, authority, "dev.odinseye.app")

    @Test
    fun takesFilesOfOtherApps() = assertTrue(isFromOutside("content", "com.whatsapp.provider.media"))

    @Test
    fun refusesItsOwnFiles() {
        assertFalse(isFromOutside("file", ""))
        assertFalse(isFromOutside("content", "dev.odinseye.app.photos"))
        assertFalse(isFromOutside("content", "0@dev.odinseye.app.photos"))
        assertFalse(isFromOutside(null, null))
    }
}
