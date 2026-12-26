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

/**
 * The whole interface. Aiming and shooting are separate: touching the board only moves the aim, which stays
 * put when the finger lifts, and the shot leaves when the launcher is tapped. Shaky hands cannot misfire,
 * and there is time to think.
 */
@SuppressLint("ViewConstructor")
class GameView(context: Context) : View(context) {
    enum class Scene { HOME, PLAY, HELP, WIN }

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
    /** Steps for three stars; 0 until worked out in the background. */
    var par = 0
        private set
    var slot = 1
        private set
    var angle = 90f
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
    private var goalY = 0f
    private var fieldY = 0f
    private var trayY = 0f

    private class Flight(val shot: Shot, val before: State, val slot: Int, val start: Long) {
        val lengths = shot.path.zipWithNext { a, b -> hypot(b[0] - a[0], b[1] - a[1]) }
        val flyMs = (lengths.sum() / 16f * 1000).toLong().coerceAtLeast(150)
        val fallMs = if (shot.popped.isEmpty() && shot.trimmed.isEmpty()) 80L else 550L
        var landed = false
    }
    private var flight: Flight? = null
    private var rowsAt = -10_000L
    private var wonAt = -10_000L
    private var wonStars = 0
    private var hint: Engine.Move? = null
    private var hintCell = -1
    private var aiming = false
    private var pressed: Button? = null

    init {
        sound.muted = store.muted
        isHapticFeedbackEnabled = true
    }

    val canGoBack get() = scene != Scene.HOME
    fun goBack() {
        if (scene == Scene.HELP) scene = Scene.PLAY else goHome()
    }
    private fun goHome() {
        flight = null
        game = null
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
        u = min(w / (COLS + .1f), h / (TOP_H + GOAL_H + FIELD_H + TRAY_H))
        ox = padL + (w - COLS * u) / 2
        val spare = h - (TOP_H + GOAL_H + FIELD_H + TRAY_H) * u
        topY = padT + min(spare * .2f, u * .5f)
        goalY = topY + TOP_H * u
        fieldY = goalY + GOAL_H * u + min(spare * .2f, u * .3f)
        trayY = min(height - padB - TRAY_H * u, fieldY + FIELD_H * u + spare * .4f)
        invalidate()
    }

    private fun px(x: Float) = ox + x * u
    private fun py(y: Float) = fieldY + y * u
    private fun trayX(s: Int) = px(4f + (s - 1) * 1.6f)

    /** Screen positions of the controls; also used by tests to touch what a player would. */
    fun launcher() = px(LAUNCH_X) to py(LAUNCH_Y)
    fun trayCentre(s: Int) = trayX(s) to trayY + TRAY_H * u / 2
    fun aimPoint(a: Float): Pair<Float, Float> {
        val y = Engine.trace(game!!.state.cells, a).path[1][1]
        // Stay on the line of the shot: the centre of the landing cell can be a few degrees off it.
        val x = LAUNCH_X + (LAUNCH_Y - y) / tan(Math.toRadians(a.toDouble())).toFloat()
        return px(x) to py(y)
    }
    fun playButton() = padL + (width - padL - padR) / 2f to padT + (height - padT - padB) * .72f

    // ---- Playing ------------------------------------------------------------------------------------------

    fun open() = begin(store.resume() ?: Game(Level(store.level)))

    fun begin(g: Game) {
        game = g
        slot = 1; angle = 90f; hint = null; flight = null
        par = 0
        scene = if (g.level.introduces && g.moves.isEmpty()) Scene.HELP else Scene.PLAY
        demonstrate()
        // Working out par plays the level through, which could stutter on a slow phone.
        Thread {
            val p = Engine.par(g.level)
            post { if (game === g) { par = p; invalidate() } }
        }.start()
    }

    /** The very first shots are shown by a hand, free of charge. */
    private fun demonstrate() {
        val g = game ?: return
        if (g.level.number == 1 && g.state.shots < 2 && !g.studying) showHint()
    }

