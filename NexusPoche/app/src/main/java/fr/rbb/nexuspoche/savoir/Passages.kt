package fr.rbb.nexuspoche.savoir

import java.time.LocalDate
import kotlin.math.ln

/** Une page lue sur Internet : ses paragraphes, chacun découpé en phrases. */
data class Lue(val titre: String, val site: String, val adresse: String, val paragraphes: List<List<String>>, val date: LocalDate? = null)

/** Ce qu'on garde d'une page pour répondre, mot pour mot. [cle] : la phrase, dans [texte], qui répond le mieux. */
data class Extrait(val titre: String, val site: String, val adresse: String, val texte: String, val date: LocalDate? = null, val cle: String = "")

/** Choisit, dans les pages lues, les phrases qui répondent à la question. */
object Passages {
    /** Ce que la réponse doit contenir. */
    internal enum class Attendu { DATE, PRIX, NOMBRE, TAUX, NOM, GESTES, HEURES, RIEN }

    /** Un point qui ne finit pas la phrase : « av. J.-C. », « M. Dupont », « V. Hugo ». */
    private val ABREGE = Regex("(?:\\b(?:M|MM|Mme|Dr|St|Ste|av|apr|env|art|vol|no|p|cf|etc|ex|Jr|Sr|J|C)|[A-Z]|\\bJ\\.-C)\\.$")
    private val COUPE = Regex("(?<=[.!?…])[»\"”]?\\s+(?=[\\p{Lu}«\"“\\d•-])")

    fun phrases(texte: String): List<String> {
        val sorties = mutableListOf<String>()
        var debut = 0
        for (c in COUPE.findAll(texte)) {
            val s = texte.substring(debut, c.range.first).trim()
            if (ABREGE.containsMatchIn(s)) continue
            if (s.isNotEmpty()) sorties += s
            debut = c.range.last + 1
        }
        texte.substring(debut).trim().let { if (it.isNotEmpty()) sorties += it }
        return sorties
    }

    private val DEFINITION = Regex("\\b(?:c est quoi|qu est ce qu|qu est ce que c est|que veut dire|que signifie|definition|parle moi d|qui (?:est|etait|sont|etaient|fut)|qu est ce)\\b")
    private val EXPLICATION = Regex("\\b(?:pourquoi|comment|explique|difference|histoire|resume|a quoi|consequences|causes?)\\b")

    /** « C'est quoi… », « qui était… » : le début de la page répond. */
    fun definition(question: String): Boolean {
        val t = Demandes.simple(question)
        return DEFINITION.containsMatchIn(t) && Demandes.aspects(question).isEmpty() && !EXPLICATION.containsMatchIn(t)
    }

    /** Il faut lire et reformuler : une seule phrase citée ne suffit pas. */
    fun explication(question: String) = EXPLICATION.containsMatchIn(Demandes.simple(question)) && !Regex("\\bcomment s appelle").containsMatchIn(Demandes.simple(question))

    internal fun attendu(question: String): Attendu {
        val t = Demandes.simple(question)
        return when {
            Demandes.modeDEmploi(question) -> Attendu.GESTES
            Regex("\\b(?:horaires?|ouvert(?:e|s|es)?|ferme(?:e|s|es)?|ouvre|a quelle heure)\\b").containsMatchIn(t) -> Attendu.HEURES
            Regex("\\b(?:quand|date|annee|quel jour|siecle|nee? en)\\b").containsMatchIn(t) -> Attendu.DATE
            Regex("\\b(?:prix|coute\\w*|cout|tarifs?|salaire|smic|montant)\\b").containsMatchIn(t) -> Attendu.PRIX
            Regex("\\b(?:taux|pourcentage|inflation|part|proportion)\\b").containsMatchIn(t) -> Attendu.TAUX
            Regex("\\b(?:combien|hauteur|altitude|longueur|superficie|population|taille|poids|vitesse|temperature|distance|profondeur|duree|age|numero|score|mesure|pese|haut|haute|long|longue)\\b").containsMatchIn(t) -> Attendu.NOMBRE
            Regex("\\b(?:qui|quel(?:le)? (?:est|etait) l[ea]? ?(?:auteur|capitale|president|maire|nom)|comment s appelle|ou (?:est|se|sont))\\b").containsMatchIn(t) -> Attendu.NOM
            else -> Attendu.RIEN
        }
    }

