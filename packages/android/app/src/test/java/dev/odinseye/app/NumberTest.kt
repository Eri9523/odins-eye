package dev.odinseye.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NumberTest {
    private fun check(value: String) = number(JSONObject().put("number", value))

    @Test
    fun onlyPlainNumbersAreDialled() {
        assertEquals("+34600111222", check("+34 600-111-222"))
        for (bad in listOf("*21*600111222#", "", "abc", "600111222,,1")) {
            assertThrows(IllegalStateException::class.java) { check(bad) }
        }
    }
}