    private fun showHint() {
        val g = game ?: return
        hint = Engine.suggest(g.level, g.state).also { hintCell = Engine.trace(g.state.cells, it.angle).cell }
    }

    private fun askHint() {
        val g = game ?: return
        if (hint != null || g.studying || flight != null) return
        g.helps++
        showHint()
        store.save(g)
    }

    private fun peek() {
        val g = game ?: return
        if (g.studying || flight != null) return
        g.helps++
        g.studying = true
        store.save(g)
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

    private fun fire() {
        val g = game ?: return
        if (flight != null) return
        if (g.studying) {
            g.studying = false
            demonstrate()
            store.save(g)
            return
        }
        val before = g.state
        val shot = g.shoot(slot, angle)
        hint = null
        flight = Flight(shot, before, slot, now())
        if (g.state.won(g.level)) {
            wonStars = Engine.stars(g.steps, if (par > 0) par else Int.MAX_VALUE)
            store.won(g.level.number, wonStars)
        } else store.save(g)
    }

    private fun advance() {
        val f = flight ?: return
        val g = game ?: return
        val t = now() - f.start
        if (t >= f.flyMs && !f.landed) {
            f.landed = true
            val gained = f.shot.next.progress(g.level) > f.before.progress(g.level)
            sound.play(if (gained) Sound.Tone.GOOD else if (f.shot.popped.isNotEmpty()) Sound.Tone.POP else Sound.Tone.LAND)
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
        if (t >= f.flyMs + f.fallMs) {
            flight = null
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
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Generous targets: the nearest button within reach wins.
                pressed = buttons.filter { hypot(e.x - it.x, e.y - it.y) < it.r * 1.25f }
                    .minByOrNull { hypot(e.x - it.x, e.y - it.y) / it.r }
                aiming = pressed == null && scene == Scene.PLAY && game?.studying == false &&
                    e.y > fieldY - u * .3f && e.y < py(LAUNCH_Y - .5f)
                if (aiming) aim(e.x, e.y)
            }
            MotionEvent.ACTION_MOVE -> if (aiming) aim(e.x, e.y)
            MotionEvent.ACTION_UP -> {
                val b = pressed
                if (b != null && hypot(e.x - b.x, e.y - b.y) < b.r * 1.9f) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    b.action()
                }
                pressed = null; aiming = false
            }
            MotionEvent.ACTION_CANCEL -> { pressed = null; aiming = false }
        }
        invalidate()
        return true
    }

    private fun aim(x: Float, y: Float) {
        val dy = py(LAUNCH_Y) - y
        if (dy < u * .3f) return
        var a = Math.toDegrees(atan2(dy, x - px(LAUNCH_X)).toDouble()).toFloat().coerceIn(MIN_ANGLE, MAX_ANGLE)
        hint?.let { if (abs(a - it.angle) < 4f) a = it.angle }
        angle = a
    }

    // ---- Drawing ------------------------------------------------------------------------------------------

    private fun now() = SystemClock.uptimeMillis()
    private fun button(x: Float, y: Float, r: Float, action: () -> Unit) { buttons += Button(x, y, r, action) }
    private fun iconButton(c: Canvas, x: Float, y: Float, r: Float, icon: Icon, color: Int, enabled: Boolean = true, action: () -> Unit) {
        art.button(c, x, y, r, icon, color, enabled)
        if (enabled) button(x, y, r, action)
    }

    override fun onDraw(c: Canvas) {
        advance()
        buttons.clear()
        c.drawColor(CREAM)
        if (scene == Scene.HOME) drawHome(c) else {
            drawPlay(c)
            if (scene != Scene.PLAY) buttons.clear()
            if (scene == Scene.HELP) drawHelp(c)
            if (scene == Scene.WIN) drawWin(c)
        }
        val moving = flight != null || now() - rowsAt < 500 || now() - wonAt < 1500
        // The launcher and the pointing hand pulse gently, so redraw those at a slower rate.
        if (moving) postInvalidateOnAnimation() else if (scene == Scene.PLAY || scene == Scene.HOME) postInvalidateDelayed(50)
    }

