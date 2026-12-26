package com.bubbletea.game

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Pure game rules: no Android classes, so everything here runs in ordinary unit tests.
 *
 * There is one rule: three or more touching bubbles of a colour pop. Every level is a drink order to fill, and
 * the order and board bring in one or two exercises at a time: planning, memory, sequences and arithmetic.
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
const val HIDDEN = 16
private const val HIT = 0.86f

fun rowCols(row: Int) = if (row % 2 == 0) COLS else COLS - 1
fun cellX(i: Int) = (i % COLS) + if (i / COLS % 2 == 0) 0.5f else 1f
fun cellY(i: Int) = 0.5f + (i / COLS) * ROW_H
fun value(cell: Int) = cell and 15

/** Everything fixed for one level. Levels are generated from their number, so they never run out. */
class Level(val number: Int) {
    val seed = number * 7919L
    val colors: Int
    val rows: Int
    /** Pieces wanted per colour (index = value); all zero when the order is a sequence. */
    val order = IntArray(10)
    /** Arithmetic: the wanted amounts written as sums, such as "2+5"; null when shown plainly. */
    val sums: Array<String>?
    /** Sequence: colours to pop one after the other; empty when the order is a set of amounts. */
    val pattern: IntArray
    /** How many steps at the end of the sequence are shown as "?". */
    val unknown: Int
    /** Memory: percentage of bubbles that get a lid once the player has studied the board. */
    val lids: Int
    val goal: Int
    val sequence get() = pattern.isNotEmpty()
    /** True when something appears for the first time and deserves an explanation. */
    val introduces = number in intArrayOf(1, 3, 4, 5, 7)

    init {
        // Difficulty levels off long before this; the cap only guards the arithmetic.
        val hard = min(number, 1000)
        val turn = if (number < 8) -1 else (number - 8) % 6
        val inSequence = number == 4 || number == 7 || turn == 1 || turn == 3 || turn == 5
        val withSums = number == 5 || turn == 0 || turn == 4
        val withLids = number == 3 || number == 6 || turn == 2 || turn == 4 || turn == 5
        val rng = Rng(seed)
        colors = if (hard <= 3) 3 else if (hard <= 12) 4 else 5
        rows = min(6, 4 + hard / 6)
        lids = if (withLids) min(30, 20 + hard / 2) else 0
        val names = rng.shuffled(colors).map { it + 1 }
        if (inSequence) {
            // Whole repeats keep the hidden end deducible.
            val units = if (hard == 4) listOf("AB") else if (hard < 12) listOf("AB", "ABC", "AAB")
            else listOf("ABC", "AAB", "ABB", "AABB", "ABCB")
            unknown = if (number == 4 || turn == 3) 0 else if (hard < 14) 1 else 2
            val unit = units[rng.next(units.size)]
            val text = unit.repeat(if (unit.length == 2 && unknown > 0) 3 else 2)
            pattern = IntArray(text.length) { names[text[it] - 'A'] }
            sums = null
            goal = pattern.size
        } else {
            unknown = 0
            pattern = IntArray(0)
            val kinds = if (number == 1) 1 else if (number < 8 || withSums) 2 else 3
            names.take(kinds).forEach { order[it] = min(9, 5 + hard / 5 + rng.next(2)) }
            sums = if (withSums) Array(10) { sum(order[it], hard, rng) } else null
            goal = order.sum()
        }
    }

    private fun sum(n: Int, hard: Int, rng: Rng): String {
        if (n == 0) return ""
        val part = 1 + rng.next(4)
        return when (if (hard < 10) 0 else rng.next(if (hard < 20) 2 else 3)) {
            1 -> "${n + part}−$part"
            2 -> if (n % 2 == 0) "2×${n / 2}" else "2×${n / 2}+1"
            else -> "${n - part}+$part"
        }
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
    /** Pieces collected per colour, or for a sequence the number of steps done in index 0. */
    val got: IntArray,
    val shots: Int,
    val rng: Long,
) {
    fun progress(level: Level): Int =
        if (level.sequence) min(got[0], level.goal) else (1..9).sumOf { min(got[it], level.order[it]) }
    fun won(level: Level) = progress(level) >= level.goal
}

class Shot(
    val path: List<FloatArray>,
    val cell: Int,
    val value: Int,
    val popped: List<Int>,
    val dropped: List<Int>,
    /** Bubbles removed because the pile grew too tall. They do not count. */
    val trimmed: List<Int>,
    /** Colours or lids as they were when the shot landed, before new rows came in. */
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
        for (i in cells.indices) if (cells[i] != 0 && rng.next(100) < level.lids) cells[i] = cells[i] or HIDDEN
        val got = IntArray(10)
        val tray = IntArray(3)
        for (s in 0..2) tray[s] = draw(level, tray, s, got, rng)
        return State(cells, tray, got, 0, rng.state)
    }

