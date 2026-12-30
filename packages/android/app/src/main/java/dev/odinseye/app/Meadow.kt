package dev.odinseye.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val BREEZE_WAIT = 50L // Slower than the screen, to spare the battery.
private const val FINGER = 16f // Half its width, in dp.
private const val MOST_BEND = 20f
private const val STILL = 0.3f

/** `at` goes from 0 to 1 along the edge. */
class Blade(val at: Float, val height: Float, val lean: Float, val color: Color) {
    var bend = 0f
    var speed = 0f
}

/** Rests on the tip of a blade. `away` is how many seconds it still flies. */
class Firefly(val blade: Blade, val phase: Float) {
    var away = 0f
    var flight = 0f
    var reach = Offset.Zero
}

/** Grass with fireflies. A finger bends it and makes them fly, and all goes back to its place. */
class Meadow(private val random: Random = Random) : Cover {
    val blades = List(170) { i -> Blade(spread(i, random), 6 + random.nextFloat() * 12, random.nextFloat() * 7 - 3.5f, GREENS.random(random)) }
    val fireflies = List(6) { i ->
        val spot = (i + 0.5f) / 6
        Firefly(blades.minBy { abs(it.at - spot) * 350 - it.height }, random.nextFloat())
    }
    private var time = 0f
    private var isMoving = false
    private val line = Path()
    override var version by mutableIntStateOf(0)
        private set
    override val wait: Long get() = if (isMoving) 0 else BREEZE_WAIT

    override fun sweep(from: Float, to: Float, width: Float) {
        val swept = minOf(from, to) - FINGER..maxOf(from, to) + FINGER
        val push = ((to - from) * 2.2f).coerceIn(-26f, 26f)
        for (blade in blades) if (blade.at * width in swept) blade.speed += if (push != 0f) push else if (blade.at * width < to) -6f else 6f
        for (firefly in fireflies) if (firefly.away <= 0 && firefly.blade.at * width in swept) firefly.apply {
            flight = 3 + random.nextFloat() * 3
            away = flight
            reach = Offset(random.nextFloat() * 90 - 45, -40 - random.nextFloat() * 50)
        }
        isMoving = true
        version++
    }

    override fun step(seconds: Float) {
        time += seconds
        if (isMoving) for (blade in blades) blade.apply {
            speed += (-70 * bend - 5 * speed) * seconds
            bend = (bend + 6 * speed * seconds).coerceIn(-MOST_BEND, MOST_BEND)
        }
        for (firefly in fireflies) firefly.away = (firefly.away - seconds).coerceAtLeast(0f)
        isMoving = blades.any { abs(it.bend) > STILL || abs(it.speed) > STILL } || fireflies.any { it.away > 0 }
        version++
    }

    override fun DrawScope.draw(edge: Edge) {
        fun tip(blade: Blade): Offset {
            val x = blade.at * edge.width
            val height = blade.height * (0.4f + 0.6f * edge.flatness(x))
            val shift = blade.lean + blade.bend + 1.6f * sin(time / 1.1f + x * 0.03f)
            return Offset(x + shift, edge.y(x) + 1 - sqrt((height * height - 0.6f * shift * shift).coerceAtLeast(9f)))
        }
        for (blade in blades) {
            val x = blade.at * edge.width
            val tip = tip(blade)
            line.reset()
            line.moveTo(x, edge.y(x) + 1)
            line.quadraticTo(x, (edge.y(x) + tip.y) / 2, tip.x, tip.y)
            drawPath(line, blade.color, style = Stroke(1.9f, cap = StrokeCap.Round))
        }
        for (firefly in fireflies) {
            val isAway = firefly.away > 0
            var center = tip(firefly.blade)
            if (isAway) {
                val flown = firefly.flight - firefly.away
                val far = sin(PI * flown / firefly.flight).toFloat()
                center += (firefly.reach + Offset(9 * sin(flown * 3), 7 * cos(flown * 4))) * far
            }
            glow(center, 2.4f, if (isAway) 1f else 0.3f + 0.7f * wave(time / 3.6f + firefly.phase).coerceAtLeast(0f))
        }
    }

    private companion object {
        val GREENS = listOf(Palette.GREEN.deep, Color(0xFF437A3A), Color(0xFF7DB865))
    }
}
