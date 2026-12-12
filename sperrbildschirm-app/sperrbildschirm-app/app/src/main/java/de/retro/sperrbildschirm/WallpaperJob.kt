package de.retro.sperrbildschirm

import android.app.WallpaperManager
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlin.random.Random

/** Holt eine Schrift und ein Clipart vom Server, zeichnet das Bild und setzt es als Sperrbildschirm. */
object WallpaperJob {

    private val FONT_EXT = setOf("ttf", "otf")
    private val IMG_EXT = setOf("png", "jpg", "jpeg", "gif", "bmp", "webp")
    private val WEEKDAYS = arrayOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")
    private val MONTHS = arrayOf(
        "Januar", "Februar", "März", "April", "Mai", "Juni",
        "Juli", "August", "September", "Oktober", "November", "Dezember"
    )

    /** Schreibt Leerzeichen als %20 und hängt am Ende einen Schrägstrich an. */
    fun normUrl(s: String): String {
        val t = s.trim().replace(" ", "%20")
        return if (t.endsWith("/")) t else "$t/"
    }

    /**
     * @param force  Dateilisten neu laden und auch dann neu zeichnen, wenn heute schon gezeichnet wurde
     * @param reroll anderes Ergebnis als der Tageszufall (nur für den Knopf "Neu würfeln")
     */
    fun run(ctx: Context, force: Boolean, reroll: Boolean): String {
        val today = LocalDate.now()
        if (!force && !reroll && Prefs.getLong(ctx, "lastDay") == today.toEpochDay()) {
            return Prefs.get(ctx, "status")
        }

        val fontsUrl = Prefs.get(ctx, "fontsUrl")
        val clipUrl = Prefs.get(ctx, "clipUrl")
        val user = Prefs.get(ctx, "user")
        val pass = Prefs.get(ctx, "pass")
        if (fontsUrl.isBlank() || clipUrl.isBlank() || user.isBlank() || pass.isBlank()) {
            throw IllegalStateException("Bitte zuerst die Server-Daten eintragen.")
        }

        Prefs.put(ctx, "status", "Lade Dateiliste vom Server …")
        val client = NextcloudClient(user, pass)
        val fonts = cachedList(ctx, client, "fonts", fontsUrl, FONT_EXT, force || reroll)
        val clips = cachedList(ctx, client, "clips", clipUrl, IMG_EXT, force || reroll)
        if (fonts.isEmpty()) throw IOException("Im Schriften-Ordner wurden keine .ttf/.otf-Dateien gefunden.")
        if (clips.isEmpty()) throw IOException("Im Clipart-Ordner wurden keine Bilder gefunden.")

        val rnd = if (reroll) Random(System.nanoTime()) else Random(today.toEpochDay())
        val weekday = WEEKDAYS[today.dayOfWeek.value - 1]
        val dateStr = "${today.dayOfMonth}. ${MONTHS[today.monthValue - 1]}"

        val work = File(ctx.cacheDir, "work")
        work.deleteRecursively()
        work.mkdirs()

        // Schrift: erste der gewürfelten, die sich laden lässt (auch Symbol-Schriften sind erlaubt)
        Prefs.put(ctx, "status", "Lade Schrift …")
        var typeface: Typeface? = null
        var fontName = ""
        var lastError = ""
        for (url in fonts.shuffled(rnd).take(12)) {
            try {
                val ext = url.substringAfterLast('.', "ttf").lowercase()
                val f = File(work, "font_${System.nanoTime()}.$ext")
                client.download(url, f)
                typeface = Typeface.createFromFile(f)
                fontName = nameOf(url)
                break
            } catch (e: Exception) {
                lastError = "${nameOf(url)}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        if (typeface == null) throw IOException("Keine Schrift ladbar. Letzter Grund: $lastError")

        // Clipart: erst ein Ordner, dann eine Datei darin. So kommen kleine Ordner
        // genauso oft dran wie große, und die Bilder wiederholen sich nicht so schnell.
        Prefs.put(ctx, "status", "Lade Clipart …")
        val byFolder = clips.groupBy { it.substringBeforeLast('/') }
        val folders = byFolder.keys.sorted()
        val lastFolder = Prefs.get(ctx, "lastFolder")
        val folderPool = folders.filter { it != lastFolder }.ifEmpty { folders }
        val folder = folderPool.random(rnd)
        val inFolder = byFolder[folder] ?: clips
        val recent = Prefs.get(ctx, "recent").split("\n").filter { it.isNotBlank() }
        val unused = inFolder.filterNot { recent.contains(it) }
        val clipUrlPick = (if (unused.isNotEmpty()) unused else inFolder).random(rnd)
        Prefs.put(ctx, "lastFolder", folder)
        Prefs.put(ctx, "recent", (listOf(clipUrlPick) + recent).take(120).joinToString("\n"))
        val clipFile = File(work, "clip.${clipUrlPick.substringAfterLast('.', "png").lowercase()}")
        client.download(clipUrlPick, clipFile)
        val clip = trim(loadBitmap(clipFile, clipUrlPick))

        // Farben von Fenster und Schrift kommen aus dem Clipart
        val theme = ClipTheme.from(clip, rnd)

        // Bildgröße = echte Bildschirmgröße (Hochformat, mit Statusleiste und Navigationsleiste)
        val (w, h) = screenSize(ctx)

        // Das System zoomt den Sperrbildschirm-Hintergrund auf: das Fenster wird deshalb
        // nur in den Bereich gezeichnet, der danach sichtbar bleibt.
        val zoom = (Prefs.get(ctx, "zoom").trim().replace(',', '.').toFloatOrNull() ?: 1.10f).coerceIn(1.0f, 1.6f)
        val inset = (1f - 1f / zoom) / 2f + 0.006f
        val view = RectF(inset, inset, 1f - inset, 1f - inset)

        val backdrop: Bitmap? = try {
            BitmapFactory.decodeResource(ctx.resources, R.drawable.bliss)
        } catch (e: Throwable) {
            null
        }

        Prefs.put(ctx, "status", "Zeichne Bild …")
        val bmp = PaintRenderer(w, h, view, 0.285f, theme).render(fontName.substringBeforeLast('.'), nameOf(clipUrlPick).substringBeforeLast('.'), typeface, clip, backdrop)

        // Das ganze Bild soll sichtbar sein: Ausschnitt ausdrücklich auf das komplette Bild setzen
        val wm = WallpaperManager.getInstance(ctx)
        val wishBefore = "${wm.desiredMinimumWidth}×${wm.desiredMinimumHeight}"
        try {
            // sagt dem System: das Hintergrundbild hat genau Bildschirmgröße, bitte nicht aufzoomen
            wm.suggestDesiredDimensions(bmp.width, bmp.height)
        } catch (e: Exception) {
            // ohne diese Angabe geht es trotzdem weiter
        }
        wm.setBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), true, WallpaperManager.FLAG_LOCK)

        work.deleteRecursively()
        Prefs.putLong(ctx, "lastDay", today.toEpochDay())
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM. HH:mm"))
        val trunc = if (Prefs.get(ctx, "clipsTrunc") == "1")
            " ACHTUNG: Die Ordnersuche wurde abgebrochen, es sind nicht alle Ordner erfasst." else ""
        return "Fertig ($stamp): $weekday, $dateStr – Schrift: $fontName, Clipart: ${nameOf(clipUrlPick)}" +
            " aus ${Uri.decode(folder.substringAfterLast('/'))}" +
            " (Auswahl: ${clips.size} Bilder in ${folders.size} Ordnern, ${fonts.size} Schriften)$trunc" +
            " (Bild ${bmp.width}×${bmp.height}, Zoom-Ausgleich $zoom, System wünschte vorher $wishBefore," +
            " jetzt ${wm.desiredMinimumWidth}×${wm.desiredMinimumHeight})"
    }

