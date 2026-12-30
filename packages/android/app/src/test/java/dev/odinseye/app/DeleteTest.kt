package dev.odinseye.app

import org.junit.Assert.assertEquals
import org.junit.Test

class DeleteTest {
    @Test
    fun deletingAllLeavesTheOpenChats() {
        val (shown, answering, old) = (1L..3L).map { Chat(it, "Chat $it", 0) }
        val ui = UiState()
        assertEquals(emptyList<Chat>(), ui.closedChats)
        ui.chats = listOf(shown, answering, old)
        ui.talk = Talk(shown)
        ui.talks += Talk(answering)
        assertEquals(listOf(old), ui.closedChats)
    }
}
