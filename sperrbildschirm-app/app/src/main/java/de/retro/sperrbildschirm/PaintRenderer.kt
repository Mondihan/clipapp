package de.retro.sperrbildschirm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Zeichnet das Retro-Paint-Fenster im Vollbild.
 * Wochentag und Datum stehen in der Tagesschrift, darunter das Clipart.
 * [top] ist der Anteil der Bildhöhe, ab dem Inhalt beginnt (Platz für die Systemuhr).
 */
class PaintRenderer(
    private val bw: Int,
    private val bh: Int,
    private val view: RectF,
    private val screenTop: Float,
    private val theme: ClipTheme
) {

    companion object {
        private fun c(r: Int, g: Int, b: Int): Int = Color.rgb(r, g, b)

        private val WHITE = c(255, 255, 255)
        private val BLACK = c(0, 0, 0)

        val TEXT_FILLS: List<Int> = listOf(
            c(169, 139, 232), c(250, 235, 80), c(255, 128, 176),
            c(120, 220, 170), c(255, 160, 100), c(110, 200, 250)
        )

        private val PALETTE: Array<IntArray> = arrayOf(
            intArrayOf(
                c(0, 0, 0), c(120, 115, 135), c(200, 195, 225), c(255, 120, 170), c(255, 90, 90),
                c(255, 170, 140), c(255, 235, 90), c(210, 240, 120), c(170, 235, 90), c(80, 220, 170),
                c(110, 225, 250), c(120, 170, 255), c(200, 175, 255), c(225, 110, 250)
            ),
            intArrayOf(
                c(255, 255, 255), c(150, 120, 240), c(120, 80, 230), c(230, 110, 200), c(255, 150, 150),
                c(245, 225, 130), c(130, 210, 110), c(60, 200, 140), c(150, 245, 225), c(30, 150, 240),
                c(130, 150, 235), c(130, 80, 250), c(200, 100, 240), c(255, 150, 250)
            )
        )

        private fun darker(color: Int): Int = c(
            (Color.red(color) * 0.28f).toInt(),
            (Color.green(color) * 0.28f).toInt(),
            (Color.blue(color) * 0.28f).toInt()
        )
    }

    // Das Fenster wird nur in den Bereich [view] des Bildes gezeichnet (Anteile 0..1),
    // weil das System den Sperrbildschirm-Hintergrund leicht aufzoomt.
    // Bildschirmanteil (0..1) -> Bildpunkte, bezogen auf den Teil des Bildes, der sichtbar bleibt
    private fun sx(f: Float): Float = bw * ((view.left - 0.006f) + f * (view.right - view.left + 0.012f))
    private fun sy(f: Float): Float = bh * ((view.top - 0.006f) + f * (view.bottom - view.top + 0.012f))

    // Das Fenster beginnt erst bei [screenTop] (unter der Systemuhr); darüber ist der Himmel
    private val winTop: Float = sy(screenTop)
    private val W: Int = max(100, Math.round(bw * (view.right - view.left)))
    private val H: Int = max(100, Math.round(bh * view.bottom - winTop))
    private val offX: Float = bw * view.left
    private val offY: Float = winTop

    private val DESKTOP: Int = theme.desktop
    private val FACE: Int = theme.face
    private val HI: Int = theme.hi
    private val LO: Int = theme.lo
    private val TITLE: Int = theme.title
    private val TRACK: Int = theme.track

    private val bmp: Bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
    private val cv = Canvas(bmp)
    private val fillP = Paint()
    private val strokeP = Paint().apply { style = Paint.Style.STROKE }
    private val textP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val imgP = Paint(Paint.FILTER_BITMAP_FLAG)
    private val sans: Typeface = Typeface.SANS_SERIF
    private val sansBold: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val u = W / 941f

    // ------------------------------------------------------------ Hilfsfunktionen
    private fun S(v: Float): Float = max(1f, Math.round(v * u).toFloat())
    private fun S(v: Int): Float = S(v.toFloat())

    private fun rect(x0: Float, y0: Float, x1: Float, y1: Float, color: Int) {
        fillP.color = color
        cv.drawRect(x0, y0, x1, y1, fillP)
    }

    private fun outline(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {
        strokeP.color = color
        strokeP.strokeWidth = width
        strokeP.pathEffect = null
        cv.drawRect(x0, y0, x1, y1, strokeP)
    }

    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {
        strokeP.color = color
        strokeP.strokeWidth = width
        strokeP.pathEffect = null
        cv.drawLine(x0, y0, x1, y1, strokeP)
    }

    private fun oval(x0: Float, y0: Float, x1: Float, y1: Float, fill: Int?, stroke: Int?, width: Float) {
        val r = RectF(x0, y0, x1, y1)
        if (fill != null) {
            fillP.color = fill
            cv.drawOval(r, fillP)
        }
        if (stroke != null) {
            strokeP.color = stroke
            strokeP.strokeWidth = width
            strokeP.pathEffect = null
            cv.drawOval(r, strokeP)
        }
    }

    private fun fillPath(path: Path, color: Int) {
        fillP.color = color
        cv.drawPath(path, fillP)
    }

    private fun strokePath(path: Path, color: Int, width: Float) {
        strokeP.color = color
        strokeP.strokeWidth = width
        strokeP.pathEffect = null
        cv.drawPath(path, strokeP)
    }

    private fun polyPath(pts: List<PointF>): Path {
        val path = Path()
        pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
        path.close()
        return path
    }

    /** Zeichnet Text, vertikal um [cy] zentriert. Gibt die Grundlinie zurück. */
    private fun text(s: String, x: Float, cy: Float, size: Float, bold: Boolean, color: Int, centerX: Boolean = false): Float {
        textP.typeface = if (bold) sansBold else sans
        textP.textSize = size
        textP.color = color
        textP.style = Paint.Style.FILL
        textP.textAlign = if (centerX) Paint.Align.CENTER else Paint.Align.LEFT
        val fm = textP.fontMetrics
        val y = cy - (fm.ascent + fm.descent) / 2f
        cv.drawText(s, x, y, textP)
        return y
    }

    private fun bevel(x0: Float, y0: Float, x1: Float, y1: Float, raised: Boolean = true, w: Int = 2, face: Int = FACE) {
        val hi = if (raised) HI else LO
        val lo = if (raised) LO else HI
        rect(x0, y0, x1, y1, face)
        for (i in 0 until max(1, w)) {
            val f = i.toFloat()
            rect(x0 + f, y0 + f, x1 - f, y0 + f + 1f, hi)
            rect(x0 + f, y0 + f, x0 + f + 1f, y1 - f, hi)
            rect(x0 + f, y1 - f - 1f, x1 - f, y1 - f, lo)
            rect(x1 - f - 1f, y0 + f, x1 - f, y1 - f, lo)
        }
    }

    private fun dashedRect(x0: Float, y0: Float, x1: Float, y1: Float, dash: Float, width: Float) {
        strokeP.color = BLACK
        strokeP.strokeWidth = width
        strokeP.pathEffect = DashPathEffect(floatArrayOf(dash, dash), 0f)
        cv.drawRect(x0, y0, x1, y1, strokeP)
        strokeP.pathEffect = null
    }

    private fun dashedPoly(pts: List<PointF>, dash: Float, width: Float) {
        strokeP.color = BLACK
        strokeP.strokeWidth = width
        strokeP.pathEffect = DashPathEffect(floatArrayOf(dash, dash), 0f)
        cv.drawPath(polyPath(pts), strokeP)
        strokeP.pathEffect = null
    }

    /** Gestrichelter Auswahlrahmen mit acht Anfasserquadraten wie in Paint. */
    private fun selection(x0: Float, y0: Float, x1: Float, y1: Float) {
        val lw = max(2f, S(2.4f))
        dashedRect(x0, y0, x1, y1, S(10), lw)
        val hs = S(20)
        val xs = floatArrayOf(x0, (x0 + x1) / 2f, x1)
        val ys = floatArrayOf(y0, (y0 + y1) / 2f, y1)
        for (xi in 0..2) {
            for (yi in 0..2) {
                if (xi == 1 && yi == 1) continue
                val x = xs[xi]
                val y = ys[yi]
                rect(x - hs / 2, y - hs / 2, x + hs / 2, y + hs / 2, WHITE)
                outline(x - hs / 2, y - hs / 2, x + hs / 2, y + hs / 2, BLACK, lw)
            }
        }
    }

    /** dir: 0 = oben, 1 = unten, 2 = links, 3 = rechts */
    private fun arrow(cx: Float, cy: Float, dir: Int) {
        val a = S(9)
        val b = S(6)
        val pts = when (dir) {
            0 -> listOf(PointF(cx - a, cy + b), PointF(cx + a, cy + b), PointF(cx, cy - b))
            1 -> listOf(PointF(cx - a, cy - b), PointF(cx + a, cy - b), PointF(cx, cy + b))
            2 -> listOf(PointF(cx + b, cy - a), PointF(cx + b, cy + a), PointF(cx - b, cy))
            else -> listOf(PointF(cx - b, cy - a), PointF(cx - b, cy + a), PointF(cx + b, cy))
        }
        fillPath(polyPath(pts), BLACK)
    }

    private fun drawTool(i: Int, x0: Float, y0: Float, x1: Float, y1: Float) {
        val cx = (x0 + x1) / 2f
        val cy = (y0 + y1) / 2f
        val r = (x1 - x0) * 0.30f
        val lw = max(2f, S(3))
        when (i) {
            0 -> {
                val pts = ArrayList<PointF>()
                for (k in 0 until 10) {
                    val ang = -PI / 2 + k * PI / 5
                    val rad = if (k % 2 == 0) r else r * 0.45f
                    pts.add(PointF((cx + rad * cos(ang)).toFloat(), (cy + rad * sin(ang)).toFloat()))
                }
                dashedPoly(pts, S(6), max(2f, S(2)))
            }
            1 -> dashedRect(cx - r * 1.1f, cy - r * 0.8f, cx + r * 1.1f, cy + r * 0.8f, S(7), max(2f, S(2.4f)))
            2 -> {
                val ax = cx - r
                val ay = cy + 0.2f * r
                val bx = cx - 0.15f * r
                val by = cy - 0.75f * r
                val ex = cx + r
                val ey = cy - 0.1f * r
                val dx = ax + ex - bx
                val dy = ay + ey - by
                val path = polyPath(listOf(PointF(ax, ay), PointF(bx, by), PointF(ex, ey), PointF(dx, dy)))
                fillPath(path, c(255, 220, 190))
                strokePath(path, BLACK, max(2f, S(2.4f)))
            }
            3 -> {
                val path = polyPath(listOf(PointF(cx - r, cy), PointF(cx, cy - r), PointF(cx + r, cy), PointF(cx, cy + r)))
                fillPath(path, c(90, 150, 240))
                strokePath(path, BLACK, max(2f, S(2.4f)))
                oval(cx + r * 0.7f, cy + r * 0.5f, cx + r * 1.2f, cy + r * 1.1f, c(90, 150, 240), BLACK, 1f)
            }
            4 -> {
                line(cx - r, cy + r, cx + 0.4f * r, cy - 0.4f * r, BLACK, lw)
                oval(cx + 0.1f * r, cy - r, cx + r, cy - 0.1f * r, c(90, 200, 240), BLACK, max(2f, S(2)))
            }
            5 -> {
                oval(cx - r, cy - r, cx + 0.35f * r, cy + 0.35f * r, c(200, 235, 255), BLACK, lw)
                line(cx + 0.2f * r, cy + 0.2f * r, cx + r, cy + r, BLACK, lw + S(2))
            }
            6 -> {
                line(cx - 0.7f * r, cy + 0.7f * r, cx + 0.8f * r, cy - 0.8f * r, BLACK, S(15))
                line(cx - 0.7f * r, cy + 0.7f * r, cx + 0.8f * r, cy - 0.8f * r, c(255, 220, 90), S(10))
                fillPath(
                    polyPath(listOf(PointF(cx - r, cy + r), PointF(cx - 0.75f * r, cy + 0.45f * r), PointF(cx - 0.45f * r, cy + 0.75f * r))),
                    BLACK
                )
            }
            7 -> {
                line(cx - 0.6f * r, cy + 0.6f * r, cx + 0.9f * r, cy - 0.9f * r, BLACK, S(12))
                line(cx - 0.6f * r, cy + 0.6f * r, cx + 0.9f * r, cy - 0.9f * r, c(255, 160, 100), S(7))
                oval(cx - r, cy + 0.4f * r, cx - 0.4f * r, cy + r, BLACK, null, 1f)
            }
            8 -> {
                line(cx - r, cy + r, cx + r, cy - r, BLACK, max(2f, S(4)))
                for (k in 0 until 5) {
                    val px = cx + 0.2f * r + k * S(5)
                    val py = cy + 0.5f * r - k * S(3)
                    oval(px, py, px + S(4), py + S(4), BLACK, null, 1f)
                }
            }
            9 -> text("A", cx, cy, S(60), true, BLACK, true)
            10 -> line(cx - r, cy - r, cx + r, cy + r, BLACK, max(2f, S(2.4f)))
            11 -> {
                val path = Path()
                for (k in 0..20) {
                    val t = k / 20f
                    val px = cx + 0.7f * r * sin(t * 2f * PI.toFloat())
                    val py = cy - r + t * 2f * r
                    if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                strokePath(path, BLACK, max(2f, S(3)))
            }
            12 -> outline(cx - 1.1f * r, cy - 0.7f * r, cx + 1.1f * r, cy + 0.7f * r, BLACK, lw)
            13 -> {
                strokeP.color = BLACK
                strokeP.strokeWidth = lw
                strokeP.pathEffect = null
                cv.drawRoundRect(RectF(cx - 1.1f * r, cy - 0.7f * r, cx + 1.1f * r, cy + 0.7f * r), S(14), S(14), strokeP)
            }
            14 -> oval(cx - 1.1f * r, cy - 0.7f * r, cx + 1.1f * r, cy + 0.7f * r, null, BLACK, lw)
            15 -> strokePath(
                polyPath(
                    listOf(
                        PointF(cx - r, cy + 0.6f * r), PointF(cx - 0.6f * r, cy - 0.7f * r), PointF(cx + 0.3f * r, cy - r),
                        PointF(cx + r, cy + 0.2f * r), PointF(cx + 0.2f * r, cy + r)
                    )
                ),
                BLACK, lw
            )
        }
    }

    // ------------------------------------------------------------ Textfeld mit Auswahlrahmen
    private class Fit(val size: Int, val stroke: Int, val bounds: Rect)

    private fun fitText(tf: Typeface, s: String, maxW: Float, maxH: Float): Fit {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.typeface = tf
        var lo = 8
        var hi = 1400
        var best: Fit? = null
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            p.textSize = mid.toFloat()
            val sw = 0
            val r = Rect()
            p.getTextBounds(s, 0, s.length, r)
            if (r.width() + 2 * sw <= maxW && r.height() + 2 * sw <= maxH) {
                best = Fit(mid, sw, r)
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (best != null) return best
        p.textSize = 8f
        val r = Rect()
        p.getTextBounds(s, 0, s.length, r)
        return Fit(8, 0, r)
    }

    /** Zeichnet ein Textfeld mit Rahmen und gibt die untere Kante zurück. */
    private fun textBlock(
        s: String, tf: Typeface, fill: Int, y: Float,
        areaX0: Float, areaW: Float, areaH: Float,
        wRatio: Float, hRatio: Float, boxPad: Float
    ): Float {
        val fit = fitText(tf, s, areaW * wRatio, areaH * hRatio)
        val sw = fit.stroke
        val tw = fit.bounds.width() + 2f * sw
        val th = fit.bounds.height() + 2f * sw
        val x = areaX0 + (areaW - tw) / 2f

        textP.typeface = tf
        textP.textSize = fit.size.toFloat()
        textP.textAlign = Paint.Align.LEFT
        val dx = x + sw - fit.bounds.left
        val dy = y + sw - fit.bounds.top
        textP.style = Paint.Style.FILL
        textP.color = fill
        cv.drawText(s, dx, dy, textP)

        selection(x - boxPad, y - boxPad, x + tw + boxPad, y + th + boxPad)
        return y + th + 2f * boxPad + areaH * 0.035f
    }

    /** Teilt den Schriftnamen an einer passenden Stelle in zwei möglichst gleich lange Zeilen. */
    private fun splitName(s: String): Pair<String, String> {
        val n = s.length
        if (n < 2) return Pair(s, " ")
        var bestEnd = n / 2
        var bestStart = n / 2
        var bestD = Int.MAX_VALUE
        for (i in 1 until n) {
            val prev = s[i - 1]
            val cur = s[i]
            var end = -1
            var start = -1
            if (prev == '-') {
                end = i; start = i
            } else if (cur == ' ' || cur == '_') {
                end = i; start = i + 1
            } else if (prev.isLowerCase() && cur.isUpperCase()) {
                end = i; start = i
            } else if (prev.isLetter() != cur.isLetter() && (prev.isDigit() || cur.isDigit())) {
                end = i; start = i
            }
            if (end <= 0 || start >= n) continue
            val d = Math.abs(end - (n - start))
            if (d < bestD) {
                bestD = d; bestEnd = end; bestStart = start
            }
        }
        return Pair(s.substring(0, bestEnd).trim(), s.substring(bestStart).trim())
    }

    /** Zweizeiliges Textfeld mit gemeinsamem Auswahlrahmen; gibt die untere Kante zurück. */
    private fun textBlock2(
        l1: String, l2: String, tf: Typeface, fill: Int, y: Float,
        areaX0: Float, areaW: Float, areaH: Float,
        wRatio: Float, hRatio: Float, boxPad: Float
    ): Float {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.typeface = tf
        val maxW = areaW * wRatio
        val maxH = areaH * hRatio
        val r1 = Rect()
        val r2 = Rect()
        val both = Rect()
        val joined = l1 + l2
        var lo = 8
        var hi = 1400
        var best = 8
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            p.textSize = mid.toFloat()
            p.getTextBounds(l1, 0, l1.length, r1)
            p.getTextBounds(l2, 0, l2.length, r2)
            p.getTextBounds(joined, 0, joined.length, both)
            val w = max(r1.width(), r2.width()).toFloat()
            val h = both.height() + mid * 1.15f
            if (w <= maxW && h <= maxH) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        p.textSize = best.toFloat()
        p.getTextBounds(l1, 0, l1.length, r1)
        p.getTextBounds(l2, 0, l2.length, r2)
        p.getTextBounds(joined, 0, joined.length, both)

        val gap = best * 1.15f
        val tw = max(r1.width(), r2.width()).toFloat()
        val th = both.height() + gap
        val x = areaX0 + (areaW - tw) / 2f

        textP.typeface = tf
        textP.textSize = best.toFloat()
        textP.textAlign = Paint.Align.LEFT
        textP.style = Paint.Style.FILL
        textP.color = fill
        val base1 = y - both.top
        cv.drawText(l1, areaX0 + (areaW - r1.width()) / 2f - r1.left, base1, textP)
        cv.drawText(l2, areaX0 + (areaW - r2.width()) / 2f - r2.left, base1 + gap, textP)

        selection(x - boxPad, y - boxPad, x + tw + boxPad, y + th + boxPad)
        return y + th + 2f * boxPad + areaH * 0.035f
    }

    /** Titelleiste mit Farbverlauf und abgerundeten oberen Ecken. */
    private fun titleBar(w: Float, bottom: Float, r: Float) {
        val path = Path()
        path.addRoundRect(RectF(0f, 0f, w, bottom), floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            0f, 0f, 0f, bottom,
            intArrayOf(theme.titleHi, theme.titleMid, theme.titleLo),
            floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
        )
        cv.drawPath(path, p)
    }

    /** Runder Fensterknopf wie bei Windows XP. */
    private fun xpButton(x0: Float, y0: Float, x1: Float, y1: Float, top: Int, bot: Int) {
        val r = RectF(x0, y0, x1, y1)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, y0, 0f, y1, top, bot, Shader.TileMode.CLAMP)
        cv.drawRoundRect(r, S(8), S(8), p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = max(2f, S(2.4f))
        p.color = WHITE
        cv.drawRoundRect(r, S(8), S(8), p)
    }

    // ------------------------------------------------------------ Hintergrund: Himmel, Wolken, grüner Hügel
    private fun cloud(cx: Float, cy: Float, r: Float, p: Paint) {
        val parts = arrayOf(
            floatArrayOf(-1.2f, 0.2f, 0.55f), floatArrayOf(-0.5f, -0.1f, 0.8f),
            floatArrayOf(0.4f, -0.2f, 0.9f), floatArrayOf(1.2f, 0.1f, 0.6f), floatArrayOf(0f, 0.25f, 0.8f)
        )
        p.color = Color.argb(70, 255, 255, 255)
        for (q in parts) cv.drawCircle(cx + q[0] * r, cy + q[1] * r, q[2] * r * 1.3f, p)
        p.color = Color.argb(235, 255, 255, 255)
        for (q in parts) cv.drawCircle(cx + q[0] * r, cy + q[1] * r, q[2] * r, p)
    }

    /** Foto als Hintergrund über dem Fenster: Himmel und Hügelkante füllen den Streifen bis zur Fensterkante. */
    private fun photo(b: Bitmap) {
        cv.drawColor(theme.frame)
        // nur der Himmel mit den Wolken (oberes Drittel), rechts, wo die großen Wolken sind
        val srcH = b.height * 0.36f
        val srcW = min(b.width.toFloat(), srcH * bw.toFloat() / max(1f, winTop))
        val srcLeft = b.width - srcW
        cv.drawBitmap(
            b,
            Rect(srcLeft.toInt(), 0, b.width, srcH.toInt()),
            RectF(0f, 0f, bw.toFloat(), winTop + 2f),
            imgP
        )
    }

    private fun scenery() {
        val wF = bw.toFloat()
        val hF = bh.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            0f, 0f, 0f, winTop,
            intArrayOf(c(26, 100, 205), c(88, 160, 235), c(176, 218, 250)),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
        cv.drawRect(0f, 0f, wF, hF, p)
        p.shader = null

        // Wolken (über und neben der Systemuhr, damit die weiße Uhr lesbar bleibt)
        val clouds = arrayOf(
            floatArrayOf(0.22f, 0.075f, 0.050f), floatArrayOf(0.74f, 0.062f, 0.060f),
            floatArrayOf(0.50f, 0.108f, 0.030f), floatArrayOf(0.92f, 0.160f, 0.028f)
        )
        for (cl in clouds) cloud(sx(cl[0]), sy(cl[1]), wF * cl[2], p)

        // Grüner Hügel
        val hill = Path()
        hill.moveTo(0f, sy(0.175f))
        hill.cubicTo(wF * 0.35f, sy(0.150f), wF * 0.70f, sy(0.185f), wF, sy(0.225f))
        hill.lineTo(wF, hF)
        hill.lineTo(0f, hF)
        hill.close()
        p.shader = LinearGradient(
            0f, sy(0.15f), 0f, sy(0.24f),
            c(125, 205, 70), c(52, 140, 36), Shader.TileMode.CLAMP
        )
        cv.drawPath(hill, p)
        p.shader = null
    }

    // ------------------------------------------------------------ Hauptzeichnung
    fun render(label: String, clipName: String, tf: Typeface, clip: Bitmap, backdrop: Bitmap?): Bitmap {
        if (backdrop != null) photo(backdrop) else scenery()
        cv.save()
        cv.translate(offX, offY)
        cv.clipRect(0f, 0f, W.toFloat(), H.toFloat())
        val wx1 = W.toFloat()
        val wy1 = H.toFloat()
        val b = S(2.4f)
        val pad = S(9)

        // Titelleiste im Stil von Windows XP: Rahmen, Farbverlauf, runde obere Ecken
        val tx0 = pad + b
        val ty0 = pad + b
        val tx1 = wx1 - pad - b
        val ty1 = ty0 + S(60)
        val barBottom = ty1 + S(10)
        val corner = S(22)
        rect(0f, corner, wx1, wy1, theme.frame)
        rect(S(7), barBottom, wx1 - S(7), wy1 - S(7), FACE)
        titleBar(wx1, barBottom, corner)
        val ix = tx0 + S(8)
        val iy = ty0 + S(9)
        val isz = S(42)
        rect(ix, iy, ix + isz, iy + isz, WHITE)
        outline(ix, iy, ix + isz, iy + isz, BLACK, max(1f, S(2)))
        line(ix + S(10), iy + isz - S(8), ix + isz - S(8), iy + S(8), c(255, 150, 60), S(7))
        oval(ix + S(7), iy + isz - S(15), ix + S(19), iy + isz - S(3), TITLE, null, 1f)
        var name = clipName
        var title = "$name - Paint"
        textP.typeface = sansBold
        textP.textSize = S(38)
        val maxTitleW = (tx1 - tx0) - S(70) - S(210)
        while (textP.measureText(title) > maxTitleW && name.length > 3) {
            name = name.dropLast(1)
            title = "$name… - Paint"
        }
        text(title, tx0 + S(70) + S(2), (ty0 + ty1) / 2f + S(2), S(38), true, c(10, 30, 80))
        text(title, tx0 + S(70), (ty0 + ty1) / 2f, S(38), true, WHITE)

        val bw = S(46)
        val bh = S(46)
        val gp = S(6)
        var bx = tx1 - gp - bw
        val by = (ty0 + ty1) / 2f - bh / 2f
        val gl = max(2f, S(5))
        for (kind in listOf("close", "max", "min")) {
            if (kind == "close") xpButton(bx, by, bx + bw, by + bh, c(238, 124, 88), c(190, 52, 24))
            else xpButton(bx, by, bx + bw, by + bh, theme.titleHi, theme.titleLo)
            val cx = bx + bw / 2f
            val cy = by + bh / 2f
            when (kind) {
                "close" -> {
                    line(cx - S(10), cy - S(10), cx + S(10), cy + S(10), WHITE, gl)
                    line(cx - S(10), cy + S(10), cx + S(10), cy - S(10), WHITE, gl)
                }
                "max" -> outline(cx - S(11), cy - S(11), cx + S(11), cy + S(11), WHITE, S(4))
                else -> rect(cx - S(11), cy + S(6), cx + S(5), cy + S(12), WHITE)
            }
            bx -= bw + gp
        }

        // Menüleiste
        var mx = tx0 + S(16)
        val menuCy = ty1 + S(30)
        for (item in listOf("Datei", "Bearbeiten", "Ansicht", "Bild", "Farben", "Hilfe")) {
            val base = text(item, mx, menuCy, S(34), false, BLACK)
            val w1 = textP.measureText(item.substring(0, 1))
            rect(mx, base + S(4), mx + w1, base + S(4) + max(1f, S(2)), BLACK)
            mx += textP.measureText(item) + S(34)
        }
        val my1 = ty1 + S(62)

        // Statusleiste, Palette, Bereiche
        val sy1 = wy1 - pad - b
        val sy0 = sy1 - S(54)
        val cell = S(54)
        val py1 = sy0 - S(10)
        val py0 = py1 - (2 * cell + S(10))
        val by0 = my1 + S(10)
        val by1 = py0 - S(10)

        // Werkzeugleiste
        val tbx = pad + b + S(6)
        val tw = S(82)
        val th = S(84)
        for (i in 0 until 16) {
            val row = i / 2
            val col = i % 2
            val x0 = tbx + col * tw
            val y0 = by0 + row * th
            bevel(x0, y0, x0 + tw, y0 + th, i != 1, 2)
            drawTool(i, x0, y0, x0 + tw, y0 + th)
        }

        // Vorder- und Hintergrundfarbe
        val cby0 = by0 + 8 * th + S(26)
        bevel(tbx, cby0, tbx + 2 * tw, cby0 + S(170), false, 2)
        rect(tbx + S(70), cby0 + S(70), tbx + S(150), cby0 + S(150), theme.text2)
        outline(tbx + S(70), cby0 + S(70), tbx + S(150), cby0 + S(150), BLACK, max(1f, S(2)))
        rect(tbx + S(20), cby0 + S(20), tbx + S(100), cby0 + S(100), theme.text1)
        outline(tbx + S(20), cby0 + S(20), tbx + S(100), cby0 + S(100), BLACK, max(1f, S(2)))

        // Leinwand mit Rollbalken
        val cx0 = tbx + 2 * tw + S(16)
        val cx1 = wx1 - pad - b - S(6)
        bevel(cx0, by0, cx1, by1, false, b.toInt())
        val sbw = S(44)
        val ax0 = cx0 + b
        val ay0 = by0 + b
        val ax1 = cx1 - b
        val ay1 = by1 - b
        val canvasR = RectF(ax0, ay0, ax1 - sbw, ay1 - sbw)
        rect(canvasR.left, canvasR.top, canvasR.right, canvasR.bottom, WHITE)

        val vx0 = ax1 - sbw
        val vx1 = ax1
        val vy0 = ay0
        val vy1 = ay1 - sbw
        rect(vx0, vy0, vx1, vy1, TRACK)
        val hx0 = ax0
        val hx1 = ax1 - sbw
        val hy0 = ay1 - sbw
        val hy1 = ay1
        rect(hx0, hy0, hx1, hy1, TRACK)
        rect(ax1 - sbw, ay1 - sbw, ax1, ay1, FACE)

        bevel(vx0, vy0, vx1, vy0 + sbw, true, 2)
        arrow((vx0 + vx1) / 2f, vy0 + sbw / 2f, 0)
        bevel(vx0, vy1 - sbw, vx1, vy1, true, 2)
        arrow((vx0 + vx1) / 2f, vy1 - sbw / 2f, 1)
        bevel(vx0, vy0 + sbw, vx1, vy0 + sbw + (vy1 - vy0 - 2 * sbw) * 0.93f, true, 2)

        bevel(hx0, hy0, hx0 + sbw, hy1, true, 2)
        arrow(hx0 + sbw / 2f, (hy0 + hy1) / 2f, 2)
        bevel(hx1 - sbw, hy0, hx1, hy1, true, 2)
        arrow(hx1 - sbw / 2f, (hy0 + hy1) / 2f, 3)
        bevel(hx0 + sbw, hy0, hx0 + sbw + (hx1 - hx0 - 2 * sbw) * 0.93f, hy1, true, 2)

        // Inhalt der Leinwand: Wochentag, Datum, Clipart
        val wc = canvasR.width()
        val hc = canvasR.height()
        val boxPad = S(26)
        var y = canvasR.top + hc * 0.03f + boxPad

        val (line1, line2) = splitName(label)
        y = textBlock2(line1, line2, tf, theme.text1, y, canvasR.left, wc, hc, 0.86f, 0.20f, boxPad)

        val availH = canvasR.bottom - hc * 0.03f - boxPad - y
        val availW = wc * 0.78f
        if (availH > 20f) {
            val scale = min(availW / clip.width, availH / clip.height)
            val nw = max(1f, clip.width * scale)
            val nh = max(1f, clip.height * scale)
            val x = canvasR.left + (wc - nw) / 2f
            cv.drawBitmap(clip, null, RectF(x, y, x + nw, y + nh), imgP)
            selection(x - boxPad / 2, y - boxPad / 2, x + nw + boxPad / 2, y + nh + boxPad / 2)
        }

        // Palette
        val px0 = pad + b + S(14)
        for (row in 0 until 2) {
            for (col in 0 until 14) {
                val x0 = px0 + col * cell
                val y0 = py0 + row * cell
                bevel(x0, y0, x0 + cell, y0 + cell, false, 2, PALETTE[row][col])
            }
        }

        // Statusleiste
        val mid = (wx1 * 0.66f)
        bevel(pad + b, sy0, mid, sy1, false, 2)
        bevel(mid + S(10), sy0, wx1 - pad - b, sy1, false, 2)
        text("Drücken Sie F1, um Hilfe zu erhalten.", pad + b + S(14), (sy0 + sy1) / 2f, S(30), false, BLACK)
        val ix0 = mid + S(28)
        dashedRect(ix0, (sy0 + sy1) / 2f - S(14), ix0 + S(44), (sy0 + sy1) / 2f + S(14), S(6), max(2f, S(2)))
        text("${this.bw} × ${this.bh}", ix0 + S(72), (sy0 + sy1) / 2f, S(30), false, BLACK)

        cv.restore()
        return bmp
    }
}
