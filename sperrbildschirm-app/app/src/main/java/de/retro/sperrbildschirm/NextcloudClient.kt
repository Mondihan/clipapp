package de.retro.sperrbildschirm

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/** Datei liegt nicht mehr unter dieser Adresse, die gespeicherte Liste ist veraltet. */
class NotFoundException(message: String) : IOException(message)

/** Vorübergehendes Problem, etwa wenn der Server wegen zu vieler Anfragen bremst. */
class RetriableException(message: String) : IOException(message)

/** Minimaler WebDAV-Client: Ordner auflisten und Dateien laden. */
class NextcloudClient(user: String, pass: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val auth = Credentials.basic(user, pass)

    data class Entry(val url: String, val isDir: Boolean)

    /** Zahl der durchsuchten Ordner beim letzten Lauf von [listRecursive]. */
    var lastDirs: Int = 0
        private set

    /** true, wenn die Suche abgebrochen wurde und nicht alle Ordner erfasst sind. */
    var lastTruncated: Boolean = false
        private set

    /** Zahl der Ordner, die beim letzten Lauf nicht gelesen werden konnten. */
    var lastFailedDirs: Int = 0
        private set

    /** Grund des letzten nicht lesbaren Ordners. */
    var lastDirError: String = ""
        private set

    /** Listet genau eine Ordnerebene auf und versucht es bei Zeitüberschreitung erneut. */
    fun list(folderUrl: String): List<Entry> {
        var last: IOException? = null
        for (attempt in 1..3) {
            try {
                return listOnce(folderUrl)
            } catch (e: IOException) {
                val msg = e.message ?: ""
                val retriable = e is RetriableException || e is java.net.SocketTimeoutException ||
                    msg.contains("timeout", true) || msg.contains("reset", true)
                if (!retriable || attempt == 3) throw e
                last = e
                try {
                    Thread.sleep(2500L * attempt)
                } catch (ie: InterruptedException) {
                    throw e
                }
            }
        }
        throw last ?: IOException("Ordner nicht lesbar: $folderUrl")
    }

    private fun listOnce(folderUrl: String): List<Entry> {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
            .toRequestBody("application/xml".toMediaType())
        val req = Request.Builder()
            .url(folderUrl)
            .method("PROPFIND", body)
            .header("Authorization", auth)
            .header("Depth", "1")
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw IOException("Anmeldung abgelehnt (401). Benutzername oder App-Passwort prüfen.")
            if (resp.code == 404) throw IOException("Ordner nicht gefunden (404): $folderUrl")
            if (resp.code == 429 || resp.code >= 500) {
                throw RetriableException("Server bremst oder streikt gerade (Code ${resp.code})")
            }
            if (resp.code != 207) throw IOException("Server antwortet mit Code ${resp.code}")
            val xml = resp.body?.string() ?: throw IOException("Leere Antwort vom Server")
            return parse(xml, folderUrl)
        }
    }

    private fun parse(xml: String, folderUrl: String): List<Entry> {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val base = URI.create(folderUrl)
        val selfPath = base.path.trimEnd('/')
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        val result = ArrayList<Entry>()
        for (i in 0 until responses.length) {
            val r = responses.item(i) as Element
            val hrefNodes = r.getElementsByTagNameNS("DAV:", "href")
            if (hrefNodes.length == 0) continue
            val href = hrefNodes.item(0).textContent.trim()
            val resolved = base.resolve(href)
            if (resolved.path.trimEnd('/') == selfPath) continue
            val isDir = r.getElementsByTagNameNS("DAV:", "collection").length > 0
            result.add(Entry(resolved.toString(), isDir))
        }
        return result
    }

    /** Durchsucht Unterordner (Breitensuche) und liefert alle Dateien mit passender Endung. */
    fun listRecursive(
        rootUrl: String,
        extensions: Set<String>,
        maxRequests: Int = 300,
        onProgress: (dirs: Int, files: Int) -> Unit = { _, _ -> }
    ): List<String> {
        lastFailedDirs = 0
        lastDirError = ""
        val files = ArrayList<String>()
        val queue = ArrayDeque<String>()
        val seen = HashSet<String>()
        queue.add(rootUrl)
        seen.add(rootUrl)
        var requests = 0
        while (queue.isNotEmpty() && requests < maxRequests) {
            val dir = queue.removeFirst()
            requests++
            if (requests % 15 == 0) onProgress(requests, files.size)
            val entries = try {
                list(dir)
            } catch (e: Exception) {
                lastFailedDirs++
                lastDirError = "${e.message ?: e.javaClass.simpleName}"
                // Der Startordner muss lesbar sein, sonst stimmt etwas Grundsätzliches nicht
                if (requests == 1) throw e
                continue
            }
            for (e in entries) {
                if (e.isDir) {
                    val sub = if (e.url.endsWith("/")) e.url else e.url + "/"
                    if (seen.add(sub)) queue.add(sub)
                } else {
                    val ext = e.url.substringAfterLast('.', "").lowercase()
                    if (extensions.contains(ext)) files.add(e.url)
                }
            }
        }
        lastDirs = requests
        lastTruncated = queue.isNotEmpty()
        return files
    }

    fun download(url: String, target: File) {
        val req = Request.Builder().url(url).header("Authorization", auth).build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 404) throw NotFoundException("Code 404 bei $url")
            if (!resp.isSuccessful) throw IOException("Download fehlgeschlagen (Code ${resp.code})")
            val body = resp.body ?: throw IOException("Leere Antwort beim Download")
            body.byteStream().use { input ->
                target.outputStream().use { out -> input.copyTo(out) }
            }
        }
    }
}
