package dev.odinseye.app

import android.content.SharedPreferences
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** The colors that highlight. `deep` is for what is behind them or off. */
enum class Palette(val title: Int, val light: Color, val deep: Color) {
    ICE(R.string.color_ice, Color(0xFF9BE3E6), Color(0xFF2F9AA3)),
    GREEN(R.string.color_green, Color(0xFFB4E3A0), Color(0xFF5B9C4C)),
    GOLD(R.string.color_gold, Color(0xFFF2D67C), Color(0xFFB98A2A)),
    COPPER(R.string.color_copper, Color(0xFFEBA257), Color(0xFFAD5A2A)),
    VIOLET(R.string.color_violet, Color(0xFFCDBBF5), Color(0xFF7C64BE)),
}

enum class Season(val title: Int, val palette: Palette) {
    WINTER(R.string.season_winter, Palette.ICE),
    SPRING(R.string.season_spring, Palette.GREEN),
    SUMMER(R.string.season_summer, Palette.GOLD),
    AUTUMN(R.string.season_autumn, Palette.COPPER);

    companion object {
        /** In the northern hemisphere, give or take a day. */
        fun of(day: LocalDate): Season = when (day.monthValue * 100 + day.dayOfMonth) {
            in 320..620 -> SPRING
            in 621..921 -> SUMMER
            in 922..1220 -> AUTUMN
            else -> WINTER
        }
    }
}

/** How the app looks now. Only the main thread changes it. */
object Scene {
    private const val SEASON = "season"
    private const val PALETTE = "palette"
    private const val WEATHER = "weather"
    private var natural by mutableStateOf(Season.of(LocalDate.now()))
    /** Null to follow the calendar. */
    var chosenSeason by mutableStateOf<Season?>(null)
        private set
    /** Null for the one of the season. */
    var chosenPalette by mutableStateOf<Palette?>(null)
        private set
    /** Only rain and storms. Null for the sky of the season. */
    var weather by mutableStateOf<Weather?>(null)
    var followsWeather by mutableStateOf(true)
        private set
    val season get() = chosenSeason ?: natural
    val palette get() = chosenPalette ?: season.palette

    fun load(preferences: SharedPreferences) {
        natural = Season.of(LocalDate.now())
        chosenSeason = Season.entries.find { it.name == preferences.getString(SEASON, null) }
        chosenPalette = Palette.entries.find { it.name == preferences.getString(PALETTE, null) }
        followsWeather = preferences.getBoolean(WEATHER, true)
    }

    fun follow(preferences: SharedPreferences, on: Boolean) {
        preferences.edit().putBoolean(WEATHER, on).apply()
        followsWeather = on
        weather = null
    }

    fun choose(preferences: SharedPreferences, season: Season? = chosenSeason, palette: Palette? = chosenPalette) {
        preferences.edit().putString(SEASON, season?.name).putString(PALETTE, palette?.name).apply()
        load(preferences)
    }
}

private const val CYCLE_MILLIS = 48_000
val PETAL = Color(0xFFF4C3D6)

/** Positions go from 0 to 1. `falls` is whole, so that the cycle starts again without a jump. */
private class Flake(random: Random) {
    val x = random.nextFloat()
    val y = random.nextFloat()
    val falls = random.nextInt(2, 6)
    val size = falls * 0.9f + random.nextFloat()
    val alpha = 0.15f + falls * 0.08f
}

private val flakes = Random(24).let { random -> List(70) { Flake(random) } }

/** A leaf 2 wide and 1 high around the origin, with its stem. */
val leafShape by lazy {
    Path().apply {
        moveTo(-1f, 0f)
        quadraticTo(-0.2f, -0.9f, 1f, 0f)
        quadraticTo(-0.2f, 0.9f, -1f, 0f)
        lineTo(-1.4f, 0.12f)
        lineTo(-1.4f, 0f)
        close()
    }
}

/** What the season, or the rain, has behind the content. Reads the time only when it draws, so nothing is composed again. */
@Composable
fun Modifier.season(): Modifier {
    val time by rememberInfiniteTransition(label = "season")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(CYCLE_MILLIS, easing = LinearEasing)), label = "time")
    Scene.weather?.let { return raining(it) { time } }
    val season = Scene.season
    return drawBehind {
        when (season) {
            Season.WINTER -> for (flake in flakes) drawCircle(Colors.ink, flake.size.dp.toPx() / 2, fallen(flake, time), flake.alpha)
            Season.SPRING -> for (flake in flakes.take(36)) turned(flake, time, flake.size.dp.toPx() * 1.8f) {
                drawOval(PETAL, Offset(-1f, -0.55f), Size(2f, 1.1f), flake.alpha + 0.3f)
            }
            Season.SUMMER -> for (flake in flakes.take(32)) firefly(flake, time)
            Season.AUTUMN -> flakes.take(28).forEachIndexed { i, flake ->
                turned(flake, time, flake.size.dp.toPx() * 2.4f) { drawPath(leafShape, LEAVES[i % LEAVES.size], flake.alpha + 0.35f) }
            }
        }
    }
}

val LEAVES = listOf(Palette.COPPER.light, Palette.GOLD.deep, Palette.COPPER.deep)

fun wave(turns: Float) = sin(2 * PI * turns).toFloat()

private fun DrawScope.fallen(flake: Flake, time: Float): Offset {
    val sway = 12.dp.toPx()
    val margin = 24.dp.toPx()
    val y = (flake.y + time * flake.falls) % 1
    return Offset(flake.x * size.width + wave(time * flake.falls * 2 + flake.x) * sway, y * (size.height + 2 * margin) - margin)
}

private fun DrawScope.turned(flake: Flake, time: Float, scale: Float, draw: DrawScope.() -> Unit) {
    placed(fallen(flake, time), 360 * (time * flake.falls + flake.x), scale, draw)
}

fun DrawScope.placed(center: Offset, degrees: Float, scale: Float, draw: DrawScope.() -> Unit) = withTransform({
    translate(center.x, center.y)
    rotate(degrees, Offset.Zero)
    scale(scale, scale, Offset.Zero)
}, draw)

/** Wanders around its place, and its light comes and goes. */
private fun DrawScope.firefly(flake: Flake, time: Float) {
    val reach = 36.dp.toPx()
    val center = Offset(
        flake.x * size.width + wave(time * flake.falls + flake.y) * reach, flake.y * size.height + wave(time * (flake.falls + 1) + flake.x) * reach,
    )
    val light = wave(time * flake.falls * 3 + flake.x).coerceAtLeast(0.15f)
    glow(center, (1.5f + flake.size / 3).dp.toPx(), light)
}

/** The light of a firefly. */
fun DrawScope.glow(center: Offset, radius: Float, light: Float) {
    drawCircle(Palette.GOLD.light, radius * 4, center, 0.25f * light)
    drawCircle(Palette.GOLD.light, radius, center, 0.2f + 0.8f * light)
}