    private val DATE = Regex("\\b(?:1\\d{3}|20\\d{2})\\b|\\b\\d{1,2}(?:er)? (?:janvier|f[ée]vrier|mars|avril|mai|juin|juillet|ao[uû]t|septembre|octobre|novembre|d[ée]cembre)\\b|\\b[IVX]+e siècle", RegexOption.IGNORE_CASE)
    private val PRIX = Regex("\\d[\\d\\s,.]*\\s?(?:€|euros?|EUR)", RegexOption.IGNORE_CASE)
    /** Un pourcentage compare : il ne dit ni une hauteur, ni une vitesse, ni une population. */
    private val NOMBRE = Regex("(?<![\\d.,])\\d+(?:[.,]\\d+)?(?![\\d.,]*\\d)(?![\\s\\u00a0\\u202f]?%)")
    /** « Versez », « laissez agir » : ce que dit un mode d'emploi. */
    private val GESTES = Regex("(?<![\\p{L}])(?!(?:vous|avez|devez|pouvez|voulez|souhaitez|savez|êtes|chez|assez)\\b)\\p{L}{3,}ez(?![\\p{L}])|\\b\\d+ (?:min|minutes|heures?)\\b|^(?:Étape|\\d+[.)]) ", RegexOption.IGNORE_CASE)
    private val HEURE = Regex("\\b\\d{1,2} ?(?:h|H|heures?|:)(?: ?\\d{2})?(?![\\p{L}\\d])")
    /** Une valeur dépassée, que la page donne avant ou après l'actuelle. */
    private val ANCIENNE = Regex("\\b(?:a l origine|initiale(?:ment)?|autrefois|a l epoque|jusqu en \\d{4}|avant (?:de|d etre))\\b")
    private val NOM = Regex("(?<=[\\p{L},»] )\\p{Lu}\\p{L}+")

    private fun contient(phrase: String, a: Attendu) = when (a) {
        Attendu.DATE -> DATE.containsMatchIn(phrase)
        Attendu.PRIX -> PRIX.containsMatchIn(phrase)
        Attendu.NOMBRE -> NOMBRE.containsMatchIn(phrase)
        Attendu.TAUX -> phrase.any(Char::isDigit)
        Attendu.NOM -> NOM.containsMatchIn(phrase)
        Attendu.GESTES -> GESTES.containsMatchIn(phrase)
        Attendu.HEURES -> HEURE.containsMatchIn(phrase)
        Attendu.RIEN -> true
    }

    /** Vrai si [texte] parle de ce qu'on demande et contient le genre de réponse attendu. */
    internal fun repond(texte: String, question: String): Boolean {
        val attendu = attendu(question)
        val aspects = Demandes.aspects(question)
        val voulus = Demandes.reponses(aspects).map(::racine)
        val superlatif = Demandes.superlatif(question)
        if (superlatif != null) {
            val termes = Demandes.termes(question).map(::racine)
            return phrases(texte).any { p -> superlatif in Demandes.simple(p) && racines(p).containsAll(termes) }
        }
        // La réponse et ce qu'on demande dans une même phrase, sinon c'est une coïncidence.
        if (attendu != Attendu.RIEN) return if (aspects.isEmpty()) contient(texte, attendu)
            else phrases(texte).any { p -> contient(p, attendu) && racines(unites(p)).let { mots -> voulus.any { it in mots } } }
        val dit = annonce(voulus) ?: return false
        return phrases(texte).any { dit.containsMatchIn(Demandes.simple(it)) }
    }

    /** « La langue officielle est le portugais » répond ; « sa langue a évolué » en parle seulement. */
    private fun annonce(voulus: Collection<String>): Regex? = if (voulus.isEmpty()) null
        else "(?:${voulus.joinToString("|")})s?".let { Regex("\\b$it\\b[a-z ]{0,40}\\b(?:est|sont)\\b|\\b(?:est|sont) [a-z ]{0,25}\\b$it\\b") }

    /** Vrai si une page intitulée [titre] parle bien de [sujet], et pas d'un sujet voisin. */
    internal fun porte(titre: String, sujet: String): Boolean = racines(sujet).let { s -> s.count { it in racines(titre) } * 2 >= s.size }

    internal fun racine(mot: String) = if (mot.length > 4 && mot.last() in "sx") mot.dropLast(1) else mot
    private fun racines(texte: String) = Demandes.simple(texte).split(' ').filter { it.isNotEmpty() }.map(::racine).toSet()

