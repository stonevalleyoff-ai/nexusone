package fr.rbb.tableaudebord.net

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.InputStream
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** Un article d'actualité (flux public Google Actualités, sans compte ni clé). */
@Serializable
data class Article(
    val titre: String,
    val lien: String,
    val source: String? = null,
    /** Date de publication en millisecondes, 0 si inconnue. */
    val publieLe: Long = 0L,
)

/**
 * Lecture des flux RSS de Google Actualités, en français.
 * Seuls les mots-clés des centres d'intérêt partent vers Google : jamais tes mails ni ton compte.
 */
class Actualites {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Les grands titres du moment. */
    suspend fun aLaUne(max: Int = 6): List<Article> = lire(base("https://news.google.com/rss").build().toString(), max)

    /** Les articles des deux derniers jours sur un sujet. */
    suspend fun surLeTheme(theme: String, max: Int = 5): List<Article> {
        val url = base("https://news.google.com/rss/search")
            .addQueryParameter("q", "$theme when:2d")
            .build().toString()
        return lire(url, max)
    }

    private fun base(url: String) = url.toHttpUrl().newBuilder()
        .addQueryParameter("hl", "fr")
        .addQueryParameter("gl", "FR")
        .addQueryParameter("ceid", "FR:fr")

    private suspend fun lire(url: String, max: Int): List<Article> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android) TableauDeBord").get().build()
        http.newCall(req).execute().use { rep ->
            if (!rep.isSuccessful) throw IOException("Actualités indisponibles (${rep.code})")
            val corps = rep.body ?: throw IOException("Actualités vides")
            corps.byteStream().use { analyser(it) }
                .sortedByDescending { it.publieLe }
                .take(max)
        }
    }

    private fun analyser(flux: InputStream): List<Article> {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(flux, null)
        val articles = mutableListOf<Article>()
        var dansItem = false
        var titre = ""
        var lien = ""
        var source: String? = null
        var date = 0L
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "item" -> {
                        dansItem = true
                        titre = ""; lien = ""; source = null; date = 0L
                    }
                    "title" -> if (dansItem) titre = p.nextText().trim()
                    "link" -> if (dansItem) lien = p.nextText().trim()
                    "source" -> if (dansItem) source = p.nextText().trim().ifEmpty { null }
                    "pubDate" -> if (dansItem) date = dateRss(p.nextText())
                }
                XmlPullParser.END_TAG -> if (p.name == "item") {
                    dansItem = false
                    if (titre.isNotEmpty() && lien.startsWith("http")) {
                        // Google ajoute « - Nom du journal » à la fin du titre.
                        val propre = source?.let { titre.removeSuffix(" - $it") } ?: titre
                        articles += Article(propre, lien, source, date)
                    }
                }
            }
        }
        return articles
    }

    private fun dateRss(texte: String): Long = runCatching {
        ZonedDateTime.parse(texte.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrDefault(0L)
}
