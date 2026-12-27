package fr.rbb.nexuspoche.memoire

import fr.rbb.nexuspoche.moteur.Echange
import fr.rbb.nexuspoche.savoir.Extrait
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.ln

/** Un fait que la personne a dit d'elle, avec ses mots. */
data class Souvenir(val id: Long, val texte: String, val le: Long)

/** Une question et sa réponse, telles qu'affichées. [parCode] : une réponse de la mémoire elle-même, qu'on ne citera pas à son tour. */
data class Tour(val question: String, val reponse: String, val le: Long, val parCode: Boolean = false, val pages: List<Extrait> = emptyList()) {
    internal fun json(): JSONObject = JSONObject().put("q", question).put("r", reponse).put("le", le).apply {
        if (parCode) put("code", true)
        if (pages.isNotEmpty()) put("pages", JSONArray(pages.map { JSONObject().put("titre", it.titre).put("site", it.site).put("adresse", it.adresse).put("texte", it.texte).put("cle", it.cle).putOpt("date", it.date?.toString()) }))
    }

    companion object {
        internal fun lire(o: JSONObject) = Tour(o.getString("q"), o.getString("r"), o.getLong("le"), o.optBoolean("code"), o.optJSONArray("pages")?.let { a ->
            List(a.length()) { a.getJSONObject(it) }.map { Extrait(it.getString("titre"), it.getString("site"), it.getString("adresse"), it.getString("texte"), it.optString("date").ifEmpty { null }?.let(LocalDate::parse), it.optString("cle")) }
        } ?: emptyList())
    }
}

data class Discussion(val id: Long, val tours: List<Tour>) {
    val derniere get() = tours.last().le
    val titre get() = titreDe(tours.first().question)

    companion object {
        fun titreDe(question: String): String {
            val ligne = question.lineSequence().first { it.isNotBlank() }.trim()
            return if (ligne.length <= 60) ligne else ligne.take(60).substringBeforeLast(' ').trimEnd(',', ';', ':', ' ') + "…"
        }
    }
}

/**
 * Ce que NEXUS retient, dans ce téléphone seulement : les conversations mot pour mot, et ce que la personne dit d'elle.
 * Rien n'est résumé ni deviné par le modèle : ce que NEXUS rappelle a vraiment été dit. Tout se voit et s'efface.
 */
class Memoire(private val dossier: File, private val zone: ZoneId = ZoneId.systemDefault(), private val horloge: () -> Long = System::currentTimeMillis) {
    private val conversations = File(dossier, "conversations")
    private val fichierFaits = File(dossier, "souvenirs.json")
    private val temoin = File(dossier, "en-pause")

    private class Range(val tour: Tour, val discussion: Long) {
        val question = Mots.racines(tour.question)
        val reponse = Mots.racines(tour.reponse.take(800))
    }

    private val discussions = sortedMapOf<Long, Discussion>()
    private val rangs = mutableMapOf<Long, MutableList<Range>>()
    private val faits = mutableListOf<Souvenir>()
    private var ouverte = false

    /** La discussion à l'écran : le modèle l'a déjà en tête, inutile de la lui rappeler. */
    @Volatile var enCours: Long? = null

    /** En pause, rien n'est gardé ni rappelé ; ce qui l'était déjà reste. */
    var active: Boolean
        get() = !temoin.exists()
        @Synchronized set(oui) { if (oui) temoin.delete() else { dossier.mkdirs(); temoin.createNewFile() } }

    /** Lit ce qui est sur le téléphone, une seule fois. Un fichier abîmé est laissé de côté sans gêner les autres. */
    @Synchronized fun ouvrir(): Memoire {
        if (ouverte) return this
        ouverte = true
        conversations.listFiles { f -> f.extension == "json" }?.forEach { f ->
            try {
                val tours = JSONArray(f.readText()).let { a -> List(a.length()) { a.getJSONObject(it) } }
                    .map(Tour::lire)
                if (tours.isNotEmpty()) ranger(Discussion(f.nameWithoutExtension.toLong(), tours))
            } catch (_: Exception) { }
        }
        try {
            if (fichierFaits.isFile) JSONArray(fichierFaits.readText()).let { a ->
                for (i in 0 until a.length()) a.getJSONObject(i).let { faits += Souvenir(it.getLong("id"), it.getString("texte"), it.getLong("le")) }
            }
        } catch (_: Exception) { }
        return this
    }

