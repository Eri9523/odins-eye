package dev.odinseye.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskTest {
    private val saved = """{"id":3,"name":"News","what":"Tell me","kind":"days","time":"19:30","days":[0,3],"always":false,
        "active":true,"next":1.5,"chat":null,"ran":null,"result":null,"notice":null,"told":null}"""

    @Test
    fun readsATaskThatHasNotRun() {
        val task = Task.from(JSONObject(saved))
        assertEquals(Task(3, "News", "Tell me", Repeat.DAYS, "19:30", setOf(0, 3), tellsAlways = false), task)
        assertNull(task.notice)
    }

    @Test
    fun readsAResult() {
        val json = JSONObject(saved).put("chat", 7).put("ran", 2.5).put("result", "failed").put("notice", "").put("told", 2.5)
        val task = Task.from(json)
        assertEquals(listOf(7L, 2500L, "failed", "", 2500L), listOf(task.chat, task.ran, task.result, task.notice, task.told))
    }

    @Test
    fun readsHowItTells() {
        assertEquals(listOf(Sends.AUTO, false), Task.from(JSONObject(saved)).let { listOf(it.sends, it.isSilent) })
        val task = Task.from(JSONObject(saved).put("sends", "email").put("silent", true))
        assertEquals(listOf(Sends.EMAIL, true, "email"), listOf(task.sends, task.isSilent, task.toJson().getString("sends")))
    }

    @Test
    fun sendsOnlyWhatTheUserChooses() {
        val json = Task.from(JSONObject(saved)).toJson()
        assertEquals(setOf("id", "name", "what", "kind", "time", "days", "always", "active", "sends"), json.keys().asSequence().toSet())
        assertEquals("[0,3]", json.getJSONArray("days").toString())
        assertEquals(false, Task(name = "x").toJson().has("id"))
    }
}
