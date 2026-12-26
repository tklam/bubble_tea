package com.bubbletea.game

import android.content.Context

/** Progress kept on the device only. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("game", Context.MODE_PRIVATE)

    var muted: Boolean
        get() = prefs.getBoolean("muted", false)
        set(v) = prefs.edit().putBoolean("muted", v).apply()

    val level get() = prefs.getInt("level", 1)
    val stars get() = prefs.getInt("stars", 0)

    fun won(number: Int, earned: Int) {
        val best = prefs.getInt("best_$number", 0)
        prefs.edit()
            .putInt("level", maxOf(level, number + 1))
            .putInt("best_$number", maxOf(best, earned))
            .putInt("stars", stars + maxOf(0, earned - best))
            .remove("save").apply()
    }

    /** A game is saved as its list of shots and replayed on return, as the rules are deterministic. */
    fun save(game: Game) {
        val shots = game.moves.joinToString(",") { "${it.slot}:${it.angle}" }
        prefs.edit().putString("save", "$VERSION;${game.level.number};${game.helps};${game.studying};$shots").apply()
    }

    fun resume(): Game? {
        val part = prefs.getString("save", null)?.split(";") ?: return null
        if (part.size != 5 || part[0] != VERSION) return null
        return try {
            val game = Game(Level(part[1].toInt()))
            if (part[4].isNotEmpty()) part[4].split(",").forEach {
                val (slot, angle) = it.split(":")
                game.shoot(slot.toInt(), angle.toFloat())
            }
            game.helps = part[2].toInt()
            game.studying = part[3].toBoolean()
            game.takeUnless { it.state.won(it.level) }
        } catch (_: RuntimeException) {
            null
        }
    }

    private companion object {
        /** Change this whenever the rules or level generation change, so old saves are dropped. */
        const val VERSION = "2"
    }
}

/** One level in progress. */
class Game(val level: Level) {
    var state = Engine.start(level)
        private set
    val moves = ArrayList<Engine.Move>()
    private val history = ArrayList<State>()
    /** Hints and extra looks each count as one step. */
    var helps = 0
    /** The lids are off while the player studies the board, for as long as they like. */
    var studying = level.lids > 0
    val steps get() = state.shots + helps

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
