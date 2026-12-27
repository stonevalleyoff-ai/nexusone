package fr.rbb.nexuspoche.savoir

import fr.rbb.nexuspoche.memoire.Mots

enum class Ou(val nom: String) { WIKIPEDIA("Wikipédia"), INTERNET("Internet") }

/** Ce qu'il faut chercher, et où. [explicite] : la personne l'a demandé, ce n'est pas l'appli qui l'a deviné. */
data class Demande(val ou: Ou, val quoi: String, val explicite: Boolean)

/** Reconnaît une question à laquelle une page peut répondre. Les mêmes règles que `nexus/encyclopedie.py` sur PC. */
object Demandes {
    private fun mots(liste: String) = liste.split(' ', '\n').filter { it.isNotEmpty() }.toSet()

    private val VIDES = mots("""
        a ai ait alors apres as au aussi autre aux avait avant avec avoir bien c ca ce cela celle celui ces cet cette chez combien
        comme comment d dans de depuis des deux dis dit donc donne du elle elles en encore entre es est et etaient etait ete etre eu explique
        expliquer faire fait faut il ils j je jusqu l la le les leur leurs lui m ma mais me mes moi mon n ne ni nom nomme non nos notre nous on ont ou
        par parle parler pas peu peut peux plus pour pourquoi pouvez qu quand que quel quelle quelles quels qui quoi raconte s sa sais sait sans se
        selon sera ses si son sont sous sur t ta te tes toi ton toujours tout toute tous tres tu un une veut vers vos votre vous y
        wikipedia encyclopedie cherche recherche regarde trouve ouvre consulte appelle appelait appellent stp plait merci nexus bonjour salut
        situe trouvent situee signifie definition definis savoir connais resume fut etes suis tant temps faisait quoi font dire""")

    /** Ce qu'on veut savoir d'un sujet : utile pour choisir la phrase, pas pour trouver la page. */
    private val ASPECTS = mots("""
        hauteur altitude longueur largeur superficie surface population habitants habitant capitale date annee age auteur inventeur invente inventa
        invention decouvert decouvreur decouverte ecrit realise realisateur peint peintre construit construite construction fonde fondateur fondation
        mort morte ne nee naissance meurt mourut mesure pese poids masse taille prix cout coute role origine vitesse temperature chef lieu prefecture bout bouillir
        fond fondre fusion ebullition distance profondeur duree dure nombre monnaie langue langues president pays ville region departement symbole formule haut haute
        long longue grand grande gros grosse vieux vieille siecle epoque debut fin commence termine fini sert servir fonctionne fonctionnement marche difference
        cause causes consequences histoire signe metier profession nationalite tarif tarifs montant numero""")

    /** Les mots par lesquels une page y répond. */
    private val REPOND = mapOf(
        "haut" to "hauteur altitude culmine metres mesure", "hauteur" to "hauteur altitude culmine metres mesure haut", "altitude" to "altitude hauteur culmine metres",
        "haute" to "hauteur altitude culmine metres mesure", "mesure" to "hauteur longueur taille metres mesure", "taille" to "taille hauteur longueur mesure metres",
        "habitants" to "population habitants peuplee", "population" to "population habitants", "invente" to "inventeur invention inventee invente brevet cree",
        "inventa" to "inventeur invention inventee invente", "inventeur" to "inventeur invente invention inventee brevet", "decouvert" to "decouverte decouvreur decouvre isole decouvert redecouvert redecouverte",
        "ecrit" to "auteur ecrivain roman publie ecrit", "auteur" to "auteur ecrivain ecrit roman", "peint" to "peintre artiste peint realise tableau", "mort" to "mort meurt deces decede morte",
        "morte" to "mort meurt deces decede morte", "meurt" to "mort meurt deces decede", "ne" to "naissance ne", "nee" to "naissance nee", "long" to "longueur kilometres long", "longue" to "longueur kilometres long",
        "longueur" to "longueur kilometres long", "construit" to "construction construit construite acheve", "construite" to "construction construit construite acheve", "fonde" to "fondation fondee fonde fondateur creation cree",
        "realise" to "realisateur realise", "pese" to "masse poids kilogrammes tonnes pese", "poids" to "masse poids kilogrammes tonnes", "grand" to "superficie taille grand", "grande" to "superficie taille grande",
        "superficie" to "superficie etend carres", "commence" to "debut date commence", "debut" to "date debut commence", "fini" to "fin date termine", "fin" to "fin termine", "termine" to "fin date termine",
        "monnaie" to "monnaie devise", "langue" to "langue langues parle officielle", "chef" to "prefecture chef lieu", "prefecture" to "prefecture chef lieu", "bout" to "ebullition", "bouillir" to "ebullition", "fond" to "fusion", "fondre" to "fusion",
        "sert" to "sert utilise permet utilisation", "servir" to "sert utilise permet", "dure" to "dure duree", "duree" to "dure duree", "prix" to "prix coute euros tarif", "coute" to "prix coute euros tarif",
        "cout" to "prix coute euros tarif", "tarif" to "prix euros tarif tarifs", "capitale" to "capitale", "president" to "president elu", "metier" to "metier est", "origine" to "origine vient")

