package com.bubbletea.game

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Plays through real touch events and saves pictures to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ScreenTest {
    private lateinit var view: GameView
    private lateinit var bitmap: Bitmap

    private fun launch(w: Int = 1080, h: Int = 2280): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        view = activity.game
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        draw()
        return activity
    }

    private fun draw() = view.draw(Canvas(bitmap))
    private fun pass(ms: Long) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms)); draw() }
    private fun shot(name: String) {
        draw()
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun tap(p: Pair<Float, Float>) {
        val t = SystemClock.uptimeMillis()
        for (a in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(t, t, a, p.first, p.second, 0)
            view.dispatchTouchEvent(e); e.recycle()
        }
        draw()
    }
    private fun play(m: Engine.Move) {
        tap(view.trayCentre(m.slot))
        assertEquals(m.slot, view.slot)
        tap(view.aimPoint(m.angle))
    }
    private fun finish() {
        while (view.scene == GameView.Scene.PLAY) {
            val g = view.game!!
            assertTrue("too many shots", g.state.shots < 80)
            play(Engine.suggest(g.level, g.state)); pass(1500); pass(1500)
        }
        assertEquals(GameView.Scene.WIN, view.scene)
    }

    private fun level(n: Int) {
        launch()
        if (n > 1) Store(view.context).won(n - 1, 3)
        draw(); shot("$n-0home")
        tap(view.playButton())
        assertEquals(n, view.game!!.level.number)
        shot("$n-1start")
        val g = view.game!!
        play(Engine.suggest(g.level, g.state))
        assertEquals("lifting the finger shoots", 1, g.state.shots)
        pass(800); shot("$n-2pop"); pass(1500); pass(1500); shot("$n-2played")
        finish(); pass(2000); shot("$n-3win")
        assertEquals(n + 1, Store(view.context).level)
        tap(view.launcher().let { it.first to view.nextButton().second })
        assertEquals(n + 1, view.game!!.level.number)
    }

    @Test fun level1() = level(1)
    @Test fun level11Riddle() = level(11)
    @Test fun level8Lids() = level(8)
    @Test fun level24Lids() = level(24)
    @Test fun level31() = level(31)

    private fun frames(ms: Long) = repeat((ms / 100).toInt()) { pass(100) }

    @Test fun timeOnlyCostsStars() {
        launch(); Store(view.context).won(3, 3); draw(); tap(view.playButton())
        val g = view.game!!
        frames(5_000)
        assertEquals("waits for the first touch", 0, g.elapsed)
        tap(view.trayCentre(0)); frames(5_000)
        assertEquals(5_000f, g.elapsed.toFloat(), 300f)
        val before = g.elapsed
        pass(600_000)
        assertTrue("a long absence is not counted", g.elapsed - before < 60_000)
        g.elapsed = g.level.bonusMs * 3 / 4; draw(); shot("timer-half")
        g.elapsed = g.level.bonusMs * 5; draw(); shot("timer-out")
        assertEquals(GameView.Scene.PLAY, view.scene)
        val stars = Store(view.context).stars
        finish(); pass(2000); shot("timer-win")
        assertEquals(stars + 1, Store(view.context).stars)
    }

    @Test fun lidsTakeTurnsToLift() {
        launch(); Store(view.context).won(7, 3); draw(); tap(view.playButton())
        val g = view.game!!
        play(Engine.suggest(g.level, g.state)); pass(1500); pass(1500)
        val lids = g.state.cells.indices.filter { g.state.cells[it] and HIDDEN != 0 }
        assertTrue(lids.size >= 2)
        val seen = lids.map { pass(4_000); view.peekingLid(g.state.cells) }
        assertEquals(lids.toSet(), seen.toSet())
        // Line up with the closed and the open part of a turn.
        pass(4_000 - SystemClock.uptimeMillis() % 4_000 + 1_000); shot("lids-closed")
        pass(2_300); shot("lids-peek")
    }

    @Test fun handAppearsWhenStuck() {
        launch(); Store(view.context).won(3, 3); draw(); tap(view.playButton())
        assertNull(view.hint)
        pass(13_000)
        assertNotNull(view.hint)
        shot("stuck")
    }

    @Test fun slidingDownCancelsTheShot() {
        launch(); tap(view.playButton())
        val (x, y) = view.aimPoint(70f)
        val t = SystemClock.uptimeMillis()
        fun send(action: Int, py: Float) { MotionEvent.obtain(t, t, action, x, py, 0).let { view.dispatchTouchEvent(it); it.recycle() } }
        send(MotionEvent.ACTION_DOWN, y); shot("aiming"); assertNotNull(view.angle)
        send(MotionEvent.ACTION_MOVE, view.trayCentre(1).second); assertNull(view.angle)
        send(MotionEvent.ACTION_UP, view.trayCentre(1).second)
        assertEquals(0, view.game!!.state.shots)
    }

    @Test fun undoAndLeavingKeepTheGame() {
        val activity = launch(); Store(view.context).won(3, 3); tap(view.playButton())
        play(Engine.Move(0, 60f)); pass(2000); pass(2000)
        play(Engine.Move(2, 120f)); pass(2000); pass(2000)
        val cells = view.game!!.state.cells.copyOf()
        @Suppress("DEPRECATION") activity.onBackPressed()
        assertEquals(GameView.Scene.HOME, view.scene)
        launch(); tap(view.playButton())
        assertArrayEquals(cells, view.game!!.state.cells)
        view.game!!.undo()
        assertEquals(1, view.game!!.state.shots)
    }

    @Test fun fitsSmallAndLargeScreens() {
        for ((w, h) in listOf(720 to 1280, 1600 to 2560)) {
            launch(w, h); shot("home-$w"); tap(view.playButton()); shot("play-$w"); view.goBack()
        }
    }
}