    /** Fills the top [n] rows, favouring small clusters so there is something to plan around. */
    private fun fillRows(level: Level, cells: IntArray, n: Int, rng: Rng) {
        for (r in n - 1 downTo 0) for (c in 0 until rowCols(r)) {
            val i = r * COLS + c
            val near = neighbours(i).map { value(cells[it]) }.filter { it != 0 }
            cells[i] = if (near.isNotEmpty() && rng.next(100) < 45) near[rng.next(near.size)]
            else 1 + rng.next(level.colors)
        }
    }

    /** Next bubble for tray slot [slot]: the three always differ, and one is always useful. */
    private fun draw(level: Level, tray: IntArray, slot: Int, got: IntArray, rng: Rng): Int {
        val others = tray.filterIndexed { s, v -> s != slot && v != 0 }
        val useful = useful(level, got)
        val free = (1..level.colors).filter { it !in others }
        val wanted = useful.filter { it in free }
        val pool = if (others.none { it in useful } && wanted.isNotEmpty()) wanted else free
        return pool[rng.next(pool.size)]
    }

    private fun useful(level: Level, got: IntArray): Set<Int> =
        if (level.sequence) setOfNotNull(level.pattern.getOrNull(got[0]))
        else (1..level.colors).filter { got[it] < level.order[it] }.toSet()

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
        cells[at] = v
        // Whatever the shot touches loses its lid, so even a miss teaches something.
        for (n in neighbours(at)) cells[n] = value(cells[n])
        val landed = cells.copyOf()

        val group = group(cells, at)
        val popped = if (group.size >= 3) group else emptyList()
        val gone = popped.map { value(cells[it]) }.toMutableList()
        popped.forEach { cells[it] = 0 }
        val dropped = if (popped.isEmpty()) emptyList() else floating(cells)
        dropped.forEach { gone += value(cells[it]); cells[it] = 0 }

        val got = state.got.copyOf()
        if (!level.sequence) gone.forEach { got[it]++ }
        else if (popped.isNotEmpty() && level.pattern.getOrNull(got[0]) == v) got[0]++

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
        tray[slot] = draw(level, tray, slot, got, rng)
        val next = State(cells, tray, got, state.shots + 1, rng.state)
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

    /** A sensible (not perfect) move: used for hints, the demonstrations and to set par. */
    fun suggest(level: Level, state: State): Move {
        var best = Move(0, 90f)
        var bestScore = -Float.MAX_VALUE
        // The straightest angle wins ties, as it is the easiest to follow.
        val angles = (0..52).map { MIN_ANGLE + it * 3f }.sortedBy { abs(it - 90f) }
        val need = useful(level, state.got)
        val seen = HashSet<Int>()
        for (angle in angles) {
            if (!seen.add(trace(state.cells, angle).cell)) continue
            for (slot in 0..2) {
                val s = shoot(level, state, slot, angle)
                val gain = s.next.progress(level) - state.progress(level)
                var score = gain * 10f - s.cell / COLS * 0.3f
                if (gain == 0) {
                    val v = s.value
                    if (v in need) score += min(group(s.landed, s.cell).size, 2) * 2f
                    if (level.sequence && s.popped.isNotEmpty()) score -= 3f
                    if (s.trimmed.isNotEmpty()) score -= 5f
                }
                if (score > bestScore) { bestScore = score; best = Move(slot, angle) }
            }
        }
        return best
    }

    /** Shots for three stars: what the suggested moves need, plus some breathing room. */
    fun par(level: Level): Int {
        var s = start(level)
        while (!s.won(level) && s.shots < 60) {
            val m = suggest(level, s)
            s = shoot(level, s, m.slot, m.angle).next
        }
        // The suggestions see under the lids; people have to remember.
        return ceil(s.shots * if (level.lids > 0) 1.6f else 1.3f).toInt() + 2
    }

    fun stars(moves: Int, par: Int) = if (moves <= par) 3 else if (moves <= par * 1.6f) 2 else 1
}

/** One spare row below the playing area, where a bubble can land before the pile is trimmed. */
const val ROWS_ALL = ROWS + 1
