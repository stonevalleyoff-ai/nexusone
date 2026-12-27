package fr.rbb.nexuspoche.savoir

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.time.LocalDate

/** Ce qu'une recherche a donné, avec les mots exacts des pages. [envoye] : ce qui est sorti du téléphone. */
data class Trouve(val demande: Demande, val envoye: String, val extraits: List<Extrait>) {
    /** La réponse telle que la mémoire la garde et que le modèle la lira : le premier extrait et d'où il vient. */
    val texte get() = extraits[0].let { "D'après ${it.site}${if (it.site == "Wikipédia") ", page « ${it.titre} »" else ""} : ${it.texte}" }

    /** Ce que la voix en dit : à partir de la phrase qui répond. */
    val aVoix get() = extraits[0].let { e -> "D'après ${e.site}. " + e.texte.substring(maxOf(0, e.texte.indexOf(e.cle))) }
}

/** Cherche sur Wikipédia ou sur Internet, et garde les phrases qui répondent. */
class Recherche(private val reseau: Reseau = ParInternet) {
    /** null : rien trouvé. [SansReponse] : le service n'a pas pu répondre. */
    fun chercher(d: Demande): Trouve? = try {
        if (d.ou == Ou.WIKIPEDIA) wikipedia(d) else internet(d)
    } catch (e: JSONException) {
        throw SansReponse("La réponse reçue n'est pas lisible.")
    }

    fun annuler() = reseau.annuler()

    private fun wikipedia(d: Demande): Trouve? {
        val sujet = Demandes.sujet(d.quoi)
        val pages = pages("$WIKIPEDIA&generator=search&gsrlimit=4&prop=extracts%7Cpageprops%7Cinfo&inprop=url&exintro=1&explaintext=1&exlimit=max&ppprop=disambiguation&gsrsearch=" + code(sujet))
        if (pages.isEmpty()) return null
        val tete = tete(sujet, pages)
        if (Passages.definition(d.quoi)) return Passages.debut(tete, LONG)?.takeIf { Passages.porte(tete.titre, sujet) || d.explicite }?.let { Trouve(d, sujet, listOf(it)) }
        // Le début des pages suffit souvent ; sinon on lit la première en entier.
        val court = Passages.choisir(d.quoi, listOf(tete) + pages.filter { it !== tete }, LONG).firstOrNull()
        if (court != null && Passages.repond(court.texte, d.quoi)) return Trouve(d, sujet, listOf(court))
        val entiere = pages("$WIKIPEDIA&titles=${code(tete.titre)}&prop=extracts%7Cinfo&inprop=url&explaintext=1")
        val long = Passages.choisir(d.quoi, entiere, LONG).firstOrNull()
        return listOfNotNull(long, court).firstOrNull { d.explicite || Passages.repond(it.texte, d.quoi) || Passages.explication(d.quoi) }?.let { Trouve(d, sujet, listOf(it)) }
    }

    /** La page qui porte le nom demandé, sinon la première. */
    private fun tete(sujet: String, pages: List<Lue>): Lue {
        val s = Demandes.simple(sujet).split(' ').map(Passages::racine)
        return pages.firstOrNull { p -> Demandes.simple(p.titre).split(' ').filter { it !in PETITS }.map(Passages::racine) == s.filter { it !in PETITS } } ?: pages[0]
    }

    private fun pages(adresse: String): List<Lue> {
        val liste = JSONObject(reseau.demander(adresse, null, emptyMap())).optJSONObject("query")?.optJSONArray("pages") ?: return emptyList()
        return (0 until liste.length()).map(liste::getJSONObject).sortedBy { it.optInt("index") }
            .filter { it.optJSONObject("pageprops")?.has("disambiguation") != true && it.optString("extract").length > 40 }
            .map { Lue(it.getString("title"), "Wikipédia", it.optString("fullurl"), Passages.depuisWikipedia(it.getString("extract"))) }
    }

    private fun internet(d: Demande): Trouve? {
        val envoi = JSONObject().put("query", d.quoi).put("max_results", 6).put("snippet_max_length", 700).put("exclude_domains", JSONArray(listOf("cards.keenable.ai")))
        val liste = JSONObject(reseau.demander(INTERNET, envoi.toString(), mapOf("X-Keenable-Title" to "Assistant"))).optJSONArray("results") ?: return null
        val pages = (0 until liste.length()).map(liste::getJSONObject).filter { it.optString("url").startsWith("https://") }.map {
            val site = site(it.getString("url"))
            Lue(it.optString("title").ifBlank { site }, site, it.getString("url"), Passages.depuisMarkdown(it.optString("snippet")), date(it.optString("published_at")))
        }.filter { it.paragraphes.isNotEmpty() }
        val choisis = Passages.choisir(d.quoi, pages, LONG, Demandes.actuel(d.quoi)).distinctBy { it.site }.take(2)
        return if (choisis.isEmpty()) null else Trouve(d, d.quoi, choisis)
    }

    companion object {
        private const val WIKIPEDIA = "https://fr.wikipedia.org/w/api.php?action=query&redirects=1&format=json&formatversion=2"
        private const val INTERNET = "https://api.keenable.ai/v1/search/public"
        /** Lettres citées d'une page : une dizaine de lignes sur un téléphone. */
        const val LONG = 450
        private val PETITS = setOf("le", "la", "les", "l", "de", "du", "des", "d", "un", "une")
        private fun code(s: String) = URLEncoder.encode(s, "UTF-8")
        internal fun site(adresse: String) = try { URI(adresse).host.removePrefix("www.") } catch (e: Exception) { adresse.removePrefix("https://").substringBefore('/') }
        private fun date(iso: String) = try { LocalDate.parse(iso.take(10)) } catch (e: Exception) { null }
    }
}