    private fun pulse() = (sin(now() / 260.0).toFloat() + 1) / 2

    private fun drawHome(c: Canvas) {
        val h = (height - padT - padB).toFloat()
        val (x, playY) = playButton()
        art.sentence(c, "1 2 3 4 5", x, padT + h * .1f, u * .7f, u * 7)
        val cupY = padT + h * .37f
        val r = min(u * 2.3f, h * .15f)
        art.cup(c, x, cupY, r, .8f)
        art.label(c, store.level.toString(), x, cupY + r * .25f, r * .62f, Art.INK)
        art.star(c, x - u * .7f, padT + h * .575f, u * .5f, true)
        art.label(c, store.stars.toString(), x, padT + h * .575f, u * .85f, Art.INK, align = Paint.Align.LEFT)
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
        val shown = if (f != null) f.before else g.state
        drawTop(c, g)
        drawGoal(c, g, if (f != null && f.landed) f.shot.next else shown)

        art.card(c, px(0f) - u * .05f, fieldY, px(8f) + u * .05f, py(FIELD_H), 0xFFE6F2EC.toInt(), u * .3f)
        c.save()
        c.clipRect(px(0f) - u * .05f, fieldY, px(8f) + u * .05f, py(FIELD_H))
        drawBoard(c, g, shown, f)
        c.restore()
        drawLauncher(c, g, f)
        drawTray(c, g, shown, f)
        if (scene == Scene.PLAY && f == null) drawHint(c, g)
    }

    private fun drawTop(c: Canvas, g: Game) {
        val y = topY + TOP_H * u / 2
        iconButton(c, px(.72f), y, u * .6f, Icon.HOME, Art.BROWN) { goHome() }
        iconButton(c, px(7.28f), y, u * .6f, Icon.HELP, Art.BROWN) { scene = Scene.HELP }
        val stars = if (par == 0) 3 else Engine.stars(g.steps, par)
        for (i in 0..2) art.star(c, px(2.35f + i * .85f), y, u * .4f, i < stars)
        art.label(c, if (par == 0) "${g.steps}" else "${g.steps}/$par", px(5.45f), y, u * .68f, Art.INK)
    }

    private fun drawGoal(c: Canvas, g: Game, s: State) {
        val l = g.level
        val y = goalY + GOAL_H * u / 2
        art.card(c, px(.1f), goalY + u * .06f, px(7.9f), goalY + (GOAL_H - .06f) * u, 0xFFFFFFFF.toInt(), u * .35f)
        if (l.sequence) {
            val n = l.pattern.size
            val r = min(.5f, 7.5f / n / 2)
            for (i in 0 until n) {
                val x = px(4f + (i - (n - 1) / 2f) * r * 2)
                val done = i < s.got[0]
                if (i == s.got[0]) art.card(c, x - r * u, y - u * .6f, x + r * u, y + u * .6f, 0xFFFFD54F.toInt(), u * .2f)
                if (!done && i >= n - l.unknown) art.unknown(c, x, y, r * u * .92f)
                else art.bubble(c, x, y, r * u * .92f, l.pattern[i], if (done) 90 else 255)
                if (done) art.icon(c, x, y, r * u * .6f, Icon.CHECK, Art.INK)
            }
            return
        }
        val kinds = (1..9).filter { l.order[it] > 0 }
        kinds.forEachIndexed { i, v ->
            val sum = l.sums?.get(v)
            val x = px(4f + (i - (kinds.size - 1) / 2f) * if (sum == null) 2.5f else 3.8f)
            val at = if (sum == null) x - u * .5f else x - u * 1.15f
            val beside = if (sum == null) x + u * .5f else x + u * .6f
            art.bubble(c, at, y, u * .52f, v)
            val left = l.order[v] - s.got[v]
            when {
                left <= 0 -> art.icon(c, beside, y, u * .38f, Icon.CHECK, Art.GREEN)
                sum == null -> art.label(c, left.toString(), beside, y, u * .85f, Art.INK)
                else -> {
                    // The sum stays as ordered; the badge counts up what has been collected.
                    art.label(c, sum, beside, y, u * if (sum.length > 4) .66f else .8f, Art.INK)
                    art.disc(c, at + u * .42f, y + u * .36f, u * .3f, Art.GREEN)
                    art.label(c, s.got[v].toString(), at + u * .42f, y + u * .36f, u * .46f, 0xFFFFFFFF.toInt())
                }
            }
        }
    }

