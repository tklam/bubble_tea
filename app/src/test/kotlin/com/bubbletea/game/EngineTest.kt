package com.bubbletea.game

import org.junit.Assert.*
import org.junit.Test

class EngineTest {
    private fun board(vararg at: Pair<Int, Int>) = IntArray(ROWS_ALL * COLS).also { a -> at.forEach { (i, v) -> a[i] = v } }
    private fun state(cells: IntArray, vararg tray: Int) = State(cells, tray, 0, false, 0, 1L)

    private fun solve(n: Int): Int {
        val level = Level(n)
        var s = Engine.start(level)
        while (!s.won(level) && s.shots < 60) s = Engine.suggest(level, s).let { Engine.shoot(level, s, it.slot, it.angle) }.next
        assertTrue("$n not finished", s.won(level))
        return s.shots
    }

    @Test fun levelsAreShort() {
        val shots = (1..300).map { solve(it) }
        println("shots ${shots.take(50)} average ${shots.average()} max ${shots.max()}")
        assertTrue(shots.average() < 9)
    }

    @Test fun firstLevelsTakeOneShotPerColour() {
        for (n in 1..2) assertEquals(Level(n).order.size, solve(n))
    }

    @Test fun theFirstColourCanAlwaysBePoppedAtOnce() {
        for (n in 1..300) {
            val level = Level(n)
            val s = Engine.start(level)
            assertEquals("level $n", 1, Engine.suggest(level, s).let { Engine.shoot(level, s, it.slot, it.angle) }.next.done)
        }
    }

    @Test fun levelsNeverRunOut() {
        for (n in (300..3000 step 7) + listOf(9_999, 100_000, 1_000_000, Int.MAX_VALUE - 1)) solve(n)
    }

    @Test fun randomPlayKeepsTheBoardValid() {
        for (n in 1..40) {
            val level = Level(n)
            var s = Engine.start(level)
            val rng = Rng(n.toLong())
            repeat(80) {
                assertEquals("tray values differ", 3, s.tray.toSet().size)
                s = Engine.shoot(level, s, rng.next(3), 12f + rng.next(157)).next
                s.cells.forEachIndexed { i, c ->
                    if (c != 0) { assertTrue(Engine.valid(i)); assertTrue(i / COLS < ROWS); assertTrue(value(c) in 1..level.colors) }
                }
                assertTrue(s.cells.count { it != 0 } >= 12)
            }
        }
    }

    @Test fun threeAlikePopAndCutOffBubblesFall() {
        // Two reds hang from the ceiling at columns 3 and 4; a blue hangs only from them.
        val top = (0 until 8).map { it to if (it == 3 || it == 4) 1 else 2 + it % 2 }.toTypedArray()
        val s = state(board(*top, 11 to 3), 1, 2, 3)
        val shot = Engine.shoot(Level(1), s, 0, 100f)
        if (shot.popped.isNotEmpty()) assertTrue(shot.popped.containsAll(listOf(3, 4)))
        val direct = Engine.shoot(Level(1), state(board(3 to 1, 4 to 1), 1, 2, 3), 0, 90f)
        assertEquals(3, direct.popped.size)
        val hang = Engine.shoot(Level(1), state(board(3 to 1, 4 to 1, 10 to 2, 11 to 1), 1, 2, 3), 0, 90f)
        assertEquals(setOf(3, 4, 11), hang.popped.toSet() - hang.cell)
        assertEquals(listOf(10), hang.dropped)
    }

    @Test fun onlyTheRightColourCounts() {
        val level = Level(1)
        val want = level.order[0]
        val other = level.order[1]
        val good = Engine.shoot(level, state(board(3 to want, 4 to want), want, other, 9), 0, 90f)
        assertEquals(1, good.next.done)
        val bad = Engine.shoot(level, state(board(3 to other, 4 to other), want, other, 9), 1, 90f)
        assertEquals(3, bad.popped.size)
        assertEquals(0, bad.next.done)
    }

    @Test fun oneWrongGuessRevealsTheRiddle() {
        val level = Level(11)
        assertTrue(level.riddle)
        val last = level.order.size - 1
        val wrong = level.order[last] % 4 + 1
        val s = State(board(3 to wrong, 4 to wrong), intArrayOf(wrong, level.order[last], 9), last, false, 0, 1L)
        val shot = Engine.shoot(level, s, 0, 90f)
        assertTrue(shot.next.revealed)
        assertEquals(last, shot.next.done)
    }

    @Test fun everyRiddleFollowsFromWhatIsShown() {
        for (n in 1..300) Level(n).takeIf { it.riddle }?.let { l ->
            val shown = l.order.size - 1
            val period = (1 until shown).first { p -> (p until shown).all { l.order[it] == l.order[it - p] } }
            assertEquals("level $n", l.order[shown - period], l.order[shown])
        }
    }

    @Test fun starsShrinkWithTimeButNeverRunOut() {
        val l = Level(2)
        assertEquals(listOf(3, 3, 2, 2, 1, 1), listOf(0, l.bonusMs / 2, l.bonusMs / 2 + 1, l.bonusMs, l.bonusMs + 1, Long.MAX_VALUE).map { l.stars(it) })
        assertEquals(3, Level(1).stars(Long.MAX_VALUE))
    }

    @Test fun lidsCloseWithTheFirstShotAndOpenWhenTouched() {
        assertTrue((1..60).none { Level(it).lids > 0 && Level(it).riddle })
        for (n in 8..200 step 4) {
            val level = Level(n)
            val s = Engine.start(level)
            val marked = s.cells.indices.filter { s.cells[it] and MARKED != 0 }
            assertTrue("level $n has ${marked.size} lids", marked.size in 3..level.lids)
            assertTrue(marked.count { value(s.cells[it]) == level.order[1] } >= 2)
            val shot = Engine.suggest(level, s).let { Engine.shoot(level, s, it.slot, it.angle) }
            assertTrue(shot.landed.none { it and MARKED != 0 })
            for (i in marked) assertEquals(i !in Engine.neighbours(shot.cell), shot.landed[i] and HIDDEN != 0)
        }
        val hidden = Engine.shoot(Level(1), state(board(3 to (1 or HIDDEN), 4 to (1 or HIDDEN)), 1, 2, 3), 0, 90f)
        assertEquals("hidden bubbles match too", 3, hidden.popped.size)
    }

    @Test fun shotsBounceOffTheWalls() {
        val t = Engine.trace(IntArray(ROWS_ALL * COLS), 20f)
        assertTrue(t.path.size > 3)
        assertTrue(t.path.all { it[0] in 0.45f..7.55f })
    }
}
