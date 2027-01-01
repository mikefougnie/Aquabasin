package com.mikefougnie.aquabasin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GameTest {
    private fun game(free: Boolean = false) = Game(free, 1, random = Random(1))

    private fun ring(g: Game) {
        for (k in 2..6) for ((x, y) in listOf(k to 2, k to 6, 2 to k, 6 to k)) g.height[idx(x, y)] = 2
    }

    @Test fun wallsHoldWater() {
        val g = game()
        ring(g)
        g.water[idx(4, 4)] = 1.5f
        repeat(400) { g.flow() }
        assertEquals(0f, g.drain, 0.001f)
        assertEquals(1.5f, g.water.sum(), 0.05f)
    }

    @Test fun openWaterRunsOffTheEdge() {
        val g = game()
        g.water[idx(0, 5)] = 4f
        repeat(2000) { g.flow() }
        assertTrue(g.drain > 1f)
    }

    @Test fun piecesEventuallyLand() {
        val g = game()
        repeat(3000) { g.update(0.02f) }
        assertTrue(g.pieces >= 2)
    }

    @Test fun freePlayNeverEnds() {
        val g = game(free = true)
        g.drain = 999f
        g.update(0.02f)
        assertFalse(g.over)
        assertEquals(0f, g.drain, 0f)
    }

    @Test fun fullDrainEndsALevelsGame() {
        val g = game()
        g.drain = DRAIN_MAX
        g.update(0.02f)
        assertTrue(g.over)
    }

    @Test fun levelsUpEveryTwentyPieces() {
        val g = game()
        repeat(PER_LEVEL) {
            g.height.fill(0)
            g.land()
        }
        assertEquals(2, g.level)
    }

    @Test fun rotatingStaysOnTheBoard() {
        val g = game()
        repeat(20) { g.move(1, 1) }
        repeat(4) {
            g.rotate()
            assertTrue(g.piece.cells.all { c -> inBoard(g.piece.x + c.x, g.piece.y + c.y) })
        }
    }

    @Test fun squareRingIsDealtAndStaysOnTheBoard() {
        val g = game(free = true)
        var found = false
        repeat(500) {
            if (g.piece.kind != Kind.WATER && g.piece.cells.size == 12) {
                found = true
                repeat(20) { g.move(1, 1) }
                assertTrue(g.piece.cells.all { c -> inBoard(g.piece.x + c.x, g.piece.y + c.y) })
                assertTrue(g.piece.cells.none { it.x in 1..2 && it.y in 1..2 })
            }
            g.land()
        }
        assertTrue(found)
    }

    @Test fun openingIsFiveRandomRaiseBlocks() {
        val openings = (1..40).map { seed ->
            val g = Game(free = true, startLevel = 1, random = kotlin.random.Random(seed))
            (1..5).map {
                assertEquals(Kind.UP, g.piece.kind)
                val cells = g.piece.cells
                g.land()
                cells
            }
        }
        assertTrue(openings.distinct().size > 30)
    }

    @Test fun scoresKeepTheTopTen() {
        var list = emptyList<Score>()
        for (i in 1..15) list = rankScore(list, Score("p$i", i * 10, 1)).first
        assertEquals(10, list.size)
        assertEquals(150, list.first().points)
        assertEquals(0, rankScore(list, Score("low", 5, 1)).second)
    }
}
