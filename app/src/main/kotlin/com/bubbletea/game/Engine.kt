package com.bubbletea.game

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure game rules: no Android classes, so everything here runs in ordinary unit tests.
 *
 * There is one rule: three or more touching bubbles of a colour pop. A level is a short row of colours to pop
 * one after the other.
 *
 * Distances are in bubble diameters; y grows downwards; angles are degrees, 90 = straight up.
 */
const val COLS = 8
const val ROWS = 10
const val ROW_H = 0.8660254f
const val LAUNCH_X = COLS / 2f
const val LAUNCH_Y = 10.7f
const val FIELD_H = 11.5f
const val MIN_ANGLE = 12f
const val MAX_ANGLE = 168f
/** Flag on a cell: a lid hides the colour. */
const val HIDDEN = 16
/** Flag on a cell: still open, but gets a lid with the first shot. */
const val MARKED = 32
private const val HIT = 0.86f

fun rowCols(row: Int) = if (row % 2 == 0) COLS else COLS - 1
fun cellX(i: Int) = (i % COLS) + if (i / COLS % 2 == 0) 0.5f else 1f
/** Colour of a cell without its flags. */
fun value(cell: Int) = cell and 15
fun cellY(i: Int) = 0.5f + (i / COLS) * ROW_H

/** Everything fixed for one level. Levels are generated from their number, so they never run out. */
class Level(val number: Int) {
    val seed = number * 7919L
    val colors = if (number <= 10) 3 else 4
    val rows = if (number <= 3) 3 else if (number <= 20) 4 else 5
    /** True when the last colour is shown as "?", to be worked out from the repeating pattern. */
    val riddle = number >= 11 && number % 2 == 1
    /** Memory: how many bubbles get lids, at most. Never together with a riddle, as those are on odd levels. */
    val lids = if (number < 8 || number % 4 != 0) 0 else if (number < 20) 4 else 6
    /** Colours to pop, one after the other. */
    val order: IntArray
    /** The guided first level is not timed. */
    val timed = number > 1
    /** Bonus time: all three stars in the first half, two in the second, and always at least one. */
    val bonusMs get() = order.size * 20_000L
    fun stars(elapsedMs: Long) = if (!timed || elapsedMs <= bonusMs / 2) 3 else if (elapsedMs <= bonusMs) 2 else 1

    init {
        val rng = Rng(seed)
        val names = rng.shuffled(colors)
        val texts = when {
            number == 1 -> listOf("AB")
            number == 2 -> listOf("ABA")
            number <= 4 -> listOf("ABAB")
            // Whatever is hidden must follow from a pattern already seen repeating.
            riddle -> listOf("ABABA", "ABCABC")
            else -> listOf("ABAB", "ABCA", "ABAC", "ABCB")
        }
        val text = texts[rng.next(texts.size)]
        order = IntArray(text.length) { names[text[it] - 'A'] + 1 }
    }
}

class Rng(var state: Long) {
    fun next(bound: Int): Int {
        state += -0x61c8864680b583ebL
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        z = z xor (z ushr 31)
        return ((z ushr 1) % bound).toInt()
    }
    fun shuffled(n: Int): List<Int> {
        val a = IntArray(n) { it }
        for (i in n - 1 downTo 1) { val j = next(i + 1); val t = a[i]; a[i] = a[j]; a[j] = t }
        return a.toList()
    }
}

/** Immutable once published; every shot yields a new one, which makes undo trivial. */
class State(
    val cells: IntArray,
    val tray: IntArray,
    /** How many colours of the order are done. */
    val done: Int,
    /** True once a wrong guess has uncovered the "?". */
    val revealed: Boolean,
    val shots: Int,
    val rng: Long,
) {
    fun won(level: Level) = done >= level.order.size
}

class Shot(
    val path: List<FloatArray>,
    val cell: Int,
    val value: Int,
    val popped: List<Int>,
    val dropped: List<Int>,
    /** Bubbles removed because the pile grew too tall. They do not count. */
    val trimmed: List<Int>,
    /** The board as it was when the shot landed, before new rows came in. */
    val landed: IntArray,
    val rowsAdded: Int,
    val next: State,
)

class Trace(val path: List<FloatArray>, val cell: Int)

