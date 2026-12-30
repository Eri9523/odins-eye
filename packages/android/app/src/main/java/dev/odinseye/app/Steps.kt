package dev.odinseye.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What the model has said that it will do. `current` is the index of the step in progress. */
data class Steps(val names: List<String>, val current: Int) {
    val now get() = names[current]
    val count get() = "${current + 1}/${names.size}"
}

/** What it is doing, when it has not said its steps. Null for something that this version does not know. */
fun doingLabel(doing: String?): Int? = when (doing) {
    "web" -> R.string.doing_web
    "server" -> R.string.doing_server
    "files" -> R.string.doing_files
    "page" -> R.string.doing_page
    else -> null
}

@Composable
fun StepList(steps: Steps) = Column(
    Modifier.fillMaxWidth().background(Colors.panel, RoundedCornerShape(18.dp)).padding(16.dp), Arrangement.spacedBy(10.dp),
) {
    steps.names.forEachIndexed { i, name ->
        val state = stringResource(if (i < steps.current) R.string.step_done else if (i == steps.current) R.string.step_now else R.string.step_later)
        Row(Modifier.semantics(mergeDescendants = true) { stateDescription = state }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(20.dp), Alignment.Center) {
                if (i < steps.current) Icon(Icons.check, null, Modifier.size(18.dp), Colors.ice)
                else if (i == steps.current) Box(Modifier.size(10.dp).background(Colors.ice, CircleShape))
                else Box(Modifier.size(10.dp).border(1.5.dp, Colors.soft, CircleShape))
            }
            Text(
                name, Modifier.padding(start = 12.dp), color = if (i > steps.current) Colors.soft else Colors.ink, fontSize = 16.sp,
                fontWeight = if (i == steps.current) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}