    private val UNITE = Regex("(?<=\\d[\\s\\u00a0\\u202f]?)(?:m|km|kg|km/h|km/s|m/s)(?![\\p{L}\\p{N}/²³])")
    private val EN_LETTRES = mapOf("m" to " mètres", "km" to " kilomètres", "kg" to " kilogrammes", "km/h" to " kilomètres heure vitesse", "km/s" to " kilomètres seconde vitesse", "m/s" to " mètres seconde vitesse")

    /** « 330 m » répond comme « 330 mètres ». */
    private fun unites(phrase: String) = UNITE.replace(phrase) { EN_LETTRES.getValue(it.value) }

    private class Candidate(val page: Int, val rang: Int, val phrase: String, val plat: String) {
        val mots = plat.split(' ').map(::racine).toSet()
        var note = 0.0
    }

    private val ANGLAIS = Regex("\\b(?:the|and|with|was|were|is|are|from|for)\\b", RegexOption.IGNORE_CASE)

    /**
     * De chaque page, le passage qui répond le mieux, d'au plus [budget] lettres ; les meilleures pages d'abord.
     * Vide si aucune ne parle de ce qu'on demande. [recente] : la réponse change avec le temps, une vieille page passe après.
     */
    fun choisir(question: String, pages: List<Lue>, budget: Int, recente: Boolean = false, aujourdhui: LocalDate = LocalDate.now()): List<Extrait> {
        val termes = Demandes.termes(question).map(::racine).toSet()
        val aspects = Demandes.aspects(question)
        val voulus = Demandes.reponses(aspects).map(::racine).toSet()
        val sujet = termes - aspects.map(::racine).toSet()
        val attendu = attendu(question)
        val dit = if (attendu == Attendu.RIEN) annonce(voulus) else null
        val superlatif = Demandes.superlatif(question)
        val toutes = pages.flatMapIndexed { i, p -> p.paragraphes.flatten().mapIndexed { k, s -> Candidate(i, k, s, Demandes.simple(unites(s))) } }
        val compte = HashMap<String, Int>()
        for (c in toutes) for (m in c.mots) if (m in termes || m in voulus) compte.merge(m, 1, Int::plus)
        fun poids(m: String) = ln(1 + toutes.size.toDouble() / (1 + (compte[m] ?: 0)))
        val titres = pages.map { racines(it.titre) }
        for (c in toutes) {
            val titre = titres[c.page]
            // Une page qui porte le nom demandé n'a pas à le répéter dans chaque phrase.
            var n = c.mots.intersect(termes).sumOf(::poids) + 1.4 * c.mots.intersect(voulus - termes).sumOf(::poids)
            n += 5.0 * titre.intersect(sujet).size / maxOf(1, titre.union(sujet).size)
            if (c.rang == 0) n += 1.0
            if (dit != null && dit.containsMatchIn(c.plat)) n += 2.5
            if (attendu != Attendu.RIEN) n += if (contient(c.phrase, attendu)) 2.5 else -2.0
            if (superlatif != null && superlatif in c.plat) n += 2.5
            if (attendu == Attendu.GESTES) n += minOf(3, GESTES.findAll(c.phrase).count())
            if ((attendu == Attendu.NOMBRE || attendu == Attendu.PRIX) && ANCIENNE.containsMatchIn(c.plat)) n -= 1.5
            if (c.phrase.length < 25 || c.phrase.endsWith("?") || c.phrase.endsWith(":")) n -= 2.0
            c.note = n
        }
        return pages.mapIndexedNotNull { i, page ->
            val siennes = toutes.filter { it.page == i }
            val m = siennes.maxByOrNull { it.note } ?: return@mapIndexedNotNull null
            if (termes.isNotEmpty() && siennes.none { c -> c.mots.any { it in termes || it in voulus } } && racines(page.titre).none { it in termes }) return@mapIndexedNotNull null
            var note = m.note - 0.7 * i
            if (recente && page.date != null && page.date < aujourdhui.minusDays(500)) note -= 4.0
            if (ANGLAIS.findAll(m.phrase).count() >= 3) note -= 4.0
            note to Extrait(page.titre, page.site, page.adresse, autour(page.paragraphes, m.rang, budget), page.date, m.phrase)
        }.sortedByDescending { it.first }.map { it.second }
    }

    /** Le début d'une page, coupé à la fin d'une phrase. */
    fun debut(page: Lue, budget: Int): Extrait? =
        page.paragraphes.firstOrNull { it.isNotEmpty() }?.let { Extrait(page.titre, page.site, page.adresse, autour(listOf(it), 0, budget), page.date) }

