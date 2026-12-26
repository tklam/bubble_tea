package com.bubbletea.game

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.bubbletea.game.Art.Icon
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** The whole interface: touch or drag to aim, lift to shoot, slide down below the launcher to cancel. */
@SuppressLint("ViewConstructor")
class GameView(context: Context) : View(context) {
    enum class Scene { HOME, PLAY, WIN }

    val sound = Sound()
    var onSceneChanged: () -> Unit = {}
    var scene = Scene.HOME
        private set(value) {
            field = value
            keepScreenOn = value != Scene.HOME
            onSceneChanged()
            invalidate()
        }
    var game: Game? = null
        private set
    var slot = 1
        private set
    /** Direction being aimed, or null while no finger is aiming. */
    var angle: Float? = null
        private set

    private val store = Store(context)
    private val art = Art()
    private class Button(val x: Float, val y: Float, val r: Float, val action: () -> Unit)
    private val buttons = ArrayList<Button>()

    private var padL = 0; private var padT = 0; private var padR = 0; private var padB = 0
    /** One bubble diameter in pixels; the layout is measured in it. */
    private var u = 1f
    private var ox = 0f
    private var topY = 0f
    private var fieldY = 0f
    private var trayY = 0f

    private class Flight(val shot: Shot, val before: State, val slot: Int, val start: Long) {
        val lengths = shot.path.zipWithNext { a, b -> hypot(b[0] - a[0], b[1] - a[1]) }
        val flyMs = (lengths.sum() / 22f * 1000).toLong().coerceAtLeast(150)
        val fallMs = if (shot.popped.isEmpty() && shot.trimmed.isEmpty()) 60L else if (shot.next.done > before.done) 700L else 450L
        val earned = shot.next.done > before.done
        var landed = false
    }
    private var flight: Flight? = null
    private var rowsAt = LONG_AGO
    private var wonAt = LONG_AGO
    private var touchedAt = 0L
    /** The clock waits for the first touch, so studying a new board costs nothing. */
    private var ticking = false
    private var tickedAt = 0L
    private var wonStars = 0
    var hint: Engine.Move? = null
        private set
    private var pressed: Button? = null
    /** Recent aims with their times, to undo the twitch of a lifting finger. */
    private val aims = ArrayList<Pair<Long, Float>>()

    init { sound.muted = store.muted }

    val canGoBack get() = scene != Scene.HOME
    fun goBack() {
        flight = null; game = null; angle = null
        scene = Scene.HOME
    }

