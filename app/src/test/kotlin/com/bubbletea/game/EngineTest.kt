package com.bubbletea.game

import org.junit.Assert.*
import org.junit.Test

class EngineTest {
    private fun board(vararg at: Pair<Int, Int>) = IntArray(ROWS_ALL * COLS).also { a -> at.forEach { (i, v) -> a[i] = v } }
    private fun state(cells: IntArray, vararg tray: Int) = State(cells, tray, IntArray(10), 0, 1L)

    @Test fun everyLevelCanBeFinished() {
        val pars = (1..200).map { n -> Engine.par(Level(n)).also { assertTrue("$n not finished, par $it", it < 80) } }
        println("pars ${pars.take(50)}")
    }

    @Test fun levelsNeverRunOut() {
        for (n in (200..3000 step 7) + listOf(9_999, 100_000, 1_000_000, Int.MAX_VALUE - 1)) {
            val level = Level(n)
            assertTrue("$n", level.goal > 0 && level.rows in 1..6)
            assertTrue("$n not finished", Engine.par(level) < 80)
        }
    }

    @Test fun exercisesArriveOneAtATime() {
        fun kinds(l: Level) = setOfNotNull("sums".takeIf { l.sums != null }, "lids".takeIf { l.lids > 0 },
            "sequence".takeIf { l.sequence }, "unknown".takeIf { l.unknown > 0 })
        val seen = HashSet<String>()
        for (n in 1..200) {
            val fresh = kinds(Level(n)) - seen
            assertTrue("level $n brings $fresh", fresh.size <= 1)
            if (fresh.isNotEmpty()) assertTrue("level $n explains $fresh", Level(n).introduces)
            seen += fresh
        }
        assertEquals(4, seen.size)
    }

    @Test fun sumsEqualTheOrder() {
        for (n in 1..300) Level(n).let { l ->
            l.sums?.forEachIndexed { v, text ->
                if (l.order[v] == 0) return@forEachIndexed
                val total = Regex("(\\d+)(?:([+−×])(\\d+))(?:\\+(\\d+))?").matchEntire(text)!!.groupValues.let { (_, a, op, b, c) ->
                    val x = a.toInt(); val y = b.toInt()
                    (if (op == "+") x + y else if (op == "−") x - y else x * y) + (c.toIntOrNull() ?: 0)
                }
                assertEquals("level $n $text", l.order[v], total)
            }
        }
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

    @Test fun touchingALidRevealsIt() {
        val s = state(board(3 to (1 or HIDDEN), 4 to (2 or HIDDEN), 7 to (3 or HIDDEN)), 3, 1, 2)
        val shot = Engine.shoot(Level(3), s, 0, 90f)
        assertEquals(1, shot.landed[3]); assertEquals(2, shot.landed[4])
        assertEquals(3 or HIDDEN, shot.landed[7])
    }

    @Test fun patternOnlyAdvancesOnTheRightColour() {
        val level = Level(4)
        val want = level.pattern[0]
        val other = (1..4).first { it != want }
        val good = Engine.shoot(level, state(board(3 to want, 4 to want), want, other, 9), 0, 90f)
        assertEquals(1, good.next.got[0])
        val bad = Engine.shoot(level, state(board(3 to other, 4 to other), want, other, 9), 1, 90f)
        assertEquals(3, bad.popped.size)
        assertEquals(0, bad.next.got[0])
    }

    @Test fun hiddenEndOfEveryPatternFollowsFromWhatIsShown() {
        for (n in 1..300) {
            val l = Level(n)
            if (!l.sequence) continue
            val shown = l.pattern.size - l.unknown
            // The shortest repeat that fits the visible part must predict the hidden part.
            val period = (1..shown).first { p -> (p until shown).all { l.pattern[it] == l.pattern[it - p] } }
            for (i in shown until l.pattern.size) assertEquals("level $n", l.pattern[i - period], l.pattern[i])
        }
    }

    @Test fun shotsBounceOffTheWalls() {
        val t = Engine.trace(IntArray(ROWS_ALL * COLS), 20f)
        assertTrue(t.path.size > 3)
        assertTrue(t.path.all { it[0] in 0.45f..7.55f })
    }
}