    private fun ranger(d: Discussion) {
        discussions[d.id] = d
        val r = rangs.getOrPut(d.id) { mutableListOf() }
        d.tours.drop(r.size).forEach { r += Range(it, d.id) }
    }

    /** Un nom provisoire d'abord : une appli fermée au mauvais moment ne perd pas ce qui était déjà gardé. */
    private fun ecrire(f: File, contenu: JSONArray) {
        f.parentFile!!.mkdirs()
        val provisoire = File(f.path + ".partiel")
        provisoire.writeText(contenu.toString())
        if (!provisoire.renameTo(f)) { f.delete(); provisoire.renameTo(f) }
    }

    // -- Garder ---------------------------------------------------------------------------------------------------------

    /** Garde un échange de la discussion [id]. Faux si la mémoire est en pause ou si la question contient un secret. */
    @Synchronized fun noter(id: Long, question: String, reponse: String, parCode: Boolean = false, pages: List<Extrait> = emptyList()): Boolean {
        ouvrir()
        if (!active || question.isBlank() || Faits.secretDonne(question)) return false
        val d = Discussion(id, (discussions[id]?.tours ?: emptyList()) + Tour(question, reponse, horloge(), parCode, pages))
        ranger(d)
        ecrire(File(conversations, "$id.json"), JSONArray(d.tours.map { it.json() }))
        return true
    }

    /** Un identifiant pour une nouvelle discussion : son heure de début. */
    @Synchronized fun nouvelle(): Long = maxOf(horloge(), (discussions.keys.lastOrNull() ?: 0) + 1)

    /** Retient [texte] ; renvoie le souvenir, et celui qu'il remplace s'il dit autre chose à la même place (une nouvelle adresse). */
    @Synchronized fun retenir(texte: String, place: String? = Faits.placeDe(texte)): Pair<Souvenir, Souvenir?>? {
        ouvrir()
        val propre = Faits.propre(texte)
        if (!active || propre.length < 3 || Faits.secret(propre)) return null
        faits.firstOrNull { Mots.plat(it.texte) == Mots.plat(propre) }?.let { return it to null }
        val ancien = if (place == null) null else faits.lastOrNull { Faits.placeDe(it.texte) == place }
        val s = Souvenir(maxOf(horloge(), (faits.maxOfOrNull { it.id } ?: 0) + 1), propre, horloge())
        if (ancien != null) faits[faits.indexOf(ancien)] = s else faits += s
        ecrireFaits()
        return s to ancien
    }

    /** Les faits nouveaux d'un message ordinaire. */
    fun reperer(message: String): List<Pair<Souvenir, Souvenir?>> {
        val connus = faits().map { it.id }.toSet()
        return Faits.reperer(message).mapNotNull { retenir(it.texte, it.place) }.filter { it.first.id !in connus }
    }

    private fun ecrireFaits() = ecrire(fichierFaits, JSONArray(faits.map { JSONObject().put("id", it.id).put("texte", it.texte).put("le", it.le) }))

    // -- Voir, corriger, effacer ----------------------------------------------------------------------------------------

    @Synchronized fun faits(): List<Souvenir> { ouvrir(); return faits.toList() }
    /** De la plus récente à la plus ancienne. */
    @Synchronized fun discussions(): List<Discussion> { ouvrir(); return discussions.values.sortedByDescending { it.derniere } }
    @Synchronized fun discussion(id: Long): Discussion? { ouvrir(); return discussions[id] }

    /** Corrige un souvenir ; faux si le nouveau texte est vide ou contient un secret. */
    @Synchronized fun corriger(id: Long, texte: String): Boolean {
        val propre = Faits.propre(texte)
        val i = faits.indexOfFirst { it.id == id }
        if (i < 0 || propre.length < 3 || Faits.secret(propre)) return false
        faits[i] = faits[i].copy(texte = propre)
        ecrireFaits()
        return true
    }