    private fun drawBoard(c: Canvas, g: Game, s: State, f: Flight?) {
        val r = u * .5f
        val landed = f != null && f.landed
        val cells = if (landed) f!!.shot.landed else s.cells
        val slide = if (f == null) (1 - (now() - rowsAt) / 450f).coerceIn(0f, 1f) * -2 * ROW_H else 0f
        val fall = if (landed) ((now() - f!!.start - f.flyMs) / f.fallMs.toFloat()).coerceIn(0f, 1f) else 0f

        if (f == null && !g.studying && scene == Scene.PLAY) drawAim(c, s, angle, r, value(s.tray[slot]))
        for (i in cells.indices) {
            if (cells[i] == 0) continue
            val x = px(cellX(i)); val y = py(cellY(i) + slide)
            val cell = if (g.studying) value(cells[i]) else cells[i]
            when {
                landed && i in f!!.shot.popped -> {
                    art.bubble(c, x, y, r * (1 + fall * .35f), value(cell), (255 * (1 - fall)).toInt())
                    art.ring(c, x, y, r * (1 + fall * .6f), (0x00FFFFFF and Art.INK) or ((160 * (1 - fall)).toInt() shl 24), u * .05f)
                }
                landed && (i in f!!.shot.dropped || i in f.shot.trimmed) ->
                    art.bubble(c, x, y + fall * fall * u * 9, r, value(cell))
                else -> art.bubble(c, x, y, r, cell)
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

    private fun drawAim(c: Canvas, s: State, a: Float, r: Float, v: Int) {
        val t = Engine.trace(s.cells, a)
        val p = Path()
        t.path.forEachIndexed { i, q -> if (i == 0) p.moveTo(px(q[0]), py(q[1])) else p.lineTo(px(q[0]), py(q[1])) }
        art.guide(c, p, u, 0xFF6D8579.toInt())
        art.bubble(c, px(cellX(t.cell)), py(cellY(t.cell)), r, v, 130)
        art.ring(c, px(cellX(t.cell)), py(cellY(t.cell)), r * .95f, Art.INK, u * .06f)
    }

    private fun drawLauncher(c: Canvas, g: Game, f: Flight?) {
        val x = px(LAUNCH_X); val y = py(LAUNCH_Y)
        if (g.studying) {
            // Lids stay off until the player is ready: no countdown.
            iconButton(c, x, y, u * (.72f + .06f * pulse()), Icon.CHECK, Art.GREEN) { fire() }
            return
        }
        if (f == null) {
            art.disc(c, x, y, u * (.68f + .06f * pulse()), Art.GREEN)
            art.disc(c, x, y, u * .58f, 0xFFFFFFFF.toInt())
            art.bubble(c, x, y, u * .5f, g.state.tray[slot])
            if (g.level.lids > 0) iconButton(c, px(.95f), y, u * .6f, Icon.EYE, Art.PINK) { peek() }
            for (side in intArrayOf(-1, 1)) art.icon(c, x + side * u * 1.05f, y, u * .24f, Icon.UP, Art.GREEN)
            button(x, y, u * .95f) { fire() }
        }
    }

    private fun drawTray(c: Canvas, g: Game, s: State, f: Flight?) {
        val y = trayY + TRAY_H * u / 2
        iconButton(c, px(.72f), y, u * .62f, Icon.UNDO, Art.BLUE, f == null && g.canUndo) { undo() }
        iconButton(c, px(7.28f), y, u * .62f, Icon.BULB, Art.PINK, f == null && !g.studying && hint == null) { askHint() }
        for (i in 0..2) {
            val x = trayX(i)
            val chosen = i == slot
            art.disc(c, x, y, u * .72f, if (chosen) Art.GREEN else 0xFFD9CDBB.toInt())
            art.disc(c, x, y, u * .61f, 0xFFFFFFFF.toInt())
            if (f == null || i != f.slot) art.bubble(c, x, y, u * .54f, s.tray[i])
            if (!g.studying) button(x, y, u * .72f) { select(i) }
        }
    }

    /** Leads through a move one touch at a time: which bubble, where to aim, then shoot. */
    private fun drawHint(c: Canvas, g: Game) {
        val lift = u * .18f * pulse()
        val (lx, ly) = launcher()
        if (g.studying) {
            if (g.level.introduces) art.hand(c, lx + u * .15f, ly + u * .1f + lift, u * 1.05f)
            return
        }
        val h = hint ?: return
        if (slot != h.slot) {
            val (x, y) = trayCentre(h.slot)
            art.hand(c, x, y - u * .25f - lift, u * 1.05f, fromAbove = true)
        } else if (Engine.trace(g.state.cells, angle).cell != hintCell) {
            val (x, y) = aimPoint(h.angle)
            art.ring(c, x, y, u * (.45f + .1f * pulse()), Art.PINK, u * .1f)
            art.hand(c, x, y + lift, u * 1.05f)
        } else art.hand(c, lx + u * .15f, ly + u * .1f + lift, u * 1.05f)
    }

    private fun dim(c: Canvas, top: Float, bottom: Float) {
        c.drawColor(0x99000000.toInt())
        art.card(c, px(.3f), top, px(7.7f), bottom, CREAM, u * .5f)
    }

    private fun drawHelp(c: Canvas) {
        val g = game ?: return
        val l = g.level
        val rows = ArrayList<String>()
        rows += "1 + 1 1 to ok"
        if (!l.sequence && l.sums == null && l.lids == 0) { rows += "1 + 1 3 to no"; rows += "1 1 1 to cup" }
        if (l.sums != null) rows += "'2+1 = 2 2 2"
        if (l.sequence) rows += "1 1 1 to 2 2 2"
        if (l.unknown > 0) rows += "1 2 1 ? to 2 ok"
        if (l.lids > 0) { rows += "eye 1 1 3 to _ _ _"; rows += "1 + _ _ to ok" }
        val top = py(-.2f)
        val step = 1.75f
        dim(c, top, top + (rows.size * step + 2.6f) * u)
        rows.forEachIndexed { i, s -> art.sentence(c, s, px(4f), top + (1.3f + i * step) * u, u * .66f, u * 6.6f) }
        iconButton(c, px(4f), top + (rows.size * step + 1.4f) * u, u * .85f, Icon.CHECK, Art.GREEN) { scene = Scene.PLAY }
    }

    private fun drawWin(c: Canvas) {
        val g = game ?: return
        val t = (now() - wonAt) / 1000f
        val top = py(.3f)
        dim(c, top, top + 9.2f * u)
        art.cup(c, px(4f), top + 2.3f * u, u * 1.5f, (t / .8f).coerceIn(0f, 1f))
        for (i in 0..2) {
            val grow = ((t - .4f - i * .25f) / .25f).coerceIn(0f, 1f)
            art.star(c, px(2f + i * 2), top + 5.2f * u, u * .85f, false)
            if (i < wonStars && grow > 0) art.star(c, px(2f + i * 2), top + 5.2f * u, u * .85f * grow, true)
        }
        iconButton(c, px(2.1f), top + 7.7f * u, u * .8f, Icon.REPLAY, Art.BLUE) { begin(Game(Level(g.level.number))) }
        iconButton(c, px(5.3f), top + 7.6f * u, u * 1.05f, Icon.NEXT, Art.GREEN) { begin(Game(Level(g.level.number + 1))) }
    }

    private companion object {
        const val TOP_H = 1.4f
        const val GOAL_H = 1.4f
        const val TRAY_H = 1.6f
        const val CREAM = 0xFFFFF6E6.toInt()
    }
}
