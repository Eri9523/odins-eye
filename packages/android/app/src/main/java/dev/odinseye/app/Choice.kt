package dev.odinseye.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/** A question under an answer. The option that the user taps is sent as their message. */
class Choice(val question: String, val options: List<Option>) {
    class Option(val title: String, val detail: String, val isRecommended: Boolean)

    /** To read it aloud or in a notification. */
    val told get() = (listOf(question) + options.map { it.title }).joinToString("\n")

    companion object {
        const val TYPE = "application/vnd.odinseye.choice+json"

        fun from(attachment: Attachment): Choice {
            val json = JSONObject(attachment.data.decodeToString())
            return Choice(json.getString("question"), json.getJSONArray("options").objects().map {
                Option(it.getString("title"), it.getString("detail"), it.getBoolean("recommended"))
            })
        }
    }
}

@Composable
fun ChoiceCard(choice: Choice, onChoose: (String) -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    Text(choice.question, fontSize = 17.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold)
    for (option in choice.options) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier.fillMaxWidth().clip(shape).background(Colors.panel).border(1.dp, if (option.isRecommended) Colors.ice else Colors.line, shape)
                .clickable(role = Role.Button) { onChoose(option.title) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 11.dp),
            Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            if (option.isRecommended) Text(stringResource(R.string.recommended), color = Colors.ice, fontSize = 13.sp)
            Text(option.title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            if (option.detail.isNotEmpty()) Text(option.detail, color = Colors.soft, fontSize = 14.sp, lineHeight = 19.sp)
        }
    }
}
