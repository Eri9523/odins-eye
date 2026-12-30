package dev.odinseye.app

import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    private fun links(source: String) = markdown(source).run {
        getLinkAnnotations(0, length).map { text.substring(it.start, it.end) to (it.item as LinkAnnotation.Url).url }
    }

    @Test
    fun linksShowTheirLabel() {
        val source = "Sources:\n- [CNBC: resumen](https://www.cnbc.com/a-1.html)"
        assertEquals("Sources:\n• CNBC: resumen", markdown(source).text)
        assertEquals(listOf("CNBC: resumen" to "https://www.cnbc.com/a-1.html"), links(source))
    }

    @Test
    fun bareAddressesAndBracketsWork() {
        assertEquals(listOf("https://a.com/b" to "https://a.com/b"), links("See https://a.com/b."))
        assertEquals(listOf("x" to "https://a.com/b_(c)"), links("[x](https://a.com/b_(c))."))
        assertEquals(listOf("x" to "https://a.com"), links("**[x](https://a.com)**"))
    }

    @Test
    fun phoneLinksWorkWithALabel() =
        assertEquals(listOf("IMG 1.jpg" to "phone:image/12"), links("[IMG 1.jpg](phone:image/12) phone:image/13"))

    @Test
    fun onlyWebAddressesBecomeLinks() = assertEquals(emptyList<Any>(), links("[x](intent://pay) [y](file:///z)"))

    @Test
    fun marksAreRemoved() {
        assertEquals("subió un 0,63 % (158)", markdown("**subió un 0,63 %** (158)").text)
        assertEquals("Title\nan italic and code", markdown("## Title\nan *italic* and `code`").text)
        assertEquals("a **b**", markdown("```kt\na **b**\n```").text)
    }

    @Test
    fun tablesAreSplitFromTheText() {
        val (before, table, after) = blocks("Redes:\n\n| Red | Señal |\n|---|:--:|\n| **Qwen** | -34 dBm |\n| a\\|b |\n\nFin")
        assertEquals("Redes:", (before as Block.Paragraphs).text.text)
        val rows = (table as Block.Table).rows.map { row -> row.map { it.text } }
        assertEquals(listOf(listOf("Red", "Señal"), listOf("Qwen", "-34 dBm"), listOf("a|b", "")), rows)
        assertEquals("Fin", (after as Block.Paragraphs).text.text)
        assertEquals("Qwen, -34 dBm", spoken("| Red | Señal |\n|---|---|\n| **Qwen** | -34 dBm |"))
    }

    @Test
    fun otherBarsAreNotTables() {
        for (text in listOf("a | b", "a | b\n---", "```\n| a | b |\n|---|---|\n```")) assertEquals(text, 1, blocks(text).size)
        assertEquals(true, blocks("```\n| a | b |\n|---|---|\n```").single() is Block.Paragraphs)
    }

    @Test
    fun plainTextStaysTheSame() {
        for (text in listOf("2 * 3 * 4", "a*b*c", "", "one\n\ntwo", "[x]")) assertEquals(text, markdown(text).text)
    }
}