    @Synchronized fun oublier(id: Long) { if (faits.removeAll { it.id == id }) ecrireFaits() }

    @Synchronized fun supprimer(discussion: Long) {
        discussions.remove(discussion)
        rangs.remove(discussion)
        File(conversations, "$discussion.json").delete()
    }

    @Synchronized fun toutOublier() {
        val pause = !active
        discussions.clear(); rangs.clear(); faits.clear()
        dossier.deleteRecursively()
        if (pause) active = false
    }

    // -- Se souvenir ----------------------------------------------------------------------------------------------------

    @Synchronized fun chercher(question: String): Trouvaille? {
        ouvrir()
        Faits.aRetenir(question)?.let { return Trouvaille.Reponse(repondreRetiens(it)) }
        if (Faits.toutOublier(question)) return Trouvaille.Reponse("Pour tout effacer, ouvre « Souvenirs » et touche « Tout oublier ».")
        Faits.aOublier(question)?.let { return Trouvaille.Reponse(repondreOublie(it)) }
        if (!active) return null
        // Un texte cité, à traduire ou à corriger ne s'adresse pas à la mémoire.
        val travail = Faits.travail(question)
        val t = Mots.plat(question.trim().replace(CITATION, " ")).let(Faits::sansTexte)
        val mots = t.split(Regex("\\s+")).size
        val courte = mots <= 16 && !travail
        if (courte && SUR_MOI.containsMatchIn(t)) return Trouvaille.Reponse(toutCeQueJeSais())
        if (courte && LISTE.containsMatchIn(t)) return Trouvaille.Reponse(listeDesSujets(t))
        val surSoi = courte && QUESTION_SUR_SOI.any { it.containsMatchIn(t) }
        if (surSoi || (courte && PEUT_ETRE_SUR_SOI.containsMatchIn(t))) repondreSurSoi(question, sinon = surSoi)?.let { return it }
        val ici = rangs[enCours].orEmpty()
        val passe = PASSE.containsMatchIn(t)
        // « Tu m'as dit de purger » parle le plus souvent de la discussion en cours, que le modèle a en tête.
        if (mots <= 40 && (passe || (RAPPEL.containsMatchIn(t) && ancien(question, ici) == null))) {
            val demande = DEMANDE.containsMatchIn(t)
            val trouve = ancien(question)
            if (trouve != null) {
                val (t0, sur) = trouve
                return if (demande) Trouvaille.Aide(notre(t0.le), echange = Echange(t0.question, abrege(t0.reponse, question, 500)))
                else Trouvaille.Reponse(if (sur) citer(t0, question).replaceFirstChar { it.uppercase() } else "Le plus proche que j'ai retrouvé : ${citer(t0, question)}")
            }
            if (!demande && ici.isEmpty() && SOUVIENS.containsMatchIn(t)) return Trouvaille.Reponse("Je n'ai rien retrouvé là-dessus dans nos conversations.")
        }
        if (surSoi) return Trouvaille.Reponse("Tu ne me l'as pas encore dit. Dis-le-moi et je m'en souviendrai.")
        return utiles(t).takeIf { it.isNotEmpty() }?.let { l ->
            val dits = l.joinToString(" ") { "${it.texte}." }
            Trouvaille.Aide("Ce que tu m'as dit : ${l.joinToString(" ; ") { it.texte }}", rappel = "Tiens compte de ce que je t'ai dit : « $dits »",
                prudence = if (l.any { ALLERGIE.containsMatchIn(Mots.plat(it.texte)) }) "Vérifie toi-même les ingrédients : je peux me tromper sur une allergie." else null)
        }
    }

    private fun repondreRetiens(texte: String): String {
        if (Faits.secret(texte)) return "Je ne retiens ni mot de passe, ni code, ni numéro de carte ou de compte. Garde-les ailleurs."
        val (s, ancien) = retenir(texte) ?: return if (active) "Il n'y a rien à retenir là-dedans." else "Ma mémoire est en pause : je n'ai rien retenu. Tu peux la remettre en marche dans « Souvenirs »."
        return "C'est retenu : « ${s.texte} »." + if (ancien != null) " Ça remplace : « ${ancien.texte} »." else ""
    }