    private val FAIT = Regex("^(?:et |alors |dis moi |sais tu |tu sais |est ce que tu sais |nexus |peux tu me dire |tu peux me dire |au fait |bonjour |salut )*(?:" +
        "c est quoi |qu est ce (?:que |qu )|qui (?:est|etait|a|sont|etaient|fut) |que veut dire |que signifie |quelle? (?:est|etait|fut|sont) |" +
        "quels? (?:est|etait|fut|sont) |(?:en|a) quel(?:le)? [a-z]+ |de quel(?:le)? [a-z]+ |dans quel(?:le)? [a-z]+ |quel(?:le)?s? [a-z]+ |quand |ou (?:est|se|sont) |combien |" +
        "a quoi (?:sert|servent) |de quoi |d ou vient |pourquoi (?:le |la |les |l |un |une )|comment (?:fonctionne|marche|se forme|s appelle|est ne)|" +
        "parle moi d|explique moi (?:ce qu est |l |la |le |les )|(?:definition|histoire|capitale|population|superficie|hauteur|altitude) d)")

    /** La question porte sur la personne, sur NEXUS ou sur la maison. */
    private val SOI = Regex("\\b(?:mon|ma|mes|moi meme|j ai|j|je|me|m|nous|nos|notre|mienne?s?|ton|ta|tes|t|es tu|as tu|tu|toi|vous|votre|vos|ce telephone|" +
        "ici|chez nous|heure est il|temps (?:fait|fera)|jour (?:sommes|est on)|date (?:est on|sommes)|mails?|factures?|agenda|rappels?|fichiers?|" +
        "salon|cuisine|chambre|garage|faut il|dois|devrais|on (?:a|avait|s est) (?:parle|dit|discute|vu|fait)|recettes?|meilleure?s?)\\b")
    /** Une adresse, un numéro, une tâche à faire : jamais envoyés sans qu'on le demande. */
    private val PRIVE = Regex("@|\\d(?:[ .-]?\\d){6,}|t[âÂ]ches?", RegexOption.IGNORE_CASE)
    private val POLITESSE = Regex("\\b(?:dis moi|peux tu me dire|tu peux me dire|sais tu|tu sais|est ce que tu sais|parle moi|explique moi|s il te plait|s il vous plait)\\b")

    /** Ce qui change avec le temps : une encyclopédie y répond mal. */
    private val ACTUEL = Regex("\\b(?:prix|tarifs?|coute(?:nt)?|cout|horaires?|ouvert(?:e|es|s)?|ferme(?:e|es|s)?|resultats?|scores?|actualites?|news|actuel(?:le)?s?|actuellement|derniere?s? (?:version|modele|nouvelles?|sortie)|" +
        "202[4-9]|203\\d|aujourd hui|en ce moment|maintenant|cette (?:annee|semaine)|ce (?:mois|soir|week end)|hier|demain|maire|premiere? ministre|smic|taux|inflation|bourse|vacances scolaires|jours? feries?|" +
        "elections?|date de sortie|sort(?:ira)? (?:le|la|quand)|adresse|numero de telephone|allocations?|passeport|carte grise|montant|plafond|livret|timbre|amendes?|delais?|limit(?:e|ation)s? de|permis de|numero d(?:u|e|es)?|antipoison|cuire|cuisson)\\b")
    /** « Comment purger un radiateur ? » : un mode d'emploi. Écrire ou formuler, le modèle le fait lui-même. */
    private val MODE_D_EMPLOI = Regex("^(?:et |alors |nexus )*comment (?!(?:ecrire|rediger|dire|formuler|repondre|annoncer|demander|traduire|expliquer|calculer|etre|devenir|convaincre)\\b)[a-z]+(?:er|ir|re|oir) ")
    private val NOMINALE = Regex("^(?:le |la |les )?(?:prix|numero|tarifs?|horaires?|resultats?|scores?|actualites?|montant|taux|date) (?:d|du|de|des|sur|en)\\b")
    private val METEO = Regex("\\b(?:meteo|pleu(?:t|voir|vra)|neige(?:r|ra)?|temps (?:fait|fera)|quel temps)\\b")

