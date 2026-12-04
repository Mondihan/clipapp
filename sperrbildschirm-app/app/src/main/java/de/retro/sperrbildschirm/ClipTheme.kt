package de.retro.sperrbildschirm

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Farben für Fenster und Schrift, abgeleitet aus den Farben des Cliparts. */
class ClipTheme(
    val desktop: Int,
    val face: Int,
    val hi: Int,
    val lo: Int,
    val title: Int,
    val track: Int,
    val text1: Int,
    val text2: Int,
    val frame: Int,
    val titleHi: Int,
    val titleMid: Int,
    val titleLo: Int
) {
    companion object {
        private const val BINS = 12

        private fun hsv(h: Float, s: Float, v: Float): Int {
            val hh = ((h % 360f) + 360f) % 360f
            return Color.HSVToColor(floatArrayOf(hh, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))
        }

        private fun lum(color: Int): Float =
            (0.2126f * Color.red(color) + 0.7152f * Color.green(color) + 0.0722f * Color.blue(color)) / 255f

        /** Dunkelt eine Farbe so weit ab, dass sie auf hellem Grund lesbar bleibt. */
        private fun legible(h: Float, s: Float, v: Float, maxLum: Float): Int {
            var vv = v
            var col = hsv(h, s, vv)
            while (lum(col) > maxLum && vv > 0.25f) {
                vv -= 0.04f
                col = hsv(h, s, vv)
            }
            return col
        }

        private fun build(h1: Float, s1: Float, v1: Float, h2: Float, s2: Float, v2: Float): ClipTheme {
            return ClipTheme(
                desktop = Color.rgb(58, 110, 165),
                face = Color.rgb(236, 233, 216),
                hi = Color.rgb(255, 255, 255),
                lo = Color.rgb(172, 168, 153),
                title = Color.rgb(0, 84, 227),
                track = Color.rgb(243, 241, 232),
                frame = Color.rgb(0, 60, 200),
                titleHi = Color.rgb(61, 149, 255),
                titleMid = Color.rgb(0, 88, 238),
                titleLo = Color.rgb(0, 52, 176),

                text1 = legible(h1, max(0.65f, s1), max(0.60f, v1), 0.42f),
                text2 = legible(h2, max(0.65f, s2), max(0.60f, v2), 0.42f)
            )
        }

        /** Lila Standard, wenn das Clipart kaum Farbe hat (schwarz-weiß oder grau). */
        fun fallback(rnd: Random): ClipTheme {
            val h1 = rnd.nextFloat() * 360f
            val h2 = h1 + 140f + rnd.nextFloat() * 80f
            return build(h1, 0.75f, 0.80f, h2, 0.75f, 0.85f)
        }

        fun from(clip: Bitmap, rnd: Random): ClipTheme {
            try {
                val sw = max(1, min(64, clip.width))
                val sh = max(1, min(64, clip.height))
                val small = Bitmap.createScaledBitmap(clip, sw, sh, true)
                val px = IntArray(sw * sh)
                small.getPixels(px, 0, sw, 0, 0, sw, sh)

                val wSum = FloatArray(BINS)
                val sSum = FloatArray(BINS)
                val vSum = FloatArray(BINS)
                val xSum = FloatArray(BINS)
                val ySum = FloatArray(BINS)
                val hv = FloatArray(3)
                var opaque = 0
                var colored = 0
                for (p in px) {
                    if ((p ushr 24) < 128) continue
                    opaque++
                    Color.colorToHSV(p, hv)
                    if (hv[1] < 0.22f || hv[2] < 0.22f) continue
                    colored++
                    val w = hv[1] * hv[2]
                    val bin = min(BINS - 1, (hv[0] / (360f / BINS)).toInt())
                    wSum[bin] += w
                    sSum[bin] += hv[1] * w
                    vSum[bin] += hv[2] * w
                    val rad = Math.toRadians(hv[0].toDouble())
                    xSum[bin] += (cos(rad) * w).toFloat()
                    ySum[bin] += (sin(rad) * w).toFloat()
                }
                if (opaque == 0 || colored < opaque * 0.02) return fallback(rnd)

                var b1 = 0
                for (i in 1 until BINS) if (wSum[i] > wSum[b1]) b1 = i

                val hues = FloatArray(BINS)
                for (i in 0 until BINS) {
                    val deg = Math.toDegrees(atan2(ySum[i].toDouble(), xSum[i].toDouble())).toFloat()
                    hues[i] = (deg + 360f) % 360f
                }
                val h1 = hues[b1]
                val s1 = sSum[b1] / wSum[b1]
                val v1 = vSum[b1] / wSum[b1]

                var b2 = -1
                for (i in 0 until BINS) {
                    if (i == b1 || wSum[i] < wSum[b1] * 0.05f) continue
                    val dh = abs(hues[i] - h1)
                    if (min(dh, 360f - dh) < 20f) continue
                    if (b2 < 0 || wSum[i] > wSum[b2]) b2 = i
                }
                return if (b2 >= 0) {
                    build(h1, s1, v1, hues[b2], sSum[b2] / wSum[b2], vSum[b2] / wSum[b2])
                } else {
                    build(h1, s1, v1, h1 + 180f, s1, v1)
                }
            } catch (e: Exception) {
                return fallback(rnd)
            }
        }
    }
}