    private fun repondreOublie(texte: String): String {
        val r = Faits.racines(texte)
        val vises = faits.filter { f -> Mots.plat(f.texte) == Mots.plat(texte) || (r.isNotEmpty() && Faits.racines(f.texte).containsAll(r)) }
        if (vises.size != 1) return if (vises.isEmpty()) "Je n'ai pas trouvé ce souvenir. Ouvre « Souvenirs » pour voir ce que j'ai retenu."
            else "Plusieurs souvenirs correspondent. Ouvre « Souvenirs » pour choisir celui à effacer."
        oublier(vises[0].id)
        return "C'est oublié : « ${vises[0].texte} ». La conversation où tu l'as dit reste dans « Souvenirs », où tu peux aussi l'effacer."
    }

    private fun toutCeQueJeSais(): String {
        if (faits.isEmpty()) return "Pour l'instant, je n'ai rien retenu sur toi. Parle-moi de toi, ou dis « retiens que… »."
        val derniers = faits.takeLast(8)
        return "Voici ce que tu m'as dit :\n" + derniers.joinToString("\n") { "- ${it.texte}." } +
            if (faits.size > derniers.size) "\nLe reste est dans « Souvenirs »." else ""
    }

    private fun listeDesSujets(t: String): String {
        val autres = discussions().filter { it.id != enCours }
        if (autres.isEmpty()) return "Je n'ai pas encore d'autre conversation en mémoire."
        val jour = jourDemande(t)
        val choisies = if (jour == null) autres.take(1) else autres.filter { d -> d.tours.any { date(it.le) == jour } }
        if (choisies.isEmpty()) return "Je n'ai gardé aucune conversation de ce jour-là. La dernière, ${quand(autres[0].derniere)}, commençait par : « ${autres[0].titre} »"
        val tours = choisies.asReversed().flatMap { d -> d.tours.filter { !it.parCode && (jour == null || date(it.le) == jour) } }
        if (tours.isEmpty()) return "Nous avons seulement parlé de mes souvenirs."
        val sujets = tours.map { Discussion.titreDe(it.question) }.distinct()
        return "${quand(tours.last().le).replaceFirstChar { it.uppercase() }}, tu m'as demandé :\n" + sujets.takeLast(6).joinToString("\n") { "- « $it »" }
    }

    /**
     * Une question qui attend un fait sur la personne : on le cite. Le modèle, lui, parlerait de lui-même ou inventerait.
     * [sinon] : citer aussi un fait qui ne répond qu'à moitié.
     */
    private fun repondreSurSoi(question: String, sinon: Boolean): Trouvaille? {
        val contenu = Mots.racines(question) - MOTS_DU_SOUVENIR
        val possede = Faits.possede(question)
        fun couvre(mot: String, fait: Set<String>) = fait.any { Mots.proches(mot, it) }
        val possibles = faits.map { f ->
            val r = Faits.racines(f.texte)
            val sujets = if (Faits.parleDeMoi(f.texte)) emptySet() else Faits.possede(f.texte)
            val memeSujet = if (possede.isEmpty()) sujets.isEmpty() else possede.all { couvre(it, r) } && (sujets.isEmpty() || sujets.any { s -> possede.any { Mots.proches(it, s) } })
            // À couverture égale, le même mot l'emporte sur un mot du même thème.
            Triple(f, contenu.count { couvre(it, r) } * 100 + contenu.count { it in r }, memeSujet)
        }.filter { it.third && it.second >= 100 }
        val mieux = possibles.maxOfOrNull { it.second } ?: return null
        val complet = mieux / 100 == contenu.size
        if (!complet && !sinon) return null
        val cites = possibles.filter { it.second == mieux }.map { it.first.texte }.takeLast(3).joinToString(" ") { "« $it »." }
        return Trouvaille.Reponse(if (complet) "Tu m'as dit : $cites" else "Je n'en sais pas plus que ça : $cites")
    }