    private val RESEAU = "(?:(?:sur|dans|via|avec) (?:l')?(?:internet|le (?:web|net)|google|la toile)|en ligne)"
    private val VERBE = "(?:(?:re)?cherche[rz]?|regarde[rz]?|trouve[rz]?|v[ée]rifie[rz]?|renseigne-toi|va voir|consulte[rz]?|jette un (?:œil|oeil)|demande[rz]?|fai[st]es? (?:moi |-moi )?une recherche|lance[rz]? une recherche|recherche)"
    private val POLI = "(?:ok|dis|hey|nexus|s'il te pla[iî]t|stp|est-ce que|tu peux|peux-tu|pourrais-tu|tu pourrais|je veux que tu|j'aimerais que tu|alors|et|,| )*"
    private val DEMANDE = listOf(
        Regex("^$POLI$VERBE(?:[- ]moi)?\\b.*?\\b$RESEAU\\b.*$", RegexOption.IGNORE_CASE),
        Regex("^$POLI$RESEAU\\b.+$", RegexOption.IGNORE_CASE),
        Regex("^$POLI(?:fais|fait|lance)?(?:-moi)? ?(?:une )?recherche (?:internet|web|google|en ligne)\\b.+$", RegexOption.IGNORE_CASE),
        Regex("^(?:quel|qui|quand|combien|comment|pourquoi|où|est-ce|que |qu').+ (?:sur|dans) (?:internet|le web|google) ?\\??$", RegexOption.IGNORE_CASE))
    private val PAS = Regex("\\b(?:fichiers?|documents?|pdf|dossier|connexion|debit|vitesse d internet|paiement|payer|commander?|acheter en ligne|vendre en ligne)\\b")
    private val WIKI = Regex("\\b(?:(?:sur|dans|d'après|selon|que dit|avec|de|consulte[rz]?|ouvre)\\s+)?(?:l'|le |la |une? )?(?:encyclop[ée]die|wikip[ée]dia|wiki)\\b", RegexOption.IGNORE_CASE)
    private val A_COUPER = listOf(
        Regex("^$POLI(?:$VERBE(?:[- ]moi)?\\b|que dit\\b|que disent\\b)?", RegexOption.IGNORE_CASE),
        Regex("\\b$RESEAU\\b", RegexOption.IGNORE_CASE), Regex("\\b(?:internet|web|google)\\b", RegexOption.IGNORE_CASE), WIKI,
        Regex("(?:,? ?(?:s'il te pla[iî]t|stp|merci))+[ .!?]*$", RegexOption.IGNORE_CASE))
    private val LIAISON = Regex("^[\\s,:;-]*(?:(?:si|pour savoir|pour|ce que|des infos? sur|des informations sur|à propos de|sur)\\s+)?", RegexOption.IGNORE_CASE)

    /** La réponse change avec le temps. */
    fun actuel(question: String) = ACTUEL.containsMatchIn(simple(question))

    /** « Oui, vas-y », « non merci » : la réponse à une demande d'accord. null si c'est autre chose. */
    fun accord(reponse: String): Boolean? = simple(reponse).let { t ->
        if (Regex("^(?:oui|ok|okay|d accord|vas y|va y|j accepte|je suis d accord|tu peux|autorise|bien sur)(?: (?:oui|ok|d accord|vas y|va y|merci|tu peux|cherche|autorise|internet|wikipedia|bien sur|je suis))*$").matches(t)) true
        else if (Regex("^non(?: (?:merci|pas maintenant|je ne veux pas|laisse tomber|ca ira))*$").matches(t)) false else null
    }

    fun modeDEmploi(question: String) = MODE_D_EMPLOI.containsMatchIn(simple(question) + " ")

