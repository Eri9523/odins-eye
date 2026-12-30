package dev.odinseye.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChoiceTest {
    private val sent = """{"question": "Publish it?", "options": [
        {"title": "Yes, to dev", "detail": "You can try it", "recommended": true}, {"title": "Not yet", "detail": "", "recommended": false}]}"""
    private val choice = Choice.from(Attachment("Publish it?", Choice.TYPE, sent.toByteArray()))

    @Test
    fun readsWhatTheGatewaySends() {
        assertEquals("Publish it?", choice.question)
        assertEquals(listOf("Yes, to dev" to true, "Not yet" to false), choice.options.map { it.title to it.isRecommended })
    }

    @Test
    fun theNotificationOnlyOffersWhatCanBeReadThere() {
        assertEquals("Publish it?\n1. Yes, to dev\n2. Not yet", numbered(choice))
        assertNull(numbered(Choice("x".repeat(400), choice.options)))
    }

    @Test
    fun theQuestionIsAlsoToldOutOfTheChat() {
        val chat = Chat(1, "", 0)
        assertEquals("It works.\n\nPublish it?\nYes, to dev\nNot yet", Reply("It works.", chat, false, choice).told)
        assertEquals("Publish it?\nYes, to dev\nNot yet", Reply("", chat, false, choice).told)
        assertEquals("It works.", Reply("It works.", chat, false).told)
    }
}