    /** Les faits à rappeler au modèle : seulement si la question parle de la personne, ou s'ils comptent toujours (une allergie). */
    private fun utiles(question: String): List<Souvenir> {
        val r = Mots.racines(question)
        val deMoi = MOI.containsMatchIn(Mots.plat(question))
        val possede = Faits.possede(question)
        val dite = Mots.plat(question).replace(Regex("\\s+"), " ")
        return faits.filter { Mots.plat(it.texte) !in dite }.filter { f ->      // ce qui vient d'être dit n'est pas à rappeler
            val sujets = Faits.possede(f.texte)                                 // un cadeau pour mon père ne rappelle pas ma sœur
            possede.isEmpty() || sujets.isEmpty() || possede.any { p -> sujets.any { Mots.proches(p, it) } }
        }.map { f ->
            val rf = Faits.racines(f.texte)
            f to if (deMoi) r.sumOf { m -> when { m in rf -> 2; rf.any { Mots.proches(m, it) } -> 1; else -> 0 }.toInt() } else if (Mots.toujoursUtile(r, rf)) 1 else 0
        }.filter { it.second > 0 }.sortedByDescending { it.second }.take(2).map { it.first }
    }

    /** L'échange le plus proche de la question, hors de la discussion en cours, et s'il lui correspond vraiment. */
    private fun ancien(question: String, parmi: List<Range> = rangs.filterKeys { it != enCours }.values.flatten()): Pair<Tour, Boolean>? {
        val tous = parmi.filter { !it.tour.parCode }
        if (tous.isEmpty()) return null
        val mots = Mots.racines(question) - MOTS_DU_SOUVENIR
        if (mots.isEmpty()) return tous.maxBy { it.tour.le }.tour to true          // « où en était-on ? »
        // Un mot rare compte plus. Un mot jamais vu compte peu : il ne dit pas de quelle conversation il s'agit.
        fun rarete(m: String) = tous.count { m in it.question || m in it.reponse }.let { n -> ln(1.0 + tous.size.toDouble() / (1 + n)) * if (n == 0) 0.4 else 1.0 }
        val poids = mots.associateWith(::rarete)
        fun note(r: Range) = poids.entries.sumOf { (m, p) -> when { m in r.question -> p; m in r.reponse -> 0.6 * p; r.question.any { Mots.proches(m, it) } -> 0.5 * p; else -> 0.0 } }
        val (meilleur, note) = tous.map { it to note(it) }.maxWith(compareBy({ it.second }, { it.first.tour.le }))
        if (note < 0.4 * poids.values.sum()) return null
        val vus = mots.count { m -> m in meilleur.question || m in meilleur.reponse || meilleur.question.any { Mots.proches(m, it) } }
        return meilleur.tour to (vus >= 0.6 * mots.size)
    }

    private fun citer(t: Tour, question: String) =
        "${quand(t.le)}, tu m'as demandé : « ${Discussion.titreDe(t.question)} » Je t'ai répondu : « ${abrege(t.reponse, question, 320)} »"

    /** Une longue réponse est réduite aux phrases qui se suivent autour de celle qui parle le plus de la question. */
    private fun abrege(reponse: String, question: String, max: Int): String {
        if (reponse.length <= max) return reponse
        val mots = Mots.racines(question) - MOTS_DU_SOUVENIR
        val phrases = reponse.split(Regex("(?<=[.!?:;])\\s+|\\n+")).filter { it.isNotBlank() }
        var de = phrases.indices.maxBy { i -> Mots.racines(phrases[i]).count { it in mots } * 100 - i }
        var a = de
        fun texte() = phrases.subList(de, a + 1).joinToString(" ")
        while (true) {
            if (a + 1 < phrases.size && texte().length + phrases[a + 1].length < max) a++
            else if (de > 0 && texte().length + phrases[de - 1].length < max) de--
            else break
        }
        return (if (de > 0) "… " else "") + texte().take(max) + if (a < phrases.size - 1 || texte().length > max) " …" else ""
    }

    // -- Les dates ------------------------------------------------------------------------------------------------------

