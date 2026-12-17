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
        // Die Dateiliste wird nur beim Speichern neu geholt. Beim Würfeln und beim
        // Tageslauf reicht die gespeicherte Liste, das Durchsuchen dauert sonst zu lange.
        var (fonts, clips) = loadLists(ctx, client, fontsUrl, clipUrl, force)
        // Ist die gespeicherte Liste leer, wird der Server sofort neu durchsucht.
        // So werden neu hochgeladene Dateien auch ohne Knopfdruck gefunden.
        if ((fonts.isEmpty() || clips.isEmpty()) && !force) {
            val both = loadLists(ctx, client, fontsUrl, clipUrl, true)
            fonts = both.first
            clips = both.second
        }
        if (fonts.isEmpty()) throw IOException(
            "Im Schriften-Ordner wurden keine .ttf/.otf-Dateien gefunden. Geprüfte Adresse: $fontsUrl"
        )
        if (clips.isEmpty()) throw IOException("Im Clipart-Ordner wurden keine Bilder gefunden. Geprüfte Adresse: $clipUrl")

        val rnd = if (reroll) Random(System.nanoTime()) else Random(today.toEpochDay())
        val weekday = WEEKDAYS[today.dayOfWeek.value - 1]
        val dateStr = "${today.dayOfMonth}. ${MONTHS[today.monthValue - 1]}"

        val work = File(ctx.cacheDir, "work")
        work.deleteRecursively()
        work.mkdirs()

        // Schrift: erste der gewürfelten, die sich laden lässt (auch Symbol-Schriften sind erlaubt)
        Prefs.put(ctx, "status", "Lade Schrift …")
        var lastError = ""

        fun tryFonts(list: List<String>): Pair<Typeface, String>? {
            for (url in list.shuffled(rnd).take(25)) {
                try {
                    val ext = url.substringAfterLast('.', "ttf").lowercase()
                    val f = File(work, "font_${System.nanoTime()}.$ext")
                    client.download(url, f)
                    return Pair(Typeface.createFromFile(f), nameOf(url))
                } catch (e: Exception) {
                    lastError = "${e.message ?: e.javaClass.simpleName} – Adresse: $url"
                }
            }
            return null
        }

        var picked = tryFonts(fonts)
        if (picked == null && !force) {
            // Dateien verschoben oder umbenannt: Liste wegwerfen und neu einlesen
            Prefs.put(ctx, "status", "Schriftliste veraltet, lese den Server neu ein …")
            fonts = loadLists(ctx, client, fontsUrl, clipUrl, true).first
            picked = tryFonts(fonts)
        }
        val found = picked ?: throw IOException(
            "Keine der ${minOf(fonts.size, 25)} getesteten Schriften ließ sich laden " +
                "(${fonts.size} Schriften gefunden). Letzter Grund: $lastError"
        )
        val typeface = found.first
        val fontName = found.second

        // Clipart: aus einer gemischten Warteliste. Jedes Bild kommt erst wieder dran,
        // wenn alle anderen einmal gezeigt wurden.
        Prefs.put(ctx, "status", "Lade Clipart …")
        var clipUrlPick = nextClip(ctx, clips, rnd)
        var clipFile = File(work, "clip.${clipUrlPick.substringAfterLast('.', "png").lowercase()}")
        try {
            client.download(clipUrlPick, clipFile)
        } catch (e: NotFoundException) {
            if (force) throw e
            Prefs.put(ctx, "status", "Bildliste veraltet, lese den Server neu ein …")
            clips = loadLists(ctx, client, fontsUrl, clipUrl, true).second
            clipUrlPick = nextClip(ctx, clips, rnd)
            clipFile = File(work, "clip.${clipUrlPick.substringAfterLast('.', "png").lowercase()}")
            client.download(clipUrlPick, clipFile)
        }
        val folder = clipUrlPick.substringBeforeLast('/')
        val remaining = queueFile(ctx).let { if (it.exists()) it.readLines().count { l -> l.isNotBlank() } else 0 }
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
        // Bild sichern, damit es ohne Server erneut gesetzt werden kann
        try {
            File(ctx.filesDir, "last.png").outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } catch (e: Exception) {
            // ohne Sicherung geht es auch, dann nur kein erneutes Setzen
        }

        val wm = WallpaperManager.getInstance(ctx)
        val wishBefore = "${wm.desiredMinimumWidth}×${wm.desiredMinimumHeight}"
        applyWallpaper(ctx, bmp)

        work.deleteRecursively()
        Prefs.putLong(ctx, "lastDay", today.toEpochDay())
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM. HH:mm"))
        val listInfo = listOf(Prefs.get(ctx, "fontsInfo"), Prefs.get(ctx, "clipsInfo"))
            .filter { it.isNotBlank() }
            .joinToString(" | ")
        val trunc = if (Prefs.get(ctx, "clipsTrunc") == "1")
            " ACHTUNG: Die Ordnersuche wurde abgebrochen, es sind nicht alle Ordner erfasst." else ""
        return "Fertig ($stamp): $weekday, $dateStr – Schrift: $fontName, Clipart: ${nameOf(clipUrlPick)}" +
            " aus ${Uri.decode(folder.substringAfterLast('/'))}" +
            " (${clips.size} Bilder, ${fonts.size} Schriften; noch $remaining Bilder bis zur Wiederholung)" +
            (if (listInfo.isNotBlank()) " [Letzte Suche: $listInfo]" else "") + trunc +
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

    /** Setzt das Bild als Sperrbildschirm, auf Wunsch auch als Startbildschirm. */
    private fun applyWallpaper(ctx: Context, bmp: Bitmap) {
        val wm = WallpaperManager.getInstance(ctx)
        try {
            // Nur melden, wenn die Größe abweicht. Der Aufruf kann das System dazu bringen,
            // die Hintergrundbilder neu zu laden, und das soll nicht bei jedem Lauf passieren.
            if (wm.desiredMinimumWidth != bmp.width || wm.desiredMinimumHeight != bmp.height) {
                wm.suggestDesiredDimensions(bmp.width, bmp.height)
            }
        } catch (e: Exception) {
            // ohne diese Angabe geht es trotzdem weiter
        }
        var flags = WallpaperManager.FLAG_LOCK
        if (Prefs.get(ctx, "alsoHome") == "1") flags = flags or WallpaperManager.FLAG_SYSTEM
        wm.setBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), true, flags)
        // Kennnummer merken: daran erkennt die App später, ob das System das Bild ersetzt hat
        try {
            Prefs.putLong(ctx, "wpId", wm.getWallpaperId(WallpaperManager.FLAG_LOCK).toLong())
        } catch (e: Exception) {
            Prefs.putLong(ctx, "wpId", 0L)
        }
    }

    /**
     * Setzt das zuletzt gezeichnete Bild noch einmal, ohne Server und ohne neues Würfeln.
     * Nötig, weil Android den Sperrbildschirm manchmal auf den Standard zurücksetzt.
     */
    fun reapply(ctx: Context): String {
        val old = Prefs.get(ctx, "status").substringBefore(" [erneut gesetzt")
        val f = File(ctx.filesDir, "last.png")
        if (!f.exists()) return old

        // Erst prüfen, ob das Bild überhaupt noch hängt. Das kostet so gut wie nichts.
        val saved = Prefs.getLong(ctx, "wpId")
        if (saved != 0L) {
            try {
                val now = WallpaperManager.getInstance(ctx).getWallpaperId(WallpaperManager.FLAG_LOCK).toLong()
                if (now == saved) return old
            } catch (e: Exception) {
                // Kennnummer nicht lesbar: im Zweifel neu setzen
            }
        }

        val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return old
        applyWallpaper(ctx, bmp)
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM. HH:mm"))
        return "$old [vom System entfernt, erneut gesetzt $stamp]"
    }

    private fun queueFile(ctx: Context): File = File(ctx.filesDir, "queue.txt")

    /**
     * Nimmt das nächste Bild aus einer gemischten Warteliste und streicht es daraus.
     * Ist die Liste leer, wird neu gemischt. So wiederholt sich kein Bild,
     * bevor nicht alle anderen an der Reihe waren.
     */
    private fun nextClip(ctx: Context, clips: List<String>, rnd: Random): String {
        val qf = queueFile(ctx)
        val known = clips.toHashSet()
        var queue = if (qf.exists()) qf.readLines().filter { it.isNotBlank() && known.contains(it) } else emptyList()
        if (queue.isEmpty()) queue = clips.shuffled(rnd)

        // möglichst nicht zweimal hintereinander aus demselben Ordner
        val lastFolder = Prefs.get(ctx, "lastFolder")
        var idx = queue.indexOfFirst { it.substringBeforeLast('/') != lastFolder }
        if (idx < 0) idx = 0
        val pick = queue[idx]

        val rest = ArrayList<String>(queue.size - 1)
        for (i in queue.indices) if (i != idx) rest.add(queue[i])
        try {
            qf.writeText(rest.joinToString("\n"))
        } catch (e: Exception) {
            // ohne gespeicherte Warteliste wird beim nächsten Mal neu gemischt
        }
        Prefs.put(ctx, "lastFolder", pick.substringBeforeLast('/'))
        return pick
    }

    private fun nameOf(url: String): String = Uri.decode(url.substringAfterLast('/'))

    /**
     * Holt beide Listen. Zeigen beide Felder auf denselben Ordner, wird der Server
     * nur einmal durchsucht und das Ergebnis nach Dateiendung aufgeteilt.
     */
    private fun loadLists(
        ctx: Context, client: NextcloudClient,
        fontsUrl: String, clipUrl: String, refresh: Boolean
    ): Pair<List<String>, List<String>> {
        if (fontsUrl != clipUrl) {
            return Pair(
                cachedList(ctx, client, "fonts", fontsUrl, FONT_EXT, refresh),
                cachedList(ctx, client, "clips", clipUrl, IMG_EXT, refresh)
            )
        }

        val ff = File(ctx.filesDir, "fonts.txt")
        val cf = File(ctx.filesDir, "clips.txt")
        val oldFonts = if (ff.exists()) ff.readLines().filter { it.isNotBlank() } else emptyList()
        val oldClips = if (cf.exists()) cf.readLines().filter { it.isNotBlank() } else emptyList()
        val age = System.currentTimeMillis() - minOf(
            if (ff.exists()) ff.lastModified() else 0L,
            if (cf.exists()) cf.lastModified() else 0L
        )
        if (!refresh && oldFonts.isNotEmpty() && oldClips.isNotEmpty() && age < 30L * 24 * 3600 * 1000) {
            return Pair(oldFonts, oldClips)
        }

        Prefs.put(ctx, "status", "Durchsuche Ordner auf dem Server … (das dauert ein paar Minuten)")
        val all = try {
            client.listRecursive(fontsUrl, FONT_EXT + IMG_EXT, 9000) { dirs, files ->
                Prefs.put(ctx, "status", "Durchsuche Ordner … $dirs Ordner, $files Dateien gefunden")
            }
        } catch (e: Exception) {
            if (!refresh && oldFonts.isNotEmpty() && oldClips.isNotEmpty()) return Pair(oldFonts, oldClips)
            throw IOException("Ordnersuche fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}")
        }

        val fonts = all.filter { FONT_EXT.contains(it.substringAfterLast('.', "").lowercase()) }
        val clips = all.filter { IMG_EXT.contains(it.substringAfterLast('.', "").lowercase()) }
        if (fonts.isEmpty() && clips.isEmpty()) {
            if (!refresh && oldFonts.isNotEmpty() && oldClips.isNotEmpty()) return Pair(oldFonts, oldClips)
            throw IOException(
                "Keine passenden Dateien gefunden in $fontsUrl " +
                    "(${client.lastDirs} Ordner durchsucht, ${client.lastFailedDirs} nicht lesbar" +
                    (if (client.lastDirError.isNotBlank()) ", Grund: ${client.lastDirError}" else "") + ")"
            )
        }
        if (fonts.isNotEmpty()) ff.writeText(fonts.joinToString("\n"))
        if (clips.isNotEmpty()) cf.writeText(clips.joinToString("\n"))
        Prefs.put(ctx, "clipsTrunc", if (client.lastTruncated) "1" else "0")
        Prefs.put(
            ctx, "clipsInfo",
            "${fonts.size} Schriften und ${clips.size} Bilder aus ${client.lastDirs} Ordnern" +
                (if (client.lastFailedDirs > 0) ", ${client.lastFailedDirs} Ordner nicht lesbar (${client.lastDirError})" else "")
        )
        Prefs.put(ctx, "fontsInfo", "")
        return Pair(if (fonts.isNotEmpty()) fonts else oldFonts, if (clips.isNotEmpty()) clips else oldClips)
    }

    private fun cachedList(
        ctx: Context, client: NextcloudClient, name: String,
        rootUrl: String, exts: Set<String>, refresh: Boolean
    ): List<String> {
        val f = File(ctx.filesDir, "$name.txt")
        val cached = if (f.exists()) f.readLines().filter { it.isNotBlank() } else emptyList()
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 30L * 24 * 3600 * 1000
        if (!refresh && fresh && cached.isNotEmpty()) return cached

        Prefs.put(ctx, "status", "Durchsuche Ordner auf dem Server … (das dauert ein paar Minuten)")
        val list = try {
            client.listRecursive(rootUrl, exts, 9000) { dirs, files ->
                Prefs.put(ctx, "status", "Durchsuche Ordner … $dirs Ordner, $files Dateien gefunden")
            }
        } catch (e: Exception) {
            // Beim ausdrücklichen Neueinlesen soll der Fehler sichtbar sein
            if (refresh || cached.isEmpty()) {
                throw IOException("Ordnersuche fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}")
            }
            return cached
        }
        if (list.isEmpty()) {
            if (cached.isNotEmpty() && !refresh) return cached
            throw IOException(
                "Keine passenden Dateien gefunden in $rootUrl " +
                    "(${client.lastDirs} Ordner durchsucht, ${client.lastFailedDirs} nicht lesbar" +
                    (if (client.lastDirError.isNotBlank()) ", Grund: ${client.lastDirError}" else "") + ")"
            )
        }
        Prefs.put(ctx, name + "Trunc", if (client.lastTruncated) "1" else "0")
        Prefs.put(
            ctx, name + "Info",
            "${list.size} Dateien aus ${client.lastDirs} Ordnern" +
                (if (client.lastFailedDirs > 0) ", ${client.lastFailedDirs} Ordner nicht lesbar (${client.lastDirError})" else "")
        )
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