    /** La phrase [k] de la page et ses voisines, tant que ça tient : ce qui suit précise, ce qui précède présente. */
    private fun autour(paragraphes: List<List<String>>, k: Int, budget: Int): String {
        val phrases = paragraphes.flatten()
        val finDePar = paragraphes.runningFold(0) { n, p -> n + p.size }.drop(1).toSet()
        var de = k; var a = k; var pris = phrases[k].length
        while (true) {
            val apres = phrases.getOrNull(a + 1)?.length; val avant = phrases.getOrNull(de - 1)?.length
            if (apres != null && pris + apres <= budget) { a++; pris += apres }
            else if (avant != null && pris + avant <= budget) { de--; pris += avant }
            else break
        }
        val s = StringBuilder()
        for (n in de..a) { if (n > de) s.append(if (n in finDePar) "\n" else " "); s.append(phrases[n]) }
        return if (s.length <= budget * 1.4) s.toString() else s.take((budget * 1.4).toInt()).toString().substringBeforeLast(' ') + "…"
    }

    // -- Du texte brut aux phrases ------------------------------------------------------------------------------------

    private val LIEN = Regex("!?\\[([^\\]\\[]*)\\]\\(<?[^)\\s]*>?(?: \"[^\"]*\")?\\)")
    private val NOTE = Regex("\\[(?:\\d+|[a-z]|note \\d+)\\]")
    private val MARQUES = Regex("\\*{1,3}|_{2,}|`+|<[^>]{1,60}>|\\\\(?=[*_\\[\\]#])")

    /** « [tuʁɛfɛl] » : la prononciation, illisible pour la plupart et imprononçable pour la voix. */
    private val PHONETIQUE = Regex("\\s*(?:\\((?:prononcé )?)?\\[[^\\]]*[\\u0250-\\u02AF\\u02C8][^\\]]*\\]\\)?")

    private val BLANCS = Regex("[\\s\\u00a0\\u202f\\u2006]+")
    /** Les espaces qu'un lien retiré laisse : « d' Europe », « ( en italien », « le Tour , ». */
    private val ECART = Regex("(?<=(?:^|[^\\p{L}])[dlnsjmtcDLNSJMTC]['’]) (?=[\\p{L}\\d])|(?<=\\() | (?=\\)|[,.](?:\\s|$))")
    private val SEPARATION = Regex("^[|:\\s-]+$")
    private val PUCE = Regex("^(?:#{1,6}|[-*+•]|>|\\d+[.)])\\s+")

    private fun nu(s: String) = MARQUES.replace(NOTE.replace(LIEN.replace(PHONETIQUE.replace(s, ""), "$1"), ""), "").replace(BLANCS, " ").replace(ECART, "").trim()

    /** Un extrait de page web, écrit en Markdown. Une ligne de tableau devient « 20 g : 2026 1,52 € ; 2027 1,67 € ». */
    fun depuisMarkdown(texte: String): List<List<String>> {
        val sorties = mutableListOf<List<String>>()
        var tetes: List<String>? = null
        val lignes = texte.lines()
        for ((i, l) in lignes.withIndex()) {
            val ligne = l.trim()
            if (ligne.isEmpty()) continue
            if (ligne.startsWith("|") || ligne.count { it == '|' } >= 2) {
                if (SEPARATION.matches(ligne)) continue
                val cases = ligne.trim('|').split('|').map(::nu)
                if (lignes.getOrNull(i + 1)?.trim()?.let { SEPARATION.matches(it) && '-' in it } == true) { tetes = cases; continue }
                val t = tetes?.takeIf { it.size == cases.size }
                val valeurs = cases.drop(1).mapIndexedNotNull { j, c -> c.takeIf { it.isNotEmpty() }?.let { listOfNotNull(t?.get(j + 1)?.ifEmpty { null }, it).joinToString(" : ") } }
                if (cases[0].isNotEmpty() && valeurs.isNotEmpty()) sorties += listOf("${cases[0]} — ${valeurs.joinToString(" ; ")}")
                continue
            }
            tetes = null
            val propre = nu(PUCE.replace(ligne, ""))
            if (propre.length > 2) sorties += phrases(propre)
        }
        return sorties
    }

    /** Le texte d'un article de Wikipédia, sans ses titres de section ni ses dernières listes. */
    fun depuisWikipedia(texte: String): List<List<String>> =
        texte.substringBefore("\n== Notes et références").substringBefore("\n== Voir aussi").lines()
            .map { it.trim() }.filter { it.length > 2 && !it.startsWith("==") }.map { phrases(nu(it)) }
}
