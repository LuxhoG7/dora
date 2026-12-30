package app.series.core

import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.IOException

data class Episodio(val titulo: String, val url: String)
data class Serie(val titulo: String, val url: String, val episodios: List<Episodio>)
data class Stream(val url: String, val headers: Map<String, String>, val subtitulos: List<Pair<String, String>>)

class PlaylistManager(val serie: Serie, var index: Int = 0) {
    val actual get() = serie.episodios[index]
    val siguiente get() = serie.episodios.getOrNull(index + 1)
    fun avanzar(): Boolean = (siguiente != null).also { if (it) index++ }
}

private const val UA = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Safari/537.36"
private val http = OkHttpClient()
private val media = Regex("""https?://[^\s"'<>]+?\.(m3u8|mp4)(\?[^\s"'<>]*)?""")
private fun isMedia(u: String) = u.substringBefore('?').let { it.endsWith(".m3u8") || it.endsWith(".mp4") }

private fun get(url: String, referer: String = url): String =
    http.newCall(Request.Builder().url(url).header("User-Agent", UA).header("Referer", referer).build())
        .execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body!!.string()
        }

object CatalogLoader {
    /** Admite: enlace directo, lista .m3u de episodios o página HTML con enlaces a capítulos. */
    fun load(url: String): Serie {
        val single = Serie(url.trimEnd('/').substringAfterLast('/'), url, listOf(Episodio("Video", url)))
        if (url.substringBefore('?').endsWith(".mp4")) return single
        val body = get(url)
        if (body.startsWith("#EXTM3U")) {
            if (body.contains("#EXT-X-")) return single
            var name = ""
            val eps = body.lines().map { it.trim() }.mapNotNull { line ->
                when {
                    line.startsWith("#EXTINF") -> { name = line.substringAfter(','); null }
                    line.startsWith("http") -> Episodio(name.ifBlank { line.substringAfterLast('/') }, line)
                    else -> null
                }
            }
            return single.copy(episodios = eps.ifEmpty { throw IOException("Lista vacía") })
        }
        val doc = Jsoup.parse(body, url)
        val pattern = Regex("""(?i)(episod|cap[ií]tulo|\bep[-_ ]?\d)""")
        var eps = doc.select("a[href]")
            .filter { pattern.containsMatchIn(it.text() + " " + it.attr("href")) }
            .map { Episodio(it.text().ifBlank { it.attr("href") }, it.absUrl("href")) }
            .filter { it.url.startsWith("http") }
            .distinctBy { it.url }
        val number = { e: Episodio -> Regex("""\d+""").findAll(e.titulo).lastOrNull()?.value?.toLongOrNull() }
        if (eps.all { number(it) != null }) eps = eps.sortedBy { number(it) }
        val title = doc.title().ifBlank { single.titulo }
        return Serie(title, url, eps.ifEmpty { listOf(Episodio(title, url)) })
    }
}

object StreamResolver {
    fun resolve(url: String, referer: String = url, depth: Int = 0): Stream {
        val headers = mapOf("User-Agent" to UA, "Referer" to referer)
        if (isMedia(url)) return Stream(url, headers, emptyList())
        val body = get(url, referer)
        val doc = Jsoup.parse(body, url)
        val subs = doc.select("track[src]").map { it.attr("srclang").ifBlank { "es" } to it.absUrl("src") }
        val found = doc.select("video[src], video source[src]").map { it.absUrl("src") }.firstOrNull { isMedia(it) }
            ?: media.find(body.replace("\\/", "/"))?.value
        if (found != null) return Stream(found, mapOf("User-Agent" to UA, "Referer" to url), subs)
        val frame = doc.selectFirst("iframe[src]")?.absUrl("src")
        if (depth < 2 && !frame.isNullOrBlank()) return resolve(frame, url, depth + 1)
        throw IOException("No se encontró video en la página")
    }
}