    private fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /** « aujourd'hui », « hier », « lundi », « le 24 décembre ». */
    fun quand(ms: Long): String {
        val jour = date(ms)
        val aujourdhui = date(horloge())
        return when (ChronoUnit.DAYS.between(jour, aujourdhui)) {
            0L -> "aujourd'hui"
            1L -> "hier"
            in 2L..6L -> jour.format(JOUR)
            else -> "le " + (if (jour.dayOfMonth == 1) "1er " + jour.format(MOIS) else "${jour.dayOfMonth} ${jour.format(MOIS)}") + if (jour.year != aujourdhui.year) " ${jour.year}" else ""
        }
    }

    private fun notre(ms: Long) = "Notre conversation " + quand(ms).let {
        when { it.startsWith("le ") -> "du ${it.drop(3)}"; it == "hier" || it == "aujourd'hui" -> "d'$it"; else -> "de $it" }
    }

    private fun jourDemande(t: String): LocalDate? {
        val aujourdhui = date(horloge())
        return when {
            "avant-hier" in t -> aujourdhui.minusDays(2)
            Regex("\\bhier\\b").containsMatchIn(t) -> aujourdhui.minusDays(1)
            Regex("\\b(aujourd'hui|ce matin|tout a l'heure)\\b").containsMatchIn(t) -> aujourdhui
            else -> (1L..7L).map { aujourdhui.minusDays(it) }.firstOrNull { Regex("\\b${it.format(JOUR)}\\b").containsMatchIn(t) }
        }
    }

    private companion object {
        val JOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE", Locale.FRANCE)
        val MOIS: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.FRANCE)