object Engine {
    private val NEIGHBOURS = Array(ROWS_ALL * COLS) { i ->
        val r = i / COLS; val c = i % COLS
        val s = if (r % 2 == 0) -1 else 0
        listOf(r to c - 1, r to c + 1, r - 1 to c + s, r - 1 to c + s + 1, r + 1 to c + s, r + 1 to c + s + 1)
            .filter { (a, b) -> a in 0 until ROWS_ALL && b in 0 until rowCols(a) }
            .map { (a, b) -> a * COLS + b }.toIntArray()
    }
    fun neighbours(i: Int): IntArray = NEIGHBOURS[i]
    fun valid(i: Int) = i % COLS < rowCols(i / COLS)

    fun start(level: Level): State {
        val rng = Rng(level.seed xor 0x5EEDL)
        val cells = IntArray(ROWS_ALL * COLS)
        fillRows(level, cells, level.rows, rng)
        // The first levels are two plain blocks of colour, so that the very first shot already works.
        if (level.number <= 3) {
            for (i in cells.indices) if (cells[i] != 0) cells[i] = level.order[if (i % COLS < 4) 0 else 1]
        } else {
            // Later ones keep a pair of each of the first two colours within reach on the lowest row.
            val low = (level.rows - 1) * COLS
            for (k in 0..1) {
                val at = low + k * 4 + rng.next(2)
                cells[at] = level.order[k]; cells[at + 1] = level.order[k]
                // The second colour is worth remembering, so its pair is always among the lids.
                if (k == 1 && level.lids > 0) { cells[at] += MARKED; cells[at + 1] += MARKED }
            }
            val open = cells.indices.filter { it in low - COLS until low + COLS && cells[it] in 1..9 && cells[it] != level.order[0] }
            rng.shuffled(open.size).take(maxOf(0, level.lids - 2)).forEach { cells[open[it]] += MARKED }
        }
        val tray = IntArray(3)
        for (s in 0..2) tray[s] = draw(level, tray, s, 0, rng)
        return State(cells, tray, 0, false, 0, rng.state)
    }

    /** Fills the top [n] rows, favouring small clusters so there is something to plan around. */
    private fun fillRows(level: Level, cells: IntArray, n: Int, rng: Rng) {
        for (r in n - 1 downTo 0) for (c in 0 until rowCols(r)) {
            val i = r * COLS + c
            val near = neighbours(i).map { value(cells[it]) }.filter { it != 0 }
            cells[i] = if (near.isNotEmpty() && rng.next(100) < 60) near[rng.next(near.size)]
            else 1 + rng.next(level.colors)
        }
    }

    /** Next bubble for tray slot [slot]: the three always differ, and one is always the colour wanted now. */
    private fun draw(level: Level, tray: IntArray, slot: Int, done: Int, rng: Rng): Int {
        val others = tray.filterIndexed { s, v -> s != slot && v != 0 }
        val wanted = level.order.getOrNull(done)
        if (wanted != null && wanted !in others) return wanted
        val free = (1..level.colors).filter { it !in others }
        return free[rng.next(free.size)]
    }

