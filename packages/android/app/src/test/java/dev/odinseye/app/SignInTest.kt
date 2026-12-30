package dev.odinseye.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInTest {
    private val day = 24 * 3600 * 1000L

    @Test
    fun warnsOnlyInTheLastDays() {
        assertNull(Login(true, 4 * day).daysLeft(0))
        assertEquals(3, Login(true, 3 * day).daysLeft(0))
        assertEquals(1, Login(true, 1).daysLeft(0))
        assertNull(Login(true, null).daysLeft(0))
        assertTrue(Login(true, day).isOut(day))
        assertTrue(Login(false, null).isOut(0))
        assertFalse(Login(true, null).isOut(0))
    }

    @Test
    fun opensOnlyClaudePages() {
        assertTrue(isClaudePage("https://claude.ai/oauth/authorize?code=true&x=1"))
        for (url in listOf(
            "http://claude.ai/oauth", "https://claude.ai.evil.com/", "https://claude.ai@evil.com/", "https://evil.com/claude.ai",
            "https://claude.ai:8443/", "intent://claude.ai", "not a url",
        )) assertFalse(url, isClaudePage(url))
    }
}
