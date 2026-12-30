package dev.odinseye.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

private const val COLUMNS = 96
private const val FINGER = 16f // Half its width, in dp.
private const val REFILL_SECONDS = 60f
private const val REFILL_WAIT = 500L
private const val STEEPEST = 0.1f // Between two columns, before the snow slides.
private const val GRAVITY = 420f
private const val GRAIN_SECONDS = 1f
private const val MOST_GRAINS = 240

/** Loose snow. In dp from the left of the edge and down from it, and in dp per second. */
class Grain(var x: Float, var y: Float, var speedX: Float, var speedY: Float, val size: Float) {
    var age = 0f
}

/** Snow on an edge. It starts full, a finger sweeps it, and it fills up again. */
class Pile(private val random: Random = Random) : Cover {
    private val phase = random.nextFloat() * 6
    private val full = FloatArray(COLUMNS) { 0.75f + 0.17f * sin(it * 0.16f + phase) + 0.08f * sin(it * 0.5f + phase) }
    /** From 0 to 1, left to right. */
    val heights = full.copyOf()
    val grains = mutableListOf<Grain>()
    /** Changes with the snow, to draw it again. */
    override var version by mutableIntStateOf(0)
        private set
    private var isMoving = false
    override val wait: Long? get() = if (isMoving) 0 else if (isFull) null else REFILL_WAIT
    val isFull get() = heights.indices.all { heights[it] >= full[it] }

    override fun sweep(from: Float, to: Float, width: Float) {
        val left = minOf(from, to)
        val right = maxOf(from, to)
        val push = ((to - from) * 12).coerceIn(-160f, 160f)
        for (i in heights.indices) {
            val x = width * i / (COLUMNS - 1)
            val away = maxOf(left - x, x - right, 0f) / FINGER
            val rest = minOf(heights[i], away * away)
            val swept = heights[i] - rest
            if (away >= 1 || swept <= 0) continue
            heights[i] = rest
            repeat((swept * 4 + random.nextFloat()).toInt()) {
                if (grains.size < MOST_GRAINS) grains += Grain(
                    x + random.nextFloat() * 4 - 2, -random.nextFloat() * swept * DEPTH,
                    push * random.nextFloat() + random.nextFloat() * 50 - 25, -random.nextFloat() * 90, 1f + random.nextFloat() * 2,
                )
            }
            isMoving = true
        }
        version++
    }

    override fun step(seconds: Float) {
        for (i in heights.indices) if (heights[i] < full[i]) heights[i] = minOf(full[i], heights[i] + full[i] * seconds / REFILL_SECONDS)
        var isSliding = false
        repeat(2) {
            for (i in 1 until COLUMNS) {
                val slope = heights[i] - heights[i - 1]
                val excess = abs(slope) - STEEPEST
                if (excess < 0.01f) continue
                val slid = if (slope > 0) excess / 4 else -excess / 4
                heights[i] -= slid
                heights[i - 1] += slid
                isSliding = true
            }
        }
        for (grain in grains) {
            grain.age += seconds
            grain.speedX *= 1 - 1.5f * seconds
            grain.speedY += GRAVITY * seconds
            grain.x += grain.speedX * seconds
            grain.y += grain.speedY * seconds
        }
        grains.removeAll { it.age >= GRAIN_SECONDS }
        isMoving = isSliding || grains.isNotEmpty()
        version++
    }

    override fun DrawScope.draw(edge: Edge) {
        fun x(i: Int) = edge.width * i / (COLUMNS - 1)
        fun surface(i: Int) = edge.y(x(i)) - heights[i] * DEPTH * edge.flatness(x(i))
        val snow = Path()
        snow.moveTo(0f, edge.y(0f))
        for (i in 1 until COLUMNS) {
            // Through the middles, which rounds the columns.
            snow.quadraticTo(x(i - 1), surface(i - 1), (x(i - 1) + x(i)) / 2, (surface(i - 1) + surface(i)) / 2)
        }
        for (i in COLUMNS - 1 downTo 0) snow.lineTo(x(i), edge.y(x(i)))
        drawPath(snow, Brush.verticalGradient(listOf(Colors.ink, Colors.soft), -DEPTH, DEPTH / 2))
        for (grain in grains) {
            drawCircle(Colors.ink, grain.size / 2, Offset(grain.x, edge.y(grain.x) + grain.y), 1 - grain.age / GRAIN_SECONDS)
        }
    }
}
