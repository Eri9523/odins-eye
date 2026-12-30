package dev.odinseye.app

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.random.Random

enum class Sky(val id: String) { RAIN("rain"), STORM("storm") }

data class Weather(val sky: Sky, val isDay: Boolean)

/** Positions go from 0 to 1. `falls` is whole, so that the cycle starts again without a jump. */
private class Drop(random: Random) {
    val x = random.nextFloat()
    val y = random.nextFloat()
    val falls = random.nextInt(38, 62)
    val alpha = 0.2f + 0.4f * random.nextFloat()
}

private val drops = Random(7).let { random -> List(110) { Drop(random) } }
private const val RAIN_DROPS = 75
private const val FLASHES = 7 // In each cycle, so one every seven seconds: far from what could harm anybody.
private const val FLASH = 0.05f // Of the time between two of them.
private val DROP = Color(0xFF9BC7DA)
private val CLOUD = Color(0xFF8FA3AB)
/** The parts of a cloud: where, and the radius, in dp. */
private val PUFFS = listOf(Offset(-38f, 8f) to 40f, Offset(0f, -8f) to 54f, Offset(42f, 6f) to 44f)

/** Clouds and rain behind the content. `time` goes from 0 to 1 in each cycle, and is read only to draw. */
fun Modifier.raining(weather: Weather, time: () -> Float) = drawWithCache {
    val sky = Brush.verticalGradient(listOf(if (weather.isDay) Color(0xFF25343A) else Color(0xFF0B1220), Colors.ground))
    val puff = Brush.radialGradient(listOf(CLOUD, CLOUD.copy(alpha = 0f)), Offset.Zero, 1f)
    onDrawBehind {
        val now = time()
        drawRect(sky)
        for (i in 0 until 5) {
            val way = size.width + 240.dp.toPx()
            val center = Offset((i * 0.21f + now) % 1 * way - 120.dp.toPx(), size.height * (0.3f + 0.07f * (i % 3)))
            for ((from, radius) in PUFFS) placed(center + from * density, 0f, radius.dp.toPx()) { drawCircle(puff, 1f, Offset.Zero, 0.34f) }
        }
        for (drop in if (weather.sky == Sky.STORM) drops else drops.take(RAIN_DROPS)) {
            val length = 13.dp.toPx() * drop.falls / 48
            val y = (drop.y + now * drop.falls) % 1 * (size.height + 2 * length) - length
            val x = drop.x * size.width * 1.2f - y * 0.16f
            drawLine(DROP, Offset(x, y), Offset(x - length * 0.16f, y + length), 1.3.dp.toPx(), alpha = drop.alpha)
        }
        val flash = now * FLASHES % 1
        if (weather.sky == Sky.STORM && flash < FLASH) drawRect(Colors.ink, alpha = 0.14f * (1 - flash / FLASH))
    }
}
