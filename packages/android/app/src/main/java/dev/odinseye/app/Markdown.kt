package dev.odinseye.app

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle

private val INLINE = Regex(
    """`([^`]+)`|\[([^\]]+)]\(((?:https?://|phone:)(?:[^\s()]|\([^\s()]*\))+)\)|(https?://[^\s<>()\[\]]*[^\s<>()\[\].,;:!?'"*])""" +
        """|\*\*(.+?)\*\*|(?<![\w*])\*(?=\S)([^*]*[^\s*])\*(?![\w*])"""
)
private val HEADING = Regex("""^#{1,6}\s+(.+)""")
private val BULLET = Regex("""^(\s*)[-*]\s+""")
private val LINK get() = TextLinkStyles(SpanStyle(Colors.ice, textDecoration = TextDecoration.Underline))
private val CODE = SpanStyle(fontFamily = FontFamily.Monospace)
private val BOLD = SpanStyle(fontWeight = FontWeight.Bold)

private val TABLE_RULE = Regex("""^\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)+\|?\s*$""")
private val CELL_END = Regex("""(?<!\\)\|""")

sealed interface Block {
    data class Paragraphs(val text: AnnotatedString) : Block
    /** The first row is the header. All rows have the same number of cells. */
    data class Table(val rows: List<List<AnnotatedString>>) : Block
}

fun blocks(source: String): List<Block> {
    val lines = source.lines()
    val blocks = mutableListOf<Block>()
    val pending = mutableListOf<String>()
    fun flush() {
        val text = pending.joinToString("\n").trim('\n')
        if (text.isNotEmpty()) blocks += Block.Paragraphs(markdown(text))
        pending.clear()
    }
    var isCode = false
    var i = 0
    while (i < lines.size) {
        if (lines[i].trimStart().startsWith("```")) isCode = !isCode
        if (isCode || '|' !in lines[i] || i + 1 >= lines.size || !TABLE_RULE.matches(lines[i + 1])) {
            pending += lines[i++]
            continue
        }
        flush()
        val header = cells(lines[i])
        i += 2
        val rows = mutableListOf(header)
        while (i < lines.size && '|' in lines[i]) {
            val row = cells(lines[i++])
            rows += List(header.size) { row.getOrElse(it) { AnnotatedString("") } }
        }
        blocks += Block.Table(rows)
    }
    flush()
    return blocks
}

private fun cells(line: String) = line.trim().removePrefix("|").removeSuffix("|").split(CELL_END)
    .map { markdown(it.trim().replace("\\|", "|")) }

/** Without marks, to be read aloud. */
fun spoken(source: String): String = blocks(source).joinToString("\n") { block ->
    when (block) {
        is Block.Paragraphs -> block.text.text
        is Block.Table -> block.rows.drop(1).joinToString(".\n") { row -> row.joinToString { it.text } }
    }
}

fun markdown(source: String): AnnotatedString = buildAnnotatedString {
    var isCode = false
    var isFirst = true
    for (line in source.lines()) {
        if (line.trimStart().startsWith("```")) {
            isCode = !isCode
            continue
        }
        if (!isFirst) append("\n")
        isFirst = false
        val heading = HEADING.find(line)
        when {
            isCode -> withStyle(CODE) { append(line) }
            heading != null -> withStyle(BOLD) { inline(heading.groupValues[1]) }
            else -> inline(line.replace(BULLET, "$1• "))
        }
    }
}

private fun AnnotatedString.Builder.inline(text: String) {
    var end = 0
    for (match in INLINE.findAll(text)) {
        append(text.substring(end, match.range.first))
        end = match.range.last + 1
        val (code, label, address, url, bold, italic) = match.destructured
        when {
            code.isNotEmpty() -> withStyle(CODE) { append(code) }
            address.isNotEmpty() -> withLink(LinkAnnotation.Url(address, LINK)) { append(label.replace("**", "")) }
            url.isNotEmpty() -> withLink(LinkAnnotation.Url(url, LINK)) { append(url) }
            bold.isNotEmpty() -> withStyle(BOLD) { inline(bold) }
            else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { inline(italic) }
        }
    }
    append(text.substring(end))
}
