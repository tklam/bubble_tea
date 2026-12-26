package com.bubbletea.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** All drawing primitives. Meaning is carried by shape and number, never by colour alone. */
class Art {
    enum class Icon { HOME, HELP, UNDO, BULB, EYE, CHECK, NEXT, REPLAY, SOUND, MUTED, UP }

    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    private val rect = RectF()

    private val heart = Path().apply {
        moveTo(0f, .52f); cubicTo(-.8f, 0f, -.5f, -.55f, -.2f, -.5f); quadTo(-.05f, -.47f, 0f, -.27f)
        quadTo(.05f, -.47f, .2f, -.5f); cubicTo(.5f, -.55f, .8f, 0f, 0f, .52f); close()
    }
    val star = Path().apply {
        for (i in 0..9) {
            val r = if (i % 2 == 0) .6f else .27f
            val a = -PI / 2 + i * PI / 5
            val x = (r * cos(a)).toFloat(); val y = (r * sin(a)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    private val drop = Path().apply {
        moveTo(0f, -.6f); cubicTo(.15f, -.25f, .42f, -.05f, .42f, .17f); cubicTo(.42f, .66f, -.42f, .66f, -.42f, .17f)
        cubicTo(-.42f, -.05f, -.15f, -.25f, 0f, -.6f); close()
    }
    private val square = Path().apply { addRoundRect(-.38f, -.38f, .38f, .38f, .08f, .08f, Path.Direction.CW) }
    private val ring = Path().apply {
        addCircle(0f, 0f, .48f, Path.Direction.CW); addCircle(0f, 0f, .25f, Path.Direction.CCW)
    }
    private val symbols = arrayOf(heart, star, drop, square, ring)

    fun rgb(value: Int) = COLORS[(value - 1) % COLORS.size]

    fun bubble(c: Canvas, x: Float, y: Float, r: Float, cell: Int, alpha: Int = 255) {
        if (r <= 0f) return
        if (cell and HIDDEN != 0) return lid(c, x, y, r)
        val v = value(cell)
        val fill = rgb(v)
        disc(c, x, y, r * .97f, darker(fill), alpha)
        disc(c, x, y, r * .87f, fill, alpha)
        paint.color = if (v == 2) INK else Color.WHITE
        paint.alpha = alpha
        path(c, symbols[(v - 1) % symbols.size], x, y, r * .95f, paint)
    }

    fun lid(c: Canvas, x: Float, y: Float, r: Float) {
        disc(c, x, y, r * .97f, 0xFF6B5A4E.toInt())
        disc(c, x, y, r * .87f, 0xFFD8CCBE.toInt())
        label(c, "?", x, y, r * 1.3f, 0xFF5A4A3F.toInt())
    }

    fun disc(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Int = 255) {
        paint.color = color; paint.alpha = alpha
        c.drawCircle(x, y, r, paint)
    }

    fun path(c: Canvas, p: Path, x: Float, y: Float, scale: Float, with: Paint) {
        c.save(); c.translate(x, y); c.scale(scale, scale); c.drawPath(p, with); c.restore()
    }

    fun star(c: Canvas, x: Float, y: Float, r: Float, lit: Boolean) {
        paint.color = if (lit) 0xFFF5A800.toInt() else 0xFFD5CBBD.toInt()
        path(c, star, x, y, r * 1.6f, paint)
        if (lit) {
            line.color = 0xFF8A5A00.toInt(); line.strokeWidth = .06f
            path(c, star, x, y, r * 1.6f, line)
        }
    }

    fun label(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, alpha: Int = 255, align: Paint.Align = Paint.Align.CENTER) {
        text.textSize = size; text.color = color; text.alpha = alpha; text.textAlign = align
        c.drawText(s, x, y - (text.ascent() + text.descent()) / 2, text)
    }
    fun width(s: String, size: Float): Float { text.textSize = size; return text.measureText(s) }

    fun card(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int, round: Float) {
        rect.set(l, t, r, b); paint.color = color
        c.drawRoundRect(rect, round, round, paint)
    }
    fun frame(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int, round: Float, w: Float) {
        rect.set(l, t, r, b); line.color = color; line.strokeWidth = w
        c.drawRoundRect(rect, round, round, line)
    }
    fun ring(c: Canvas, x: Float, y: Float, r: Float, color: Int, w: Float) {
        line.color = color; line.strokeWidth = w
        c.drawCircle(x, y, r, line)
    }

    fun guide(c: Canvas, p: Path, u: Float, color: Int) {
        line.color = color; line.strokeWidth = u * .11f
        line.pathEffect = DashPathEffect(floatArrayOf(u * .01f, u * .27f), 0f)
        c.drawPath(p, line)
        line.pathEffect = null
    }

    fun cup(c: Canvas, x: Float, y: Float, r: Float, fill: Float) {
        line.color = 0xFFC2185B.toInt(); line.strokeWidth = r * .16f
        c.drawLine(x + r * .1f, y - r * .4f, x + r * .35f, y - r * 1.05f, line)
        val body = Path().apply {
            moveTo(x - r * .62f, y - r * .5f); lineTo(x + r * .62f, y - r * .5f)
            lineTo(x + r * .42f, y + r * .9f); lineTo(x - r * .42f, y + r * .9f); close()
        }
        paint.color = 0xFFFFFFFF.toInt(); c.drawPath(body, paint)
        c.save(); c.clipPath(body)
        paint.color = 0xFFD9A066.toInt()
        c.drawRect(x - r, y + r * .9f - r * 1.4f * fill.coerceIn(0f, 1f), x + r, y + r, paint)
        c.restore()
        line.color = INK; line.strokeWidth = r * .1f; c.drawPath(body, line)
        c.drawLine(x - r * .72f, y - r * .5f, x + r * .72f, y - r * .5f, line)
    }

    /** A pointing hand whose fingertip is at (x, y). */
    fun hand(c: Canvas, x: Float, y: Float, s: Float, fromAbove: Boolean = false) {
        val p = Path().apply {
            addRoundRect(-.13f, 0f, .13f, .9f, .13f, .13f, Path.Direction.CW)
            op(Path().apply { addRoundRect(-.13f, .5f, .62f, 1.25f, .22f, .22f, Path.Direction.CW) }, Path.Op.UNION)
            op(Path().apply { moveTo(-.1f, 1.05f); lineTo(-.42f, .7f); lineTo(-.3f, .56f); lineTo(0f, .75f); close() }, Path.Op.UNION)
        }
        c.save(); c.translate(x, y); c.rotate(if (fromAbove) 166f else -14f); c.scale(s, s)
        paint.color = Color.WHITE; c.drawPath(p, paint)
        line.color = INK; line.strokeWidth = .075f; c.drawPath(p, line)
        c.restore()
    }

    fun button(c: Canvas, x: Float, y: Float, r: Float, icon: Icon, color: Int, enabled: Boolean = true) {
        disc(c, x, y + r * .07f, r, if (enabled) darker(color) else 0xFFC9BFB2.toInt())
        disc(c, x, y, r * .95f, if (enabled) color else 0xFFDCD3C7.toInt())
        icon(c, x, y, r * .55f, icon, if (enabled) Color.WHITE else 0xFFF6F0E8.toInt())
    }

    fun icon(c: Canvas, x: Float, y: Float, s: Float, icon: Icon, color: Int) {
        c.save(); c.translate(x, y); c.scale(s, s)
        line.color = color; line.strokeWidth = .24f; paint.color = color
        val p = Path()
        when (icon) {
            Icon.HOME -> { p.moveTo(-1f, 0f); p.lineTo(0f, -.9f); p.lineTo(1f, 0f); p.moveTo(-.68f, 0f); p.lineTo(-.68f, .85f); p.lineTo(.68f, .85f); p.lineTo(.68f, 0f) }
            Icon.HELP -> label(c, "?", 0f, 0f, 2.2f, color)
            Icon.UNDO -> { p.moveTo(-.45f, -.9f); p.lineTo(-.95f, -.35f); p.lineTo(-.4f, .15f); p.moveTo(-.9f, -.35f); p.lineTo(.2f, -.35f); p.arcTo(-.4f, -.35f, .9f, .85f, -90f, 180f, false); p.lineTo(-.4f, .85f) }
            Icon.BULB -> { p.addArc(-.65f, -1f, .65f, .3f, 130f, 280f); p.moveTo(-.4f, .18f); p.lineTo(-.3f, .5f); p.lineTo(.3f, .5f); p.lineTo(.4f, .18f); p.moveTo(-.22f, .9f); p.lineTo(.22f, .9f) }
            Icon.EYE -> { p.moveTo(-1.05f, 0f); p.quadTo(0f, -1.15f, 1.05f, 0f); p.quadTo(0f, 1.15f, -1.05f, 0f); p.close(); c.drawCircle(0f, 0f, .3f, paint) }
            Icon.CHECK -> { p.moveTo(-.8f, .05f); p.lineTo(-.2f, .65f); p.lineTo(.85f, -.6f) }
            Icon.NEXT -> { p.moveTo(-.9f, 0f); p.lineTo(.85f, 0f); p.moveTo(.15f, -.7f); p.lineTo(.85f, 0f); p.lineTo(.15f, .7f) }
            Icon.UP -> { p.moveTo(0f, .85f); p.lineTo(0f, -.8f); p.moveTo(-.65f, -.15f); p.lineTo(0f, -.8f); p.lineTo(.65f, -.15f) }
            Icon.REPLAY -> { p.addArc(-.8f, -.8f, .8f, .8f, 0f, 285f); p.moveTo(-.15f, -.48f); p.lineTo(.35f, -.74f); p.lineTo(.02f, -1.2f) }
            Icon.SOUND, Icon.MUTED -> {
                p.moveTo(-.95f, -.3f); p.lineTo(-.55f, -.3f); p.lineTo(-.05f, -.75f); p.lineTo(-.05f, .75f); p.lineTo(-.55f, .3f); p.lineTo(-.95f, .3f); p.close()
                if (icon == Icon.SOUND) { p.addArc(-.3f, -.45f, .5f, .45f, -50f, 100f); p.addArc(-.5f, -.85f, 1f, .85f, -50f, 100f) }
                else { p.moveTo(.35f, -.35f); p.lineTo(1f, .35f); p.moveTo(1f, -.35f); p.lineTo(.35f, .35f) }
            }
        }
        c.drawPath(p, line)
        c.restore()
    }

    /**
     * Draws a picture sentence, centred. Tokens: "1".."5" colour, "_" lid, "?" unknown,
     * "ok", "no", "to", "eye", "cup"; anything else is text, marked with ' when it is longer than a sign.
     */
    fun sentence(c: Canvas, words: String, cx: Float, cy: Float, r: Float, maxWidth: Float) {
        val tokens = words.split(" ")
        fun w(t: String) = if (t in SMALL) 1.3f else if (t[0] == '\'') 2.8f else 2.05f
        val k = minOf(r, maxWidth / tokens.sumOf { w(it).toDouble() }.toFloat())
        var x = cx - tokens.sumOf { w(it).toDouble() }.toFloat() * k / 2
        for (t in tokens) {
            val mid = x + w(t) * k / 2
            when {
                t == "_" -> lid(c, mid, cy, k)
                t == "?" -> unknown(c, mid, cy, k)
                t == "ok" -> icon(c, mid, cy, k * .75f, Icon.CHECK, GREEN)
                t == "no" -> label(c, "×", mid, cy, k * 2.4f, 0xFFB3261E.toInt())
                t == "to" -> icon(c, mid, cy, k * .6f, Icon.NEXT, INK)
                t == "eye" -> icon(c, mid, cy, k * .8f, Icon.EYE, INK)
                t == "cup" -> cup(c, mid, cy, k, .7f)
                t[0].isDigit() -> bubble(c, mid, cy, k, t.toInt())
                else -> label(c, t.removePrefix("'"), mid, cy, k * 1.5f, INK)
            }
            x += w(t) * k
        }
    }

    fun unknown(c: Canvas, x: Float, y: Float, r: Float) {
        disc(c, x, y, r * .87f, Color.WHITE)
        line.pathEffect = DashPathEffect(floatArrayOf(r * .3f, r * .25f), 0f)
        ring(c, x, y, r * .87f, INK, r * .1f)
        line.pathEffect = null
        label(c, "?", x, y, r * 1.3f, INK)
    }

    private fun darker(color: Int) = Color.rgb(Color.red(color) * 6 / 10, Color.green(color) * 6 / 10, Color.blue(color) * 6 / 10)

    companion object {
        val INK = 0xFF33241C.toInt()
        val GREEN = 0xFF2E7D32.toInt()
        val BLUE = 0xFF1E5AA8.toInt()
        val PINK = 0xFFB0245C.toInt()
        val BROWN = 0xFF7A4A2B.toInt()
        /** Chosen to differ in lightness as well as hue, since ageing eyes blur blue and green. */
        private val COLORS = intArrayOf(0xFFD32F2F.toInt(), 0xFFFFC928.toInt(), 0xFF1565C0.toInt(), 0xFF43A047.toInt(), 0xFF35241D.toInt())
        private val SMALL = setOf("+", "=", "to")
    }
}