    // ---- Layout -------------------------------------------------------------------------------------------

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= 30) {
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            padL = i.left; padT = i.top; padR = i.right; padB = i.bottom
        } else @Suppress("DEPRECATION") {
            padL = insets.systemWindowInsetLeft; padT = insets.systemWindowInsetTop
            padR = insets.systemWindowInsetRight; padB = insets.systemWindowInsetBottom
        }
        measureBoard()
        return insets
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = measureBoard()

    private fun measureBoard() {
        if (width == 0 || height == 0) return
        val w = (width - padL - padR).toFloat()
        val h = (height - padT - padB).toFloat()
        u = min(w / (COLS + .1f), h / (TOP_H + TIME_H + FIELD_H + TRAY_H))
        ox = padL + (w - COLS * u) / 2
        val spare = h - (TOP_H + TIME_H + FIELD_H + TRAY_H) * u
        topY = padT + spare * .3f
        fieldY = topY + (TOP_H + TIME_H) * u + spare * .2f
        trayY = fieldY + FIELD_H * u + spare * .25f
        invalidate()
    }

    private fun px(x: Float) = ox + x * u
    private fun py(y: Float) = fieldY + y * u

    /** Screen positions of the controls; also used by tests to touch what a player would. */
    fun launcher() = px(LAUNCH_X) to py(LAUNCH_Y)
    fun trayCentre(s: Int) = px(4f + (s - 1) * 1.6f) to trayY + TRAY_H * u / 2
    fun playButton() = padL + (width - padL - padR) / 2f to padT + (height - padT - padB) * .73f
    fun nextButton() = px(4f) to py(7.8f)
    fun aimPoint(a: Float): Pair<Float, Float> {
        val y = Engine.trace(game!!.state.cells, a).path[1][1]
        // Stay on the line of the shot: the centre of the landing cell can be a few degrees off it.
        val x = LAUNCH_X + (LAUNCH_Y - y) / tan(Math.toRadians(a.toDouble())).toFloat()
        return px(x) to py(y)
    }

    // ---- Playing ------------------------------------------------------------------------------------------

    fun open() = begin(store.resume() ?: Game(Level(store.level)))

    private fun begin(g: Game) {
        game = g
        slot = 1; angle = null; hint = null; flight = null
        ticking = g.elapsed > 0
        touchedAt = now()
        scene = Scene.PLAY
        demonstrate()
    }

    /** The first level is played along with a pointing hand; there are no instructions to read. */
    private fun demonstrate() {
        if (game?.level?.number == 1) showHint()
    }

    private fun showHint() {
        val g = game ?: return
        if (flight == null) hint = Engine.suggest(g.level, g.state)
    }

    private fun undo() {
        val g = game ?: return
        if (flight != null || !g.canUndo) return
        g.undo()
        hint = null
        store.save(g)
    }

    private fun select(s: Int) {
        if (flight != null) return
        slot = s
        sound.play(Sound.Tone.SELECT)
    }

    private fun fire(a: Float) {
        val g = game ?: return
        if (flight != null || g.state.won(g.level)) return
        val before = g.state
        flight = Flight(g.shoot(slot, a), before, slot, now())
        hint = null
        if (g.state.won(g.level)) {
            wonStars = g.level.stars(g.elapsed)
            store.won(g.level.number, wonStars)
        } else store.save(g)
    }

    /** Runs only while the player can act. Long gaps between frames, as after a phone call, are not counted. */
    private fun tick(g: Game) {
        val step = (now() - tickedAt).coerceIn(0, 200)
        tickedAt = now()
        if (ticking && scene == Scene.PLAY && flight == null && hint == null && g.level.timed) g.elapsed += step
    }

    private fun advance() {
        val g = game ?: return
        tick(g)
        val f = flight
        if (f == null) {
            // Someone who is stuck gets help without having to ask for it.
            if (scene == Scene.PLAY && hint == null && angle == null && now() - touchedAt > IDLE_MS) showHint()
            return
        }
        val t = now() - f.start
        if (t >= f.flyMs && !f.landed) {
            f.landed = true
            sound.play(if (f.earned) Sound.Tone.GOOD else if (f.shot.popped.isNotEmpty()) Sound.Tone.POP else Sound.Tone.LAND)
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
        if (t >= f.flyMs + f.fallMs) {
            flight = null
            touchedAt = now()
            if (f.shot.rowsAdded > 0) rowsAt = now()
            if (g.state.won(g.level)) {
                wonAt = now()
                sound.play(Sound.Tone.WIN)
                scene = Scene.WIN
            } else demonstrate()
        }
    }

    // ---- Touch --------------------------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        touchedAt = now()
        if (scene == Scene.PLAY) ticking = true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Generous targets: the nearest button within reach wins.
                pressed = buttons.filter { hypot(e.x - it.x, e.y - it.y) < it.r * 1.25f }
                    .minByOrNull { hypot(e.x - it.x, e.y - it.y) / it.r }
                aims.clear()
                angle = null
                val onBoard = e.y > fieldY && e.y < py(LAUNCH_Y - .3f)
                if (pressed == null && scene == Scene.PLAY && flight == null && onBoard) aim(e)
            }
            MotionEvent.ACTION_MOVE -> if (aims.isNotEmpty()) aim(e)
            MotionEvent.ACTION_UP -> {
                val b = pressed
                if (b != null && hypot(e.x - b.x, e.y - b.y) < b.r * 1.9f) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    b.action()
                }
                if (angle != null) fire((aims.lastOrNull { e.eventTime - it.first >= 80 } ?: aims.first()).second)
                endTouch()
            }
            MotionEvent.ACTION_CANCEL -> endTouch()
        }
        invalidate()
        return true
    }

    private fun endTouch() { pressed = null; angle = null; aims.clear() }

    private fun aim(e: MotionEvent) {
        val dy = py(LAUNCH_Y) - e.y
        if (dy < u * .1f) { angle = null; return }
        var a = Math.toDegrees(atan2(dy, e.x - px(LAUNCH_X)).toDouble()).toFloat().coerceIn(MIN_ANGLE, MAX_ANGLE)
        hint?.let { if (it.slot == slot && abs(a - it.angle) < 5f) a = it.angle }
        angle = a
        aims += e.eventTime to a
    }

    // ---- Drawing ------------------------------------------------------------------------------------------

    private fun now() = SystemClock.uptimeMillis()
    private fun iconButton(c: Canvas, x: Float, y: Float, r: Float, icon: Icon, color: Int, enabled: Boolean = true, action: () -> Unit) {
        art.button(c, x, y, r, icon, color, enabled)
        if (enabled) buttons += Button(x, y, r, action)
    }

    override fun onDraw(c: Canvas) {
        advance()
        buttons.clear()
        c.drawColor(CREAM)
        if (scene == Scene.HOME) drawHome(c) else drawPlay(c)
        if (scene == Scene.WIN) drawWin(c)
        // The buttons and the pointing hand pulse gently, so redraw those at a slower rate.
        if (flight != null || now() - rowsAt < 500 || now() - wonAt < 1500) postInvalidateOnAnimation() else postInvalidateDelayed(50)
    }

    private fun pulse() = (sin(now() / 260.0).toFloat() + 1) / 2

    private fun drawHome(c: Canvas) {
        val h = (height - padT - padB).toFloat()
        val (x, playY) = playButton()
        for (i in 1..4) art.bubble(c, x + (i - 2.5f) * u * 1.5f, padT + h * .1f, u * .7f, i)
        val r = min(u * 2.5f, h * .16f)
        art.cup(c, x, padT + h * .37f, r, .8f)
        art.label(c, store.level.toString(), x, padT + h * .37f + r * .25f, r * .62f, Art.INK)
        art.star(c, x - u * .6f, padT + h * .585f, u * .42f, true)
        art.label(c, store.stars.toString(), x, padT + h * .585f, u * .8f, Art.INK, align = Paint.Align.LEFT)
        iconButton(c, x, playY, u * (1.4f + .05f * pulse()), Icon.NEXT, Art.GREEN) { open() }
        iconButton(c, x, height - padB - u * .95f, u * .7f, if (store.muted) Icon.MUTED else Icon.SOUND, Art.BROWN) {
            store.muted = !store.muted
            sound.muted = store.muted
            sound.play(Sound.Tone.SELECT)
        }
    }

    private fun drawPlay(c: Canvas) {
        val g = game ?: return
        val f = flight
        val shown = f?.before ?: g.state
        drawOrder(c, g.level, shown)
        if (g.level.timed) drawTime(c, g)
        art.card(c, px(0f) - u * .05f, fieldY, px(8f) + u * .05f, py(FIELD_H), 0xFFE6F2EC.toInt(), u * .3f)
        c.save()
        c.clipRect(px(0f) - u * .05f, fieldY, px(8f) + u * .05f, py(FIELD_H))
        drawBoard(c, g.level, shown, f)
        c.restore()
        if (f != null && f.landed && f.earned) drawCollected(c, g.level, f)
        if (f == null) {
            val (x, y) = launcher()
            art.disc(c, x, y, u * .66f, Art.GREEN)
            art.disc(c, x, y, u * .57f, 0xFFFFFFFF.toInt())
            art.bubble(c, x, y, u * .5f, shown.tray[slot])
        }
        drawTray(c, g, shown, f)
        if (scene == Scene.PLAY && f == null && angle == null) drawHint(c)
    }

    /** Horizontal place of step [i] in the row of colours when step [now] is the current, wider one. */
    private fun orderX(l: Level, i: Int, now: Int): Float {
        fun w(k: Int) = if (k == now) 1.75f else .82f
        val all = l.order.indices.sumOf { w(it).toDouble() }.toFloat()
        return 4.72f - all / 2 + (0 until i).sumOf { w(it).toDouble() }.toFloat() + w(i) / 2
    }
    private fun orderY() = topY + TOP_H * u / 2
    private fun hidden(l: Level, s: State, i: Int) = l.riddle && i == l.order.size - 1 && i >= s.done && !s.revealed

    /** The one instruction in the game: the current colour is shown as the three touching bubbles to make. */
    private fun drawOrder(c: Canvas, l: Level, s: State) {
        val y = orderY()
        iconButton(c, px(.72f), y, u * .62f, Icon.HOME, Art.BROWN) { goBack() }
        art.card(c, px(1.5f), y - u * .93f, px(7.95f), y + u * .93f, 0xFFFFFFFF.toInt(), u * .4f)
        for (i in l.order.indices) {
            val x = px(orderX(l, i, s.done))
            if (i == s.done) {
                art.disc(c, x, y, u * .86f, GLOW)
                art.disc(c, x, y, u * .78f, 0xFFFFF3D0.toInt())
                for ((dx, dy) in TRIO) {
                    if (hidden(l, s, i)) art.unknown(c, x + dx * u, y + dy * u, u * .36f)
                    else art.bubble(c, x + dx * u, y + dy * u, u * .36f, l.order[i])
                }
            } else {
                if (hidden(l, s, i)) art.unknown(c, x, y, u * .36f)
                else art.bubble(c, x, y, u * .36f, l.order[i], if (i < s.done) 80 else 255)
                if (i < s.done) art.icon(c, x, y, u * .24f, Icon.CHECK, Art.INK)
            }
        }
    }

    /** Draining bar: a star is lost when the bar shrinks past it. The first star stays whatever happens. */
    private fun drawTime(c: Canvas, g: Game) {
        val y = fieldY - TIME_H * u * .5f
        val left = (1 - g.elapsed / g.level.bonusMs.toFloat()).coerceIn(0f, 1f)
        val a = px(1.3f); val b = px(7.7f)
        art.card(c, a, y - u * .14f, b, y + u * .14f, 0xFFE3D8C8.toInt(), u * .14f)
        if (left > 0) art.card(c, a, y - u * .14f, a + maxOf(u * .28f, (b - a) * left), y + u * .14f, 0xFF4E9A8A.toInt(), u * .14f)
        val stars = g.level.stars(g.elapsed)
        art.star(c, px(.5f), y, u * .32f, true)
        art.star(c, a, y, u * .32f, stars >= 2)
        art.star(c, (a + b) / 2, y, u * .32f, stars >= 3)
    }

    /** Bubbles that earned a step fly up into the row, showing what the shot was for. */
    private fun drawCollected(c: Canvas, l: Level, f: Flight) {
        val t = ((now() - f.start - f.flyMs) / f.fallMs.toFloat()).coerceIn(0f, 1f)
        val k = t * t * (3 - 2 * t)
        val tx = px(orderX(l, f.before.done, f.before.done)); val ty = orderY()
        for (i in f.shot.popped) {
            val x = px(cellX(i)); val y = py(cellY(i))
            art.bubble(c, x + (tx - x) * k, y + (ty - y) * k, u * (.5f - .14f * k), f.shot.value)
        }
    }

    private fun drawBoard(c: Canvas, l: Level, s: State, f: Flight?) {
        val r = u * .5f
        val landed = f != null && f.landed
        val cells = if (landed) f!!.shot.landed else s.cells
        val slide = if (f == null) (1 - (now() - rowsAt) / 400f).coerceIn(0f, 1f) * -2 * ROW_H else 0f
        val fall = if (landed) ((now() - f!!.start - f.flyMs) / f.fallMs.toFloat()).coerceIn(0f, 1f) else 0f

        // A soft glow behind the wanted colour ties the row above to the board, unless that would solve the riddle.
        if (f == null && s.done < l.order.size && !hidden(l, s, s.done)) for (i in cells.indices)
            if (cells[i] and HIDDEN == 0 && value(cells[i]) == l.order[s.done]) art.disc(c, px(cellX(i)), py(cellY(i) + slide), r * (1.14f + .1f * pulse()), GLOW)
        val peeking = if (f == null) peekingLid(cells) else -1
        angle?.let { drawAim(c, s, it, r) }
        for (i in cells.indices) {
            if (cells[i] == 0) continue
            val x = px(cellX(i)); val y = py(cellY(i) + slide)
            when {
                landed && f!!.earned && i in f.shot.popped -> Unit
                landed && i in f!!.shot.popped -> {
                    art.bubble(c, x, y, r * (1 + fall * .35f), value(cells[i]), (255 * (1 - fall)).toInt())
                    art.ring(c, x, y, r * (1 + fall * .6f), (0x00FFFFFF and Art.INK) or ((160 * (1 - fall)).toInt() shl 24), u * .05f)
                }
                landed && (i in f!!.shot.dropped || i in f.shot.trimmed) -> art.bubble(c, x, y + fall * fall * u * 9, r, value(cells[i]))
                cells[i] and HIDDEN != 0 -> {
                    // Just after the first shot the lids close over their bubbles.
                    val closing = landed && s.cells[i] and MARKED != 0
                    val open = if (closing) 1 - fall else if (i == peeking) peekAmount() else 0f
                    if (open > 0) art.bubble(c, x, y, r, value(cells[i]))
                    art.lid(c, x + r * .55f * open, y + r * .55f * open, r * (1 - .55f * open))
                }
                else -> {
                    art.bubble(c, x, y, r, value(cells[i]))
                    if (cells[i] and MARKED != 0) art.lid(c, x + r * .55f, y + r * .55f, r * (.42f + .08f * pulse()))
                }
            }
        }
        if (f != null && !landed) {
            var left = f.lengths.sum() * (now() - f.start) / f.flyMs
            var k = 0
            while (k < f.lengths.size - 1 && left > f.lengths[k]) left -= f.lengths[k++]
            val a = f.shot.path[k]; val b = f.shot.path[k + 1]
            val q = if (f.lengths[k] > 0) (left / f.lengths[k]).coerceIn(0f, 1f) else 1f
            art.bubble(c, px(a[0] + (b[0] - a[0]) * q), py(a[1] + (b[1] - a[1]) * q), r, f.shot.value)
        }
    }

    /** The lids take turns to lift for a moment, as a reminder: one every [PEEK_EVERY_MS]. */
    fun peekingLid(cells: IntArray): Int {
        val lids = cells.indices.filter { cells[it] and HIDDEN != 0 }
        return if (lids.isEmpty()) -1 else lids[(now() / PEEK_EVERY_MS % lids.size).toInt()]
    }

    /** How far the lifting lid is open, 0 to 1: closed for most of the turn, then up, a pause, and down. */
    private fun peekAmount(): Float {
        val t = now() % PEEK_EVERY_MS - (PEEK_EVERY_MS - PEEK_MS)
        return min(t / 250f, (PEEK_MS - t) / 250f).coerceIn(0f, 1f)
    }

    private fun drawAim(c: Canvas, s: State, a: Float, r: Float) {
        val t = Engine.trace(s.cells, a)
        val p = Path()
        t.path.forEachIndexed { i, q -> if (i == 0) p.moveTo(px(q[0]), py(q[1])) else p.lineTo(px(q[0]), py(q[1])) }
        art.guide(c, p, u, 0xFF6D8579.toInt())
        art.bubble(c, px(cellX(t.cell)), py(cellY(t.cell)), r, s.tray[slot], 130)
        art.ring(c, px(cellX(t.cell)), py(cellY(t.cell)), r * .95f, Art.INK, u * .06f)
    }

    private fun drawTray(c: Canvas, g: Game, s: State, f: Flight?) {
        val y = trayY + TRAY_H * u / 2
        iconButton(c, px(.72f), y, u * .62f, Icon.UNDO, Art.BLUE, f == null && g.canUndo) { undo() }
        iconButton(c, px(7.28f), y, u * .62f, Icon.BULB, Art.PINK, f == null && hint == null) { showHint() }
        for (i in 0..2) {
            val x = trayCentre(i).first
            art.disc(c, x, y, u * .72f, if (i == slot) Art.GREEN else 0xFFD9CDBB.toInt())
            art.disc(c, x, y, u * .61f, 0xFFFFFFFF.toInt())
            if (f == null || i != f.slot) art.bubble(c, x, y, u * .54f, s.tray[i])
            buttons += Button(x, y, u * .72f) { select(i) }
        }
    }

    /** Points at the bubble to pick, then at the place to touch. */
    private fun drawHint(c: Canvas) {
        val h = hint ?: return
        val lift = u * .18f * pulse()
        if (slot != h.slot) {
            val (x, y) = trayCentre(h.slot)
            art.hand(c, x, y - u * .25f - lift, u * 1.05f, fromAbove = true)
        } else {
            val (x, y) = aimPoint(h.angle)
            art.ring(c, x, y, u * (.45f + .1f * pulse()), Art.PINK, u * .1f)
            art.hand(c, x, y + lift, u * 1.05f)
        }
    }

    private fun drawWin(c: Canvas) {
        buttons.clear()
        val t = (now() - wonAt) / 1000f
        c.drawColor(0x99000000.toInt())
        art.card(c, px(.8f), py(1f), px(7.2f), py(9.5f), CREAM, u * .5f)
        art.cup(c, px(4f), py(3f), u * 1.4f, (t / .8f).coerceIn(0f, 1f))
        for (i in 0..2) {
            val x = px(2.3f + i * 1.7f)
            val grow = ((t - .4f - i * .25f) / .25f).coerceIn(0f, 1f)
            art.star(c, x, py(5.4f), u * .7f, false)
            if (i < wonStars && grow > 0) art.star(c, x, py(5.4f), u * .7f * grow, true)
        }
        val (x, y) = nextButton()
        iconButton(c, x, y, u * (1.25f + .05f * pulse()), Icon.NEXT, Art.GREEN) { begin(Game(Level(game!!.level.number + 1))) }
    }

    private companion object {
        val GLOW = 0xFFFFA000.toInt()
        /** Three touching bubbles of radius .36, relative to their middle. */
        val TRIO = listOf(0f to -.4f, -.36f to .22f, .36f to .22f)
        const val TOP_H = 2f
        const val TIME_H = .75f
        const val TRAY_H = 1.6f
        const val IDLE_MS = 12_000L
        const val PEEK_EVERY_MS = 4_000L
        const val PEEK_MS = 1_400L
        const val LONG_AGO = -10_000L
        const val CREAM = 0xFFFFF6E6.toInt()
    }
}
