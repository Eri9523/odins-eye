package dev.odinseye.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private const val FINGER = 13f // Half its width, in dp.
private const val FLIGHT_SECONDS = 1.7f
private const val FALL_SECONDS = 2.2f
private const val FALL_HEIGHT = 80f
private const val GRAVITY = 190f
private const val FLOWERS = 6

/** A petal, leaf or flower. `at` goes from 0 to 1 along the edge, and `level` from 0 to 1 up the pile. */
class Piece(val at: Float, val level: Float, val degrees: Float, val size: Float, val color: Color, val isFlower: Boolean = false) {
    enum class State { LYING, FLYING, AWAY, FALLING }

    var state = State.LYING
    /** Seconds in this state, or left to fall if it is away. */
    var time = 0f
    var x = 0f
    var y = 0f
    var speedX = 0f
    var speedY = 0f
    var spin = 0f
}

/** Petals or dry leaves. A finger makes them fly, and others fall in their place. */
class Litter(private val isLeaves: Boolean, private val random: Random = Random) : Cover {
    private val phase = random.nextFloat() * 6
    val pieces: List<Piece> = List(if (isLeaves) 150 else 190) { i ->
        val at = spread(i, random)
        val size = if (isLeaves) 6 + random.nextFloat() * 3.5f else 3.6f + random.nextFloat() * 1.8f
        val colors = if (isLeaves) LEAVES + MORE_LEAVES else PETALS
        Piece(at, random.nextFloat().pow(1.3f) * (0.8f + 0.2f * sin(at * 17 + phase)), random.nextFloat() * 360, size, colors[i % colors.size])
    }.sortedBy(Piece::level) + List(if (isLeaves) 0 else FLOWERS) { i ->
        Piece((i + 0.35f + random.nextFloat() * 0.3f) / FLOWERS, 0.7f, random.nextFloat() * 360, 5 + random.nextFloat() * 1.5f, PETALS[2], isFlower = true)
    }
    override var version by mutableIntStateOf(0)
        private set
    override val wait: Long?
        get() {
            if (pieces.any { it.state == Piece.State.FLYING || it.state == Piece.State.FALLING }) return 0
            return pieces.filter { it.state == Piece.State.AWAY }.minOfOrNull { (it.time * 1000).toLong() + 1 }
        }

    override fun sweep(from: Float, to: Float, width: Float) {
        val push = ((to - from) * 12).coerceIn(-160f, 160f)
        val swept = minOf(from, to) - FINGER..maxOf(from, to) + FINGER
        for (piece in pieces) if (piece.state == Piece.State.LYING && piece.at * width in swept) piece.apply {
            state = Piece.State.FLYING
            time = 0f
            x = 0f
            y = 0f
            speedX = push * (0.4f + random.nextFloat()) + random.nextFloat() * 70 - 35
            speedY = -50 - random.nextFloat() * 110
            spin = random.nextFloat() * 520 - 260
        }
        version++
    }

    override fun step(seconds: Float) {
        for (piece in pieces) piece.apply {
            when (state) {
                Piece.State.LYING -> Unit
                Piece.State.FLYING -> {
                    time += seconds
                    speedX *= 1 - 1.5f * seconds
                    speedY = (speedY + GRAVITY * seconds) * (1 - 1.2f * seconds)
                    x += speedX * seconds
                    y += speedY * seconds
                    if (time >= FLIGHT_SECONDS) {
                        state = Piece.State.AWAY
                        time = 10 + random.nextFloat() * 50
                    }
                }
                Piece.State.AWAY -> {
                    time -= seconds
                    if (time <= 0) {
                        state = Piece.State.FALLING
                        time = 0f
                    }
                }
                Piece.State.FALLING -> {
                    time += seconds
                    if (time >= FALL_SECONDS) state = Piece.State.LYING
                }
            }
        }
        version++
    }

    override fun DrawScope.draw(edge: Edge) {
        for (piece in pieces) {
            val x = piece.at * edge.width
            val home = Offset(x, edge.y(x) + 1 - piece.level * DEPTH * edge.flatness(x))
            when (piece.state) {
                Piece.State.LYING -> draw(piece, home, piece.degrees, 1f)
                Piece.State.FLYING -> {
                    val done = piece.time / FLIGHT_SECONDS
                    draw(piece, home + Offset(piece.x, piece.y), piece.degrees + piece.spin * piece.time, 1 - done * done)
                }
                Piece.State.AWAY -> Unit
                Piece.State.FALLING -> {
                    val left = 1 - piece.time / FALL_SECONDS
                    val sway = sin(left * 7 + piece.degrees) * 12 * left
                    draw(piece, home + Offset(sway, -FALL_HEIGHT * left), piece.degrees + 230 * left, ((1 - left) * 3).coerceAtMost(1f))
                }
            }
        }
    }

    private fun DrawScope.draw(piece: Piece, center: Offset, degrees: Float, alpha: Float) = placed(center, degrees, piece.size) {
        if (piece.isFlower) {
            for (petal in 0 until 5) {
                val angle = 2 * PI * petal / 5
                drawCircle(piece.color, 0.52f, Offset(cos(angle).toFloat(), sin(angle).toFloat()) * 0.7f, alpha)
            }
            drawCircle(Palette.GOLD.light, 0.42f, Offset.Zero, alpha)
        } else if (isLeaves) {
            drawPath(leafShape, piece.color, alpha)
            drawLine(Colors.ground, Offset(-1.2f, 0f), Offset(0.7f, 0f), 0.11f, alpha = 0.4f * alpha)
        } else {
            drawOval(piece.color, Offset(-1f, -0.58f), Size(2f, 1.16f), alpha)
            drawOval(Colors.ground, Offset(-1f, -0.58f), Size(2f, 1.16f), 0.2f * alpha, Stroke(0.13f)) // Tells it from those under it.
        }
    }

    private companion object {
        val PETALS = listOf(PETAL, Color(0xFFE9A9C3), Color(0xFFFBE3EC))
        val MORE_LEAVES = listOf(Color(0xFF8F4A26), Color(0xFFD9843B))
    }
}
