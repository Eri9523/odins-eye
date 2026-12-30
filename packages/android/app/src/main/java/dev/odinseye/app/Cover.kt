package dev.odinseye.app

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

const val DEPTH = 12f // Of what piles up, in dp.

/** What the season leaves on an edge. A finger moves it away, and it comes back. All in dp, from the left of the edge and down from it. */
interface Cover {
    /** Changes with the drawing, to draw it again. */
    val version: Int
    /** Milliseconds until the next step: 0 while it moves, and null if nothing changes until a finger comes. */
    val wait: Long?

    /** A finger goes between two points of an edge of that width. */
    fun sweep(from: Float, to: Float, width: Float)
    fun step(seconds: Float)
    /** One unit is one dp, and the edge is at 0. */
    fun DrawScope.draw(edge: Edge)
}

/** The top edge of a box with round corners. */
class Edge(val width: Float, private val corner: Float) {
    /** From 0 at the sides to 1 where the corners end. */
    fun flatness(x: Float) = (minOf(x, width - x) / corner).coerceIn(0f, 1f)

    fun y(x: Float): Float {
        val bend = 1 - flatness(x)
        return corner * (1 - sqrt(1 - bend * bend))
    }
}

/** Where the piece number `i` goes along the edge, from 0 to 1. Steps of the golden ratio leave no gaps. */
fun spread(i: Int, random: Random) = 0.015f + 0.96f * (i * 0.618034f % 1) + 0.01f * random.nextFloat()

private fun cover(season: Season) = when (season) {
    Season.WINTER -> Pile()
    Season.SPRING -> Litter(isLeaves = false)
    Season.SUMMER -> Meadow()
    Season.AUTUMN -> Litter(isLeaves = true)
}

/** Puts what the season leaves on the top edge of a box with those round corners, `top` below this one's. */
@Composable
fun Modifier.covered(corner: Dp, top: Dp): Modifier {
    val season = Scene.season
    val cover = remember(season) { cover(season) }
    val touched = remember { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(cover) {
        var last = 0L
        while (true) {
            val wait = cover.wait
            if (wait == null) touched.receive() else if (wait > 0) withTimeoutOrNull(wait) { touched.receive() }
            withFrameNanos { now ->
                cover.step(((now - last) / 1e9f).coerceAtMost(if (wait == null || wait == 0L) 0.05f else wait / 1000f))
                last = now
            }
        }
    }
    return pointerInput(cover) {
        val reach = (top + 16.dp).toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var change = down
            while (change.pressed) {
                if (change.position.y < reach) {
                    cover.sweep(change.previousPosition.x.toDp().value, change.position.x.toDp().value, size.width.toDp().value)
                    touched.trySend(Unit)
                }
                // A tap still reaches what is under it, but sweeping does not open the drawer.
                if (down.position.y < reach && (change.position - down.position).getDistance() > viewConfiguration.touchSlop / 2) change.consume()
                change = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id } ?: break
            }
        }
    }.drawWithContent {
        drawContent()
        if (cover.version < 0) return@drawWithContent // Reads it, to draw again when it changes.
        val edge = Edge(size.width.toDp().value, corner.value)
        placed(Offset(0f, top.toPx()), 0f, density) { with(cover) { draw(edge) } }
    }
}
