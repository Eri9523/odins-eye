package dev.odinseye.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortTest {
    @Test
    fun cutsBetweenWords() {
        assertEquals("Turn off the light", short(" Turn off\n the light "))
        assertEquals("one two…", short("one two, three", 10))
        assertEquals("abcdefghi…", short("abcdefghijklm", 10))
    }
}
