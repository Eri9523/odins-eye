package dev.odinseye.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeTest {
    @Test
    fun onlyWhatCanBeReadWholeIsAllowedFromTheNotification() {
        assertTrue(fitsInNotice("On your server, Bash:\nsystemctl --user status odinseye@dev"))
        assertFalse(fitsInNotice("On your server, Bash:\n" + "x".repeat(200)))
        assertFalse(fitsInNotice("On your server, Bash:\nls\n\n\n\nrm -r x"))
    }

    @Test
    fun thePolicyOfAPageGoesBeforeItsOwnCode() {
        val page = safePage("<!doctype html><html><head><script src=\"https://a.com/x.js\"></script>")
        assertTrue(page.indexOf("default-src 'none'") in 0 until page.indexOf("a.com"))
    }
}