    /** Echte Bildschirmgröße im Hochformat. */
    private fun screenSize(ctx: Context): Pair<Int, Int> {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val wmgr = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val b = wmgr.maximumWindowMetrics.bounds
                if (b.width() > 100 && b.height() > 100) {
                    return Pair(minOf(b.width(), b.height()), maxOf(b.width(), b.height()))
                }
            }
        } catch (e: Exception) {
            // Rückfall auf die einfache Angabe
        }
        val dm = Resources.getSystem().displayMetrics
        return Pair(minOf(dm.widthPixels, dm.heightPixels), maxOf(dm.widthPixels, dm.heightPixels))
    }

    private fun nameOf(url: String): String = Uri.decode(url.substringAfterLast('/'))

    private fun cachedList(
        ctx: Context, client: NextcloudClient, name: String,
        rootUrl: String, exts: Set<String>, refresh: Boolean
    ): List<String> {
        val f = File(ctx.filesDir, "$name.txt")
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 7L * 24 * 3600 * 1000
        if (!refresh && fresh) {
            val cached = f.readLines().filter { it.isNotBlank() }
            if (cached.isNotEmpty()) return cached
        }
        val list = client.listRecursive(rootUrl, exts, 9000)
        Prefs.put(ctx, name + "Trunc", if (client.lastTruncated) "1" else "0")
        f.writeText(list.joinToString("\n"))
        return list
    }

    private fun loadBitmap(file: File, label: String): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 2000 || bounds.outHeight / sample > 2000) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.path, opts)
            ?: throw IOException("Clipart nicht lesbar: ${nameOf(label)}")
    }

    private fun similar(a: Int, b: Int): Boolean {
        val d = Math.abs(((a shr 16) and 255) - ((b shr 16) and 255)) +
            Math.abs(((a shr 8) and 255) - ((b shr 8) and 255)) +
            Math.abs((a and 255) - (b and 255))
        return d < 60
    }

    /** Schneidet transparente oder einfarbige Ränder ab, damit der Rahmen eng um das Motiv liegt. */
    private fun trim(b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        if (w < 8 || h < 8) return b
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)

        // Hintergrundfarbe: stimmen mindestens drei Ecken überein, gilt diese Farbe als Hintergrund
        val corners = intArrayOf(px[0], px[w - 1], px[(h - 1) * w], px[w * h - 1])
        var bg: Int? = null
        if ((corners[0] ushr 24) > 200) {
            val same = corners.count { (it ushr 24) > 200 && similar(it, corners[0]) }
            if (same >= 3) bg = corners[0]
        }

        val rows = IntArray(h)
        val cols = IntArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = px[y * w + x]
                val isBg = (p ushr 24) <= 8 || (bg != null && similar(p, bg))
                if (!isBg) {
                    rows[y]++
                    cols[x]++
                }
            }
        }
        val minRow = maxOf(2, w / 400)
        val minCol = maxOf(2, h / 400)
        var y0 = 0
        while (y0 < h && rows[y0] < minRow) y0++
        var y1 = h - 1
        while (y1 > y0 && rows[y1] < minRow) y1--
        var x0 = 0
        while (x0 < w && cols[x0] < minCol) x0++
        var x1 = w - 1
        while (x1 > x0 && cols[x1] < minCol) x1--
        if (x1 <= x0 || y1 <= y0) return b
        if ((x1 - x0 + 1).toLong() * (y1 - y0 + 1) < w.toLong() * h / 50) return b

        val mx = maxOf(2, (x1 - x0) / 50)
        val my = maxOf(2, (y1 - y0) / 50)
        x0 = maxOf(0, x0 - mx)
        y0 = maxOf(0, y0 - my)
        x1 = minOf(w - 1, x1 + mx)
        y1 = minOf(h - 1, y1 + my)
        return Bitmap.createBitmap(b, x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    }
}
