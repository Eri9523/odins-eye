package dev.odinseye.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomSheet(title: String, onClose: () -> Unit, onBack: (() -> Unit)? = null, titleSize: TextUnit = 19.sp, content: @Composable () -> Unit) =
    ModalBottomSheet(
        onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Colors.panel,
        contentColor = Colors.ink,
    ) {
        Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                onBack?.let { IconButton(Icons.back, stringResource(R.string.back), onClick = it) }
                Text(title, Modifier.semantics { heading() }, fontSize = titleSize, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }

@Composable
fun Choice(name: String, isChosen: Boolean, role: Role = Role.RadioButton, color: Color? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().semantics { selected(isChosen) }.clickable(role = role, onClick = onClick).heightIn(min = 54.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    color?.let { Box(Modifier.padding(end = 14.dp).size(22.dp).background(it, CircleShape)) }
    Text(name, Modifier.weight(1f))
    if (isChosen) Icon(Icons.check, null, tint = Colors.ice)
}

fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.selected(value: Boolean) =
    set(androidx.compose.ui.semantics.SemanticsProperties.Selected, value)

@Composable
fun Tile(icon: ImageVector, name: String, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.height(98.dp).clip(RoundedCornerShape(20.dp)).background(Colors.raised).clickable(role = Role.Button, onClick = onClick),
    Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Icon(icon, null, Modifier.size(26.dp))
    Text(name, fontSize = 15.sp, fontWeight = FontWeight.Medium)
}

@Composable
fun RowButton(
    icon: ImageVector, name: String, color: Color = LocalContentColor.current, note: String = "", onClick: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 52.dp).padding(horizontal = 10.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Icon(icon, null, Modifier.size(22.dp), color)
    Text(name, Modifier.weight(1f), color = color, fontWeight = FontWeight.Medium)
    Text(note, color = Colors.soft, fontSize = 14.sp)
}

@Composable
fun IconButton(
    icon: ImageVector, label: String, background: Color = Color.Transparent, tint: Color = Colors.ink,
    isEnabled: Boolean = true, onClick: () -> Unit,
) = Box(
    Modifier.size(44.dp).clip(CircleShape).background(background)
        .clickable(isEnabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
    Alignment.Center,
) { Icon(icon, null, tint = if (isEnabled) tint else tint.copy(alpha = .45f)) }
