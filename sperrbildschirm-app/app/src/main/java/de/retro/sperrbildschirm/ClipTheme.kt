package de.retro.sperrbildschirm

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Farben für Fenster und Schrift. Das Fenster ist immer im Windows-XP-Blau,
 * die beiden Schriftfarben kommen möglichst genau aus dem Clipart.
 */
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
        /** Höchste erlaubte Leuchtkraft, damit die Schrift auf dem hellen Blatt lesbar bleibt. */
        private const val MAX_LUM = 0.58f

        private fun lum(color: Int): Float =
            (0.2126f * Color.red(color) + 0.7152f * Color.green(color) + 0.0722f * Color.blue(color)) / 255f

        private fun hueOf(color: Int): Float {
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            return hsv[0]
        }

        /** Dunkelt eine Farbe so weit ab, wie es für die Lesbarkeit nötig ist. Farbton bleibt. */
        private fun fit(color: Int): Int {
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            var out = color
            while (lum(out) > MAX_LUM && hsv[2] > 0.22f) {
                hsv[2] -= 0.03f
                out = Color.HSVToColor(hsv)
            }
            return out
        }

        private fun build(text1: Int, text2: Int): ClipTheme = ClipTheme(
            desktop = Color.rgb(58, 110, 165),
            face = Color.rgb(236, 233, 216),
            hi = Color.rgb(255, 255, 255),
            lo = Color.rgb(172, 168, 153),
            title = Color.rgb(0, 84, 227),
            track = Color.rgb(243, 241, 232),
            text1 = text1,
            text2 = text2,
            frame = Color.rgb(0, 60, 200),
            titleHi = Color.rgb(61, 149, 255),
            titleMid = Color.rgb(0, 88, 238),
            titleLo = Color.rgb(0, 52, 176)
        )

        /** Zufälliges Farbpaar, wenn das Clipart grau oder schwarz-weiß ist. */
        fun fallback(rnd: Random): ClipTheme {
            val h1 = rnd.nextFloat() * 360f
            val h2 = (h1 + 140f + rnd.nextFloat() * 80f) % 360f
            val a = Color.HSVToColor(floatArrayOf(h1, 0.80f, 0.80f))
            val b = Color.HSVToColor(floatArrayOf(h2, 0.80f, 0.85f))
            return build(fit(a), fit(b))
        }

        /**
         * Sucht die zwei häufigsten kräftigen Farben des Cliparts.
         * Dazu werden ähnliche Farben in Töpfe sortiert und innerhalb des größten Topfes
         * der echte Mittelwert gebildet, damit die Farbe genau passt.
         */
        fun from(clip: Bitmap, rnd: Random): ClipTheme {
            try {
                val sw = max(1, min(64, clip.width))
                val sh = max(1, min(64, clip.height))
                val small = Bitmap.createScaledBitmap(clip, sw, sh, true)
                val px = IntArray(sw * sh)
                small.getPixels(px, 0, sw, 0, 0, sw, sh)

                // 8 x 8 x 8 Töpfe: Anzahl, Summe Rot, Summe Grün, Summe Blau
                val count = IntArray(512)
                val sr = LongArray(512)
                val sg = LongArray(512)
                val sb = LongArray(512)
                val hsv = FloatArray(3)
                for (p in px) {
                    if ((p ushr 24) < 128) continue
                    Color.colorToHSV(p, hsv)
                    // zu blasse und zu dunkle Punkte taugen nicht als Schriftfarbe
                    if (hsv[1] < 0.22f || hsv[2] < 0.30f) continue
                    val r = Color.red(p)
                    val g = Color.green(p)
                    val b = Color.blue(p)
                    val k = (r shr 5) * 64 + (g shr 5) * 8 + (b shr 5)
                    count[k]++
                    sr[k] += r.toLong()
                    sg[k] += g.toLong()
                    sb[k] += b.toLong()
                }

                val order = (0 until 512).filter { count[it] > 0 }.sortedByDescending { count[it] }
                if (order.isEmpty()) return fallback(rnd)

                fun mean(k: Int): Int = Color.rgb(
                    (sr[k] / count[k]).toInt(),
                    (sg[k] / count[k]).toInt(),
                    (sb[k] / count[k]).toInt()
                )

                val first = order[0]
                val c1 = mean(first)
                val h1 = hueOf(c1)
                val minCount = max(2, (count[first] * 0.02f).toInt())

                var c2 = 0
                for (k in order.drop(1)) {
                    if (count[k] < minCount) break
                    val c = mean(k)
                    val d = abs(hueOf(c) - h1)
                    if (min(d, 360f - d) > 30f) {
                        c2 = c
                        break
                    }
                }
                if (c2 == 0) {
                    // nur ein Farbton im Bild: Gegenfarbe dazu nehmen
                    Color.colorToHSV(c1, hsv)
                    hsv[0] = (hsv[0] + 180f) % 360f
                    c2 = Color.HSVToColor(hsv)
                }
                return build(fit(c1), fit(c2))
            } catch (e: Exception) {
                return fallback(rnd)
            }
        }
    }
}
