package dev.odinseye.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object Colors {
    val ground = Color(0xFF0F1415)
    val panel = Color(0xFF1B2324)
    val raised = Color(0xFF283334)
    val line = Color(0xFF334142)
    val ink = Color(0xFFEEF4F3)
    val soft = Color(0xFF9FB0B1)
    /** These two highlight, and change with the season or as the user chooses. Ice is only the first one. */
    val ice get() = Scene.palette.light
    val iris get() = Scene.palette.deep
    val rule = Color(0xFF243031)
    val bad = Color(0xFFF2B8A0)
}

@Composable
fun Look(content: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(
        primary = Colors.ice, onPrimary = Colors.ground, secondaryContainer = Colors.raised,
        onSecondaryContainer = Colors.ink, background = Colors.ground, onBackground = Colors.ink,
        surface = Colors.panel, onSurface = Colors.ink, onSurfaceVariant = Colors.soft, outline = Colors.line,
        surfaceContainerLow = Colors.panel, surfaceContainerHigh = Colors.panel, outlineVariant = Colors.line,
    ),
    content = content,
)

object Icons {
    val menu = icon("M4 8h16M4 16h11")
    val pen = icon("M12 20h8M16.5 4.5a2.1 2.1 0 0 1 3 3L8 19l-4 1 1-4z")
    val plus = icon("M12 5v14M5 12h14")
    val mic = icon("M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3zM5 11a7 7 0 0 0 14 0M12 18v3")
    val up = icon("M12 19V5M6 11l6-6 6 6")
    val stop = icon("M7 7h10v10H7z")
    val down = icon("M6 9l6 6 6-6")
    val next = icon("M9 5l7 7-7 7")
    val back = icon("M15 5l-7 7 7 7")
    val close = icon("M6 6l12 12M18 6L6 18")
    val trash = icon("M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5M14 11v5")
    val check = icon("M5 12.5l4.5 4.5L19 7.5")
    val clock = icon("M20 12a8 8 0 1 1-16 0a8 8 0 0 1 16 0M12 7.5V12l3 2")
    val find = icon("M17 11a6 6 0 1 1-12 0a6 6 0 0 1 12 0M20 20l-4.6-4.6")
    val camera = icon("M4 8h3l2-3h6l2 3h3v11H4zM15.4 13a3.4 3.4 0 1 1-6.8 0a3.4 3.4 0 0 1 6.8 0")
    val photo = icon("M4 4h16v16H4zM10.6 9a1.6 1.6 0 1 1-3.2 0a1.6 1.6 0 0 1 3.2 0M4 17l5-5 4 4 2-2 5 5")
    val page = icon("M5 4h14v16H5zM5 8.5h14M8.5 16v-3M12 16v-4.5M15.5 16v-2")
    val tailscale = icon("M6 6h.01M12 6h.01M18 6h.01M6 12h.01M12 12h.01M18 12h.01M6 18h.01M12 18h.01M18 18h.01", 3.6f)
    val file = icon("M6 3h8l4 4v14H6zM14 3v4h4")
    val gear = icon(
        "M15.2 12a3.2 3.2 0 1 1-6.4 0a3.2 3.2 0 0 1 6.4 0M18.6 12a6.6 6.6 0 1 1-13.2 0a6.6 6.6 0 0 1 13.2 0" +
            "M12 2.8v2.6M12 18.6v2.6M2.8 12h2.6M18.6 12h2.6M5.5 5.5l1.8 1.8M16.7 16.7l1.8 1.8M18.5 5.5l-1.8 1.8M7.3 16.7l-1.8 1.8"
    )

    private fun icon(path: String, width: Float = 1.8f) = ImageVector.Builder(
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f
    ).addPath(
        addPathNodes(path), stroke = SolidColor(Color.White), strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()
}

/** A tree on a 200 x 180 grid: each route goes from the roots to a leaf. */
private class Shape(val ring: Float, val line: Float, val leaf: Float, roots: String, vararg routes: String) {
    val wood = path((routes.toList() + roots).joinToString(""))
    val routes = routes.map { route -> PathMeasure().apply { setPath(path(route), false) } }
    val leaves = this.routes.map { it.getPosition(it.length) }

    private fun path(data: String) = PathParser().parsePathString(data).toPath()
}

private val fullTree = Shape(
    4f, 5f, 7.5f, "M100 122Q92 144 56 140M100 122Q108 144 144 140M100 134Q92 152 76 158M100 134Q108 152 124 158",
    "M100 158V104Q66 104 46 82", "M100 158V104Q134 104 154 82", "M100 158V88Q70 86 58 60", "M100 158V88Q130 86 142 60",
    "M100 158V70Q84 64 78 42", "M100 158V70Q116 64 122 42", "M100 158V34",
)

/** Fewer and thicker branches, to be clear at the size of a line of text. */
private val smallTree = Shape(
    9f, 9f, 12f, "M100 126Q94 148 62 146M100 126Q106 148 138 146",
    "M100 152V108Q62 108 48 82", "M100 152V108Q138 108 152 82", "M100 152V86Q76 80 70 50", "M100 152V86Q124 80 130 50",
)

/** Yggdrasil: while it works, light climbs from the roots and turns the leaves on. In spring it sprouts and has flowers. */
@Composable
fun Tree(isWorking: Boolean, modifier: Modifier = Modifier) {
    val cycle = if (isWorking) rememberInfiniteTransition(label = "tree").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "sap"
    ) else null
    val sap = remember { Path() }
    val season = Scene.season
    val sprout = remember(season) { Animatable(if (season == Season.SPRING && !isWorking) 0f else 1f) }
    LaunchedEffect(sprout) { sprout.animateTo(1f, tween(1800, easing = LinearEasing)) }
    Canvas(modifier.aspectRatio(1f)) {
        val tree = if (size.width < 60.dp.toPx()) smallTree else fullTree
        val now = cycle?.value
        val glow = when {
            now == null -> 1f
            now < .5f -> 0f
            now < .62f -> (now - .5f) / .12f
            else -> 1 - (now - .62f) / .38f
        }
        withTransform({
            scale(size.width / 174f, size.width / 174f, Offset.Zero)
            translate(-13f, -3f)
        }) {
            drawCircle(Colors.ink, 82f, Offset(100f, 90f), style = Stroke(tree.ring))
            drawPath(
                tree.wood, Colors.ink, if (now == null) 1f else .55f,
                Stroke(tree.line, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            if (now != null && now < .6f) tree.routes.forEach { route ->
                val head = now / .6f * 1.22f
                sap.reset()
                route.getSegment((head - .22f).coerceAtLeast(0f) * route.length, head.coerceAtMost(1f) * route.length, sap)
                drawPath(sap, Colors.ice, style = Stroke(tree.line + 1))
            }
            tree.leaves.forEachIndexed { i, leaf ->
                val size = tree.leaf * (sprout.value * 2 - i / 7f).coerceIn(0f, 1f)
                if (season == Season.SPRING && tree === fullTree) for (petal in 0 until 5) {
                    val angle = 2 * PI * petal / 5 - PI / 2
                    drawCircle(PETAL, size * .62f, leaf + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (size * .85f))
                }
                val radius = if (season == Season.SPRING && tree === fullTree) size * .6f else size
                drawCircle(Colors.iris, radius, leaf)
                // In autumn some leaves are already turning.
                val shown = if (now == null && season == Season.AUTUMN && i % 2 == 1) 0f else glow
                drawCircle(Colors.ice, radius * if (now == null) 1f else 1 + .35f * glow, leaf, shown)
            }
        }
    }
}
