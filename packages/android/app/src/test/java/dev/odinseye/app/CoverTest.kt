package dev.odinseye.app

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverTest {
    @Test
    fun aFastFingerSweepsTheSnowOfAllItsWayAndNothingElse() {
        val pile = Pile(Random(1))
        val before = pile.heights.copyOf()
        pile.sweep(100f, 200f, 380f)
        for (i in before.indices) when (380f * i / (before.size - 1)) {
            in 100f..200f -> assertEquals(0f, pile.heights[i], 0f)
            !in 84f..216f -> assertEquals(before[i], pile.heights[i], 0f)
        }
        assertTrue(pile.grains.isNotEmpty())
    }

    @Test
    fun theSnowSettlesAndFillsUpAgain() {
        val pile = Pile(Random(1))
        pile.sweep(100f, 200f, 380f)
        repeat(60 * 90) { pile.step(1 / 60f) }
        assertTrue(pile.isFull)
        assertNull(pile.wait)
        assertTrue(pile.grains.isEmpty())
    }

    @Test
    fun petalsAndLeavesFlyFromTheFingerAndOthersFall() {
        for (isLeaves in listOf(true, false)) {
            val litter = Litter(isLeaves, Random(1))
            assertNull(litter.wait)
            litter.sweep(100f, 200f, 380f)
            for (piece in litter.pieces) {
                assertEquals(piece.at * 380 in 87f..213f, piece.state == Piece.State.FLYING)
            }
            repeat(60 * 3) { litter.step(1 / 60f) }
            assertTrue(litter.pieces.any { it.state == Piece.State.AWAY })
            assertTrue(litter.wait!! > 1000) // Nothing is drawn until the next one falls.
            repeat(60 * 70) { litter.step(1 / 60f) }
            assertTrue(litter.pieces.all { it.state == Piece.State.LYING })
            assertNull(litter.wait)
        }
    }

    @Test
    fun theGrassAndItsFirefliesGoBackToTheirPlace() {
        val meadow = Meadow(Random(1))
        meadow.sweep(0f, 380f, 380f)
        assertEquals(0L, meadow.wait)
        assertTrue(meadow.fireflies.all { it.away > 0 })
        meadow.step(0.05f)
        assertTrue(meadow.blades.all { it.bend > 0 })
        repeat(20 * 10) { meadow.step(0.05f) }
        assertTrue(meadow.wait > 0)
        assertTrue(meadow.fireflies.all { it.away == 0f })
    }
}
