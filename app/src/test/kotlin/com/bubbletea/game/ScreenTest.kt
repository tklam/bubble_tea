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
    private fun awaitPar() {
        val end = System.currentTimeMillis() + 20_000
        while (view.par == 0 && System.currentTimeMillis() < end) { Thread.sleep(10); pass(1) }
        assertTrue(view.par > 0)
    }
    private fun closeHelp() { assertEquals(GameView.Scene.HELP, view.scene); view.goBack(); draw() }
    private fun play(m: Engine.Move) {
        tap(view.trayCentre(m.slot)); tap(view.aimPoint(m.angle))
        assertEquals(m.slot, view.slot); assertEquals(m.angle, view.angle, 1f)
        tap(view.launcher())
    }
    private fun finish() {
        while (view.scene == GameView.Scene.PLAY) {
            val g = view.game!!
            assertTrue("too many shots", g.state.shots < 80)
            play(Engine.suggest(g.level, g.state)); pass(1500); pass(1500)
        }
        assertEquals(GameView.Scene.WIN, view.scene)
    }

    private fun level(n: Int, help: Boolean) {
        launch()
        if (n > 1) Store(view.context).won(n - 1, 3)
        draw(); shot("$n-0home")
        tap(view.playButton()); awaitPar()
        assertEquals(n, view.game!!.level.number)
        if (help) { shot("$n-1help"); closeHelp() }
        shot("$n-2start")
        val g = view.game!!
        if (g.level.lids > 0) { assertTrue(g.studying); tap(view.launcher()); assertFalse(g.studying); pass(500); shot("$n-3lids") }
        repeat(2) { play(Engine.suggest(g.level, g.state)); pass(1500); pass(1500) }
        shot("$n-4played")
        finish(); pass(2000); shot("$n-5win")
        assertEquals(n + 1, Store(view.context).level)
    }

    @Test fun level1Planning() = level(1, true)
    @Test fun level3Lids() = level(3, true)
    @Test fun level4Sequence() = level(4, true)
    @Test fun level5Sums() = level(5, true)
    @Test fun level7Unknown() = level(7, true)
    @Test fun level25SequenceWithLids() = level(25, false)
    @Test fun level30SumsWithLids() = level(30, false)

    @Test fun touchingTheBoardNeverShoots() {
        launch(); tap(view.playButton()); closeHelp()
        repeat(5) { tap(view.aimPoint(30f + it * 25)) }
        assertEquals(0, view.game!!.state.shots)
    }

    @Test fun undoAndLeavingKeepTheGame() {
        val activity = launch(); tap(view.playButton()); closeHelp()
        play(Engine.Move(0, 60f)); pass(2000); pass(2000)
        play(Engine.Move(2, 120f)); pass(2000); pass(2000)
        val cells = view.game!!.state.cells.copyOf()
        @Suppress("DEPRECATION") activity.onBackPressed()
        assertEquals(GameView.Scene.HOME, view.scene)
        launch(); tap(view.playButton())
        assertEquals(GameView.Scene.PLAY, view.scene)
        assertArrayEquals(cells, view.game!!.state.cells)
        view.game!!.undo()
        assertEquals(1, view.game!!.state.shots)
    }

    @Test fun fitsSmallAndLargeScreens() {
        for ((w, h) in listOf(720 to 1280, 1600 to 2560)) {
            launch(w, h); shot("home-$w"); tap(view.playButton()); if (view.canGoBack && view.scene == GameView.Scene.HELP) closeHelp()
            awaitPar(); shot("play-$w"); view.goBack()
        }
    }
}