    /** Follows a shot, bouncing off the side walls, to the cell where it comes to rest. */
    fun trace(cells: IntArray, angle: Float): Trace {
        val a = Math.toRadians(angle.coerceIn(MIN_ANGLE, MAX_ANGLE).toDouble())
        val step = 0.05f
        var dx = cos(a).toFloat() * step
        val dy = -sin(a).toFloat() * step
        var x = LAUNCH_X
        var y = LAUNCH_Y
        val path = arrayListOf(floatArrayOf(x, y))
        while (true) {
            x += dx; y += dy
            if (x < 0.5f || x > COLS - 0.5f) {
                x = if (x < 0.5f) 1f - x else 2 * COLS - 1f - x
                dx = -dx
                path += floatArrayOf(x, y)
            }
            if (y <= 0.5f || touches(cells, x, y)) break
        }
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in cells.indices) {
            if (!valid(i) || cells[i] != 0) continue
            if (i >= COLS && neighbours(i).none { cells[it] != 0 }) continue
            val d = hypot(cellX(i) - x, cellY(i) - y)
            if (d < bestD) { bestD = d; best = i }
        }
        path += floatArrayOf(cellX(best), cellY(best))
        return Trace(path, best)
    }

    private fun touches(cells: IntArray, x: Float, y: Float): Boolean {
        val near = ((y - 0.5f) / ROW_H).toInt()
        for (r in max(0, near - 1)..min(ROWS_ALL - 1, near + 2)) for (c in 0 until rowCols(r)) {
            val i = r * COLS + c
            if (cells[i] != 0) {
                val ex = cellX(i) - x; val ey = cellY(i) - y
                if (ex * ex + ey * ey < HIT * HIT) return true
            }
        }
        return false
    }

    fun shoot(level: Level, state: State, slot: Int, angle: Float): Shot {
        val trace = trace(state.cells, angle)
        val cells = state.cells.copyOf()
        val v = state.tray[slot]
        val at = trace.cell
        for (i in cells.indices) if (cells[i] and MARKED != 0) cells[i] = value(cells[i]) or HIDDEN
        cells[at] = v
        // Whatever the shot touches loses its lid, so even a miss helps.
        for (n in neighbours(at)) cells[n] = value(cells[n])
        val landed = cells.copyOf()

        val group = group(cells, at)
        val popped = if (group.size >= 3) group else emptyList()
        popped.forEach { cells[it] = 0 }
        val dropped = if (popped.isEmpty()) emptyList() else floating(cells)
        dropped.forEach { cells[it] = 0 }

        val right = popped.isNotEmpty() && level.order.getOrNull(state.done) == v
        val done = if (right) state.done + 1 else state.done
        val revealed = state.revealed || popped.isNotEmpty() && !right && state.done == level.order.size - 1

        // Never a game over: a pile that gets too tall simply sheds its lowest rows.
        var trimmed = emptyList<Int>()
        if (at / COLS >= ROWS && cells[at] != 0) {
            trimmed = cells.indices.filter { it / COLS >= ROWS - 3 && cells[it] != 0 }
            trimmed.forEach { cells[it] = 0 }
        }

        val rng = Rng(state.rng)
        var added = 0
        while (cells.count { it != 0 } < 12) {
            // Two rows at a time keeps the odd/even stagger intact.
            cells.copyInto(cells, 2 * COLS, 0, cells.size - 2 * COLS)
            cells.fill(0, 0, 2 * COLS)
            fillRows(level, cells, 2, rng)
            added += 2
        }
        val tray = state.tray.copyOf()
        tray[slot] = 0
        tray[slot] = draw(level, tray, slot, done, rng)
        val next = State(cells, tray, done, revealed, state.shots + 1, rng.state)
        return Shot(trace.path, at, v, popped, dropped, trimmed, landed, added, next)
    }

    fun group(cells: IntArray, start: Int): List<Int> {
        val v = value(cells[start])
        val out = arrayListOf(start)
        var k = 0
        while (k < out.size) for (n in neighbours(out[k++])) if (value(cells[n]) == v && n !in out) out += n
        return out
    }

    private fun floating(cells: IntArray): List<Int> {
        val held = BooleanArray(cells.size)
        val queue = ArrayList<Int>()
        for (c in 0 until COLS) if (cells[c] != 0) { held[c] = true; queue += c }
        var k = 0
        while (k < queue.size) for (n in neighbours(queue[k++])) if (cells[n] != 0 && !held[n]) { held[n] = true; queue += n }
        return cells.indices.filter { cells[it] != 0 && !held[it] }
    }

    class Move(val slot: Int, val angle: Float)

    /** A sensible (not perfect) move: used for hints and the demonstration. */
    fun suggest(level: Level, state: State): Move {
        var best = Move(0, 90f)
        var bestScore = -Float.MAX_VALUE
        // The straightest angle wins ties, as it is the easiest to follow.
        val angles = (0..52).map { MIN_ANGLE + it * 3f }.sortedBy { abs(it - 90f) }
        val want = level.order.getOrNull(state.done)
        val seen = HashSet<Int>()
        for (angle in angles) {
            if (!seen.add(trace(state.cells, angle).cell)) continue
            for (slot in 0..2) {
                val s = shoot(level, state, slot, angle)
                val gain = s.next.done - state.done
                var score = gain * 10f - s.cell / COLS * 0.3f
                if (gain == 0) {
                    val v = s.value
                    if (v == want) score += min(group(s.landed, s.cell).size, 2) * 2f
                    if (s.popped.isNotEmpty()) score -= 3f
                    if (s.trimmed.isNotEmpty()) score -= 5f
                }
                if (score > bestScore) { bestScore = score; best = Move(slot, angle) }
            }
        }
        return best
    }
}

/** One spare row below the playing area, where a bubble can land before the pile is trimmed. */
const val ROWS_ALL = ROWS + 1
