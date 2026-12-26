package com.bubbletea.game

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

class MainActivity : Activity() {
    lateinit var game: GameView
        private set
    private var backCallback: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        game = GameView(this)
        game.onSceneChanged = ::updateBack
        setContentView(game)
    }

    /** Back returns to the home screen first; from there the system closes the app. */
    private fun updateBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val old = backCallback as OnBackInvokedCallback?
        if (game.canGoBack && old == null) {
            val callback = OnBackInvokedCallback { game.goBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        } else if (!game.canGoBack && old != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(old)
            backCallback = null
        }
    }

    @SuppressLint("GestureBackNavigation") // Android 13+ goes through updateBack() instead.
    @Deprecated("Used before Android 13")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (game.canGoBack) game.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        game.sound.release()
        super.onDestroy()
    }
}