        // Sur le texte de Mots.plat.
        val CITATION = Regex("«[^»]*»|\"[^\"]*\"|“[^”]*”")
        val ALLERGIE = Regex("allergi|intoleran|coeliaque|sans gluten")
        val MOI = Regex("\\b(?:je|mon|ma|mes|notre|nos)\\b|\\b[jm]'|\\b(?:pour|chez|avec|sur|a|comme) moi\\b")
        val SUR_MOI = Regex("\\b(?:tu sais quoi|que sais[- ]tu|qu'est[- ]ce que tu (?:sais|as retenu)|tu (?:as retenu|te souviens de|connais) quoi) (?:sur|de|a propos de) moi\\b|\\btu te souviens de moi\\b|\\bqu'est[- ]ce que tu as retenu\\b|\\btu me connais\\b")
        val LISTE = Regex("\\b(?:de quoi|de quels sujets) (?:est-ce qu(?:'|e ))?(?:(?:on|nous) (?:a|avait|avons|avions)|avons-nous|avions-nous|a-t-on|avait-on) (?:deja )?(?:parle|discute)|\\bde quoi on (?:parlait|discutait)|\\b(?:on|nous) (?:a|avait|avons|avions) (?:parle|discute) de quoi\\b|\\bqu'est[- ]ce que je t'(?:ai|avais) (?:demande|dit) (?:hier|avant-hier|la derniere fois|lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche|ce matin|aujourd'hui)\\b")
        private const val DIT = "(?:deja )?(?:dit|parle|propose|conseille|donne|explique|repondu|ecrit|raconte|demande|discute|vu)\\b"
        /** Parle clairement d'un autre jour. */
        val PASSE = Regex("\\bla derniere fois\\b|\\bl'autre (?:jour|fois)\\b|\\btu te (?:souviens|rappelles)\\b|\\bte (?:souviens|rappelles)-tu\\b|\\b(?:on avait|nous avions|tu m'avais|je t'avais) $DIT|" +
            "\\b(?:tu m'as|on a|je t'ai) $DIT.*\\bhier\\b|\\bhier\\b.*\\b(?:tu m'as|on a|je t'ai) $DIT|\\bnotre (?:derniere|ancienne) (?:conversation|discussion)\\b")
        val RAPPEL = Regex("\\b(?:on a|nous avons|tu m'as|je t'ai) $DIT|\\bnotre (?:conversation|discussion)\\b|\\bon en etait\\b|\\ben etait[- ]on\\b|" +
            // « Rappelle-moi la recette » cherche dans le passé ; « rappelle-moi d'acheter du pain » demande une alarme.
            "\\b(?:(?:rappelle|redonne|redis|renvoie|remontre|retrouve)(?:[- ]moi)?|me (?:rappeler|redonner|redire|renvoyer|retrouver|rafraichir)) (?:l[ae]s? |l'|ce qu|notre |nos |t(?:on|a|es) )")
        val SOUVIENS = Regex("^(?:est[- ]ce que )?tu te (?:souviens|rappelles)|^te (?:souviens|rappelles)-tu|\\btu m'(?:as|avais) (?:deja )?(?:dit|propose|conseille|donne|explique|repondu)\\b|\\bon en etait\\b|\\ben etait[- ]on\\b")
        /** On demande un travail à partir de l'ancien échange : c'est au modèle de le faire. */
        val DEMANDE = Regex("\\b(?:reprends?|reprendre|ajoute|rajoute|modifie|change|remplace|continue|continuons|ecris|reecris|refais|corrige|complete|traduis|resume|raccourcis|developpe|ameliore|compare|adapte|lequel|laquelle|lesquels)\\b")
        val MOTS_DU_SOUVENIR = Mots.racines("retrouve redonne renvoie renvoyer redonner rafraîchir info détails dernière fois souviens rappelles parlé parlait discuté conversation discussion conseillé répondu raconté était ancienne juste exactement sujet propos reprends reprendre ajoute rajoute " +
            "modifie change remplace continue refais complète améliore compare adapte lequel laquelle")
        private const val CHOSE = "(?:prenom|nom|surnom|age|adresse|metier|travail|boulot|profession|anniversaire|date (?:de naissance|de l'anniversaire)|marque|modele|couleur|numero(?: de telephone)?|quartier|taille|pointure|ville|allergies?|regime|groupe sanguin|plat prefere|film prefere)"
        private const val QUEL = "\\b(?:quel(?:le)?s? (?:est|sont|etait)|c'est quoi|c'est quand|quand (?:est|tombe)|tu connais|(?:rappelle|redis|dis|donne|redonne)[- ]moi) (?:deja )?"
        val PEUT_ETRE_SUR_SOI = Regex(QUEL + "(?:mon|ma|mes) ")
        val QUESTION_SUR_SOI = listOf(
            QUEL + "(?:(?:mon|ma|mes) $CHOSE|(?:le |la |les |l')?$CHOSE (?:de |d')?(?:mon|ma|mes))\\b",
            "\\bcomment (?:est[- ]ce que )?(?:s'appell(?:e|ent)|se nomm(?:e|ent)) (?:deja )?(?:mon|ma|mes) ", "\\b(?:mon|ma|mes) .{2,40} s'appell(?:e|ent) comment\\b",
            "\\bcomment je m'appelle\\b|\\bje m'appelle comment\\b|\\bqui suis[- ]je\\b|\\bqui je suis\\b",
            "\\bquel age (?:j'ai|ai[- ]je|a (?:mon|ma)|ont mes)\\b|\\bj'ai quel age\\b|\\b(?:mon|ma) .{2,30} a quel age\\b",
            "\\bquel(?:le)?s? (?:voiture|moto|vehicule|animal|animaux|chien|chat|metier|travail)s? (?:est[- ]ce que )?(?:j'ai|ai[- ]je|je (?:fais|conduis))\\b|\\bj'ai quel(?:le)?s? (?:voiture|animal|chien|chat)",
            "\\b(?:ou|dans quelle ville) (?:est[- ]ce que )?(?:j'habite|je (?:vis|travaille|bosse)|(?:habite|vit|travaille) (?:mon|ma))\\b|\\b(?:j'habite|je (?:vis|travaille|bosse)) ou\\b",
            "\\bje fais quoi (?:comme|dans la vie)\\b|\\bqu'est[- ]ce que je fais (?:comme|dans la vie)\\b",
            "\\bje suis allergique a quoi\\b|\\ba quoi (?:est[- ]ce que )?(?:je suis|suis[- ]je) allergique\\b",
            "\\btu te (?:souviens|rappelles) (?:de )?(?:mon|ma|mes) ", "\\btu (?:te souviens|te rappelles|sais) (?:comment je|comment s'|ou j'|ou je|quel age)",
        ).map(::Regex)
    }
}
