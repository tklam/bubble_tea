package com.bubbletea.game

import android.content.Context

/** Progress kept on the device only. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("game", Context.MODE_PRIVATE)

    var muted: Boolean
        get() = prefs.getBoolean("muted", false)
        set(v) = prefs.edit().putBoolean("muted", v).apply()

    val level get() = prefs.getInt("level", 1)

    val stars get() = prefs.getInt("total_stars", 0)

    fun won(number: Int, earned: Int) = prefs.edit().putInt("level", maxOf(level, number + 1))
        .putInt("total_stars", stars + earned).remove("save").apply()

    /** A game is saved as its list of shots and replayed on return, as the rules are deterministic. */
    fun save(game: Game) {
        val shots = game.moves.joinToString(",") { "${it.slot}:${it.angle}" }
        prefs.edit().putString("save", "$VERSION;${game.level.number};${game.elapsed};$shots").apply()
    }

    fun resume(): Game? {
        val part = prefs.getString("save", null)?.split(";") ?: return null
        if (part.size != 4 || part[0] != VERSION) return null
        return try {
            val game = Game(Level(part[1].toInt()))
            if (part[3].isNotEmpty()) part[3].split(",").forEach {
                val (slot, angle) = it.split(":")
                game.shoot(slot.toInt(), angle.toFloat())
            }
            game.elapsed = part[2].toLong()
            game.takeUnless { it.state.won(it.level) }
        } catch (_: RuntimeException) {
            null
        }
    }

    private companion object {
        /** Change this whenever the rules or level generation change, so old saves are dropped. */
        const val VERSION = "5"
    }
}

/** One level in progress. */
class Game(val level: Level) {
    var state = Engine.start(level)
        private set
    val moves = ArrayList<Engine.Move>()
    private val history = ArrayList<State>()

    /** Playing time in milliseconds, for the bonus stars. */
    var elapsed = 0L

    fun shoot(slot: Int, angle: Float): Shot {
        val shot = Engine.shoot(level, state, slot, angle)
        history += state
        moves += Engine.Move(slot, angle)
        state = shot.next
        return shot
    }

    val canUndo get() = history.isNotEmpty()
    fun undo() {
        state = history.removeAt(history.size - 1)
        moves.removeAt(moves.size - 1)
    }
}