    private val AUTRE = Regex("[^a-z0-9]+")
    internal fun simple(texte: String) = AUTRE.replace(Mots.plat(texte), " ").trim()

    /**
     * Ce que cette question demande de chercher, ou null si NEXUS peut répondre sans.
     * [avant] : ce qu'on cherchait juste avant, pour comprendre « et sa superficie ? ».
     */
    fun lire(question: String, avant: String? = null): Demande? {
        val brut = question.replace('’', '\'').trim()
        if (brut.length > 300) return null
        val t = simple(brut)
        if (METEO.containsMatchIn(t)) return null
        if (WIKI.containsMatchIn(brut) && (FAIT.containsMatchIn("$t ") || Regex("^$POLI$VERBE\\b", RegexOption.IGNORE_CASE).containsMatchIn(brut) || Regex("\\b(?:que dit|d apres|selon|parle|resume)").containsMatchIn(t)))
            return couper(brut).takeIf { it.length > 1 }?.let { Demande(Ou.WIKIPEDIA, it, true) }
        if (!PAS.containsMatchIn(t) && DEMANDE.any { it.containsMatchIn(brut) }) return couper(brut).takeIf { it.length > 1 }?.let { Demande(Ou.INTERNET, it, true) }
        // « passe-t-on » ne parle pas de « toi ».
        val nu = POLITESSE.replace(t, " ").replace(Regex(" t (?=(?:on|il|elle)\\b)"), " ")
        if (SOI.containsMatchIn(nu) || PRIVE.containsMatchIn(brut)) return null
        val sujet = termes(brut).filter { it !in ASPECTS && !it.all(Char::isDigit) }
        val actuel = ACTUEL.containsMatchIn(t)
        if (sujet.isEmpty()) {
            val suite = avant != null && brut.length < 120 && Regex("\\b(?:son|sa|ses|il|elle|ils|elles|lui|y|en)\\b").containsMatchIn(t) && termes(brut).isNotEmpty()
            return if (suite) Demande(if (actuel) Ou.INTERNET else Ou.WIKIPEDIA, "$avant, ${brut.replaceFirstChar { it.lowercase() }}", false) else null
        }
        if (FAIT.containsMatchIn("$t ") || (NOMINALE.containsMatchIn(t) && t.split(' ').size <= 12)) return Demande(if (actuel) Ou.INTERNET else Ou.WIKIPEDIA, brut, false)
        return if (modeDEmploi(brut)) Demande(Ou.INTERNET, brut, false) else null
    }

    /** « Cherche sur Internet le prix du timbre » → « le prix du timbre ». */
    private fun couper(brut: String): String {
        var s = brut
        for (r in A_COUPER) s = r.replace(s, " ")
        return LIAISON.replace(s.replace(Regex("\\s+"), " ").trim(), "").trim().trimEnd('.', '!', ',', ' ')
    }

    /** Les mots pleins, sans accents. */
    internal fun termes(texte: String) = simple(texte).split(' ').filter { it !in VIDES && (it.length > 1 || it.toIntOrNull() != null) }

    /** Le sujet, avec ses accents : « En quelle année est mort Victor Hugo ? » → « Victor Hugo ». */
    fun sujet(question: String): String {
        val tous = question.replace('’', '\'').split(Regex("[^\\p{L}\\p{N}'-]+")).map { it.substringAfterLast('\'').trim('-') }.filter { it.isNotEmpty() }
        val superlatif = superlatif(question) != null
        val gardes = tous.filter { m -> val p = simple(m); p !in VIDES && (superlatif || p !in ASPECTS) && (p.length > 1 || p.toIntOrNull() != null) }
        return gardes.joinToString(" ").ifEmpty { question }
    }

    /** « le plus long » : ce qu'une phrase doit dire pour y répondre. */
    internal fun superlatif(question: String): String? = SUPERLATIF.find(simple(question))?.groupValues?.get(1)
    private val SUPERLATIF = Regex("\\b(?:le|la|les) ((?:plus|moins) [a-z]+)\\b")

    internal fun aspects(question: String) = termes(question).filter { it in ASPECTS }.toSet()
    internal fun reponses(aspects: Set<String>) = aspects.flatMap { a -> (REPOND[a] ?: a).split(' ') + a }.toSet()
}
