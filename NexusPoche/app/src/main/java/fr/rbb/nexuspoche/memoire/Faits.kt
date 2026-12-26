package fr.rbb.nexuspoche.memoire

/**
 * Repère ce que la personne dit d'elle. Les mêmes règles que NEXUS sur PC (nexus/souvenirs.py) : un souvenir ne vient que
 * de ses propres messages, et aucun secret n'est retenu.
 */
object Faits {
    const val MAX = 200

    /** Volontairement étroit : « oublie de me répondre en anglais » reste une question pour le modèle. */
    private val RETIENS = Regex("^\\s*(?:nexus\\s*[,:]?\\s*)?(?:retiens|souviens[- ]toi|rappelle[- ]toi|n['’]oublie pas|note|m[ée]morise)\\s+(?:bien\\s+)?(?:que\\b|qu['’])\\s*(.+)$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val OUBLIE = Regex("^\\s*(?:nexus\\s*[,:]?\\s*)?(?:oublie|efface|supprime)\\s+(?:(?:que\\b|qu['’])|(?:le souvenir|ce que je t['’]ai dit)\\s*(?:que\\b|qu['’]|sur\\b|à propos de\\b|au sujet de\\b|:))\\s*(.+)$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val OUBLIE_TOUT = Regex("^(nexus\\W*)?(oublie|efface|supprime)[- ](moi|tout( ce (que tu sais|qu'on|que je t).*| sur moi| de moi)?)\\W*$")

    fun aRetenir(message: String) = RETIENS.find(message.trim())?.groupValues?.get(1)?.let(::propre)
    fun aOublier(message: String) = OUBLIE.find(message.trim())?.groupValues?.get(1)?.let(::propre)
    fun toutOublier(message: String) = OUBLIE_TOUT.matches(Mots.plat(message.trim()))

    private const val CODE = "\\bcodes?\\b(?! (?:postal|postaux|de la route|promo|source|couleur|civil|penal|du travail|vestimentaire))"
    private const val CARTE_IBAN = "\\b(?:\\d[ .-]*){13,19}\\b|\\b[a-z]{2}\\d{2}(?: ?[a-z0-9]{4}){3,}\\b|\\biban\\b"
    private val SECRET = Regex("mots? de passe|\\bmdp\\b|password|passcode|passphrase|$CODE|digicodes?|\\bpin\\b|cryptogramme|identifiants?|\\blogin\\b|" +
        "\\bcles? (?:wi-?fi|privee|secrete|api|d'activation|de chiffrement|de recuperation)|" + CARTE_IBAN)
    /** Un secret donné en toutes lettres, et pas seulement évoqué : « code » dans « le code de la route » n'en est pas un. */
    private val SECRET_DONNE = Regex("(?:mots? de passe|\\bmdp\\b|password|$CODE|digicode|\\bpin\\b|cryptogramme|identifiant|\\blogin\\b|\\bcle (?:wi-?fi|api|de recuperation))" +
        "[^.?!\\n]{0,40}?(?:\\best\\b|\\bc'est\\b|[:=]|\\b\\d{3,}\\b)|" + CARTE_IBAN)

    fun secret(texte: String) = SECRET.containsMatchIn(Mots.plat(texte))
    fun secretDonne(texte: String) = SECRET_DONNE.containsMatchIn(Mots.plat(texte))

    fun propre(texte: String): String {
        val t = texte.replace(Regex("\\s+"), " ").trim().trim('«', '»', '"', '\'', ' ').trim()
        val fini = t.trimEnd('.', '!', ';', ',', ' ')
        return fini.take(MAX).replaceFirstChar { it.uppercase() }
    }

    // Tout ce qui suit s'applique au texte de Mots.plat : minuscules, sans accents.
    private const val PROCHE = "(?:fils|filles?|enfants?|femme|mari|epoux|epouse|conjointe?|compagne|compagnon|copain|copine|mere|maman|pere|papa|parents|freres?|soeurs?|" +
        "belle-mere|beau-pere|grand-mere|grand-pere|mamie|papi|niece|neveu|tante|oncle|cousine?|voisine?|patronne?|chef|collegue|ami|amie|" +
        "chats?|chatte|chatons?|chiens?|chienne|chiot|lapins?|poissons?|perroquet|hamster|tortue|cheval|animal)"
    private const val METIERS = "[a-z]+icien(?:ne)?|infirmiere?|medecin|dentiste|pharmacien(?:ne)?|kine|sage-femme|aide-soignante?|ambulancier|pompier|policiere?|gendarme|militaire|" +
        "professeure?|prof|instit|enseignante?|educat(?:eur|rice)|etudiante?|lyceen(?:ne)?|apprentie?|alternante?|retraitee?|chomeu(?:r|se)|artisan|plombiere?|chauffagiste|macon|peintre|menuisiere?|" +
        "charpentier|couvreur|carreleur|soudeu(?:r|se)|ascensoriste|conduct(?:eur|rice)|chauffeure?|routier|livreu(?:r|se)|facteur|factrice|cheminote?|pilote|cuisiniere?|serveu(?:r|se)|" +
        "boulangere?|patissiere?|bouchere?|coiffeu(?:r|se)|vendeu(?:r|se)|commercante?|commerciale?|caissiere?|comptable|secretaire|assistante?|avocate?|notaire|juriste|" +
        "ingenieure?|developpeu(?:r|se)|architecte|graphiste|journaliste|photographe|musicien(?:ne)?|agricult(?:eur|rice)|eleveu(?:r|se)|jardiniere?|paysagiste|fonctionnaire|ouvriere?|cadre|interimaire"
    private const val ETATS = "allergique|intolerante?|coeliaque|vegetarien(?:ne)?|vegane?|diabetique|asthmatique|epileptique|daltonien(?:ne)?|sourde?|malentendante?|aveugle|malvoyante?|enceinte|" +
        "mariee?|pacsee?|divorcee?|celibataire|veu(?:f|ve)|en couple|locataire|proprietaire|gaucher|gauchere|nee? (?:le|en|a)|papa|maman|pere|mere"

    private const val LOISIRS = "velo|sport|foot|rugby|tennis|basket|hand|judo|karate|boxe|danse|yoga|pilates|muscu|natation|course|rando|escalade|ski|cheval|equitation|moto|theatre|musique|guitare|piano|" +
        "chant|peinture|dessin|poterie|couture|tricot|jardinage|bricolage|photo|petanque|peche"

    /** Ce qui ne vaut que pour un moment n'est pas un souvenir. */
    private val PASSAGER = Regex("\\b(?:aujourd'hui|demain|hier|ce (?:soir|matin|midi|week-end|mois)|cet(?:te)? (?:apres-midi|nuit|semaine|annee|ete|hiver)|en ce moment|tout a l'heure|tout de suite|bientot|pour l'instant|" +
        "prochaine?|dans (?:une|deux|trois|\\d+) (?:heures?|minutes?|jours?|semaines?|mois))\\b")

    /** Chaque règle, et la place que prend le fait : un nouveau prénom ou une nouvelle adresse remplace l'ancien. */
    private val REGLES: List<Pair<Regex, String?>> = listOf(
        Regex("^(?:moi c'est|je m'appelle|appelle[- ]moi|mon (?:pre)?nom (?:est|c'est)) (?!comment|quoi)") to "prenom",
        Regex("^j'habite |^je (?:vis|loge) (?:a|en|au|aux|dans|chez|avec|seule?)\\b") to "habite",
        Regex("^je (?:travaille|bosse) (?:comme|chez|dans|a|au|en|de|pour|le|la|les|avec)\\b(?! moi| ca| cette?| ces)") to "travail",
        Regex("^je suis (?:une? |ancien(?:ne)? )?(?:$METIERS)\\b") to "metier",
        Regex("^je suis (?:$ETATS)\\b") to null,
        Regex("^j'ai (\\d{1,3}) ans\\b(?! d)") to "age",
        Regex("^j'ai (?:une?|deux|trois|quatre|cinq|\\d+|des|mon|ma) (?!(?:amie?|collegue|voisine?|copain|copine|cousine?) (?:qui|dont))(?:petite? |jeune |vieille |vieux |nouvelle |nouveau |grande? )?(?:$PROCHE|voiture|moto|scooter|velo|camion|camping-car|maison|appartement|" +
            "jardin|potager|piscine|jumeaux|bebe|allergie|diabete|clio|megane|twingo|captur|scenic|zoe|renault|peugeot|citroen|dacia|golf|polo|volkswagen|audi|bmw|mercedes|toyota|yaris|ford|fiat|opel|tesla|" +
            "pompe a chaleur|chaudiere|poele)\\b(?!.*\\b(?:qui (?:ne |fait|vomit|tousse|clignote|coule|fuit)|en panne|casse|malade|a (?:changer|vendre|reparer))\\b)") to null,
        Regex("^(?:mon|ma|mes) (?:autre |nouvelle |nouveau |petite? |grande? |premiere? |deuxieme )?$PROCHE(?: [a-z-]+){0,2} s'appell(?:e|ent) (?!comment)") to "NOM",
        Regex("^(?:mon|ma) $PROCHE(?: [a-z-]+){0,2} (?:a \\d{1,3} (?:ans|mois)|habite |vit |travaille |aime |adore |deteste |prefere |collectionne |joue |est (?:nee? |allergique|$METIERS))") to null,
        Regex("^(?:l'|son |mon )?anniversaire (?:de (?:mon|ma|mes) .{2,40} )?(?:est|c'est|tombe) le \\d") to "ANNIVERSAIRE",
        Regex("^(?:mon|ma|mes) (?:voiture|moto|metier|adresse|pointure|taille|groupe sanguin|medecin|dentiste|couleur preferee|plat prefere|film prefere|equipe preferee|chanteu(?:r|se) prefere) (?:est|s'appelle|c'est) " +
            "(?!en |au |chez |tombe|casse|sale|malade|abime)") to "DEBUT",
        Regex("^(?:j'aime|j'adore|je deteste|je prefere|je n'aime pas|je ne (?:mange|bois|supporte|fume)(?: pas| jamais| plus)|je suis fan) (?:beaucoup |bien |trop |pas |plus )?" +
            "(?!.*\\b(?:ta|ton|tes|ca|cela|celui|celle|celles|ceux|ce|cette|cet|ces|la (?:premiere|deuxieme|troisieme|derniere)|le (?:premier|deuxieme|dernier)|mieux|que tu|quand tu)\\b)") to null,
        Regex("^je (?:joue|fais|pratique|collectionne|parle|roule|chante|prends|vais) .*\\b(?:tous les|toutes les|chaque|en club|couramment|depuis (?:toujours|longtemps|.{1,12} ans|des annees))\\b") to null,
        Regex("^je (?:joue (?:au|a la|a l'|aux|du|de la|de l') |fais (?:du|de la|de l'|de) ?(?:$LOISIRS)|roule en (?!ce )|collectionne |parle (?:couramment )?(?:anglais|espagnol|italien|allemand|portugais|arabe|breton|russe|chinois))") to null,
        Regex("^(?:je me (?:leve|couche) (?:a |vers |tot|tard|toujours|souvent)|d'habitude,? je |tous les (?:matins|soirs|jours|lundis|mardis|mercredis|jeudis|vendredis|samedis|dimanches|week-ends)[ ,]+je )") to null,
    )

    /** Un texte à écrire, à traduire, à corriger : ce qu'il contient ne parle pas forcément de la personne. */
    fun travail(message: String) = TRAVAIL.containsMatchIn(Mots.plat(message.trim()))

    /** Un texte déjà écrit, à transformer : il suit les deux-points ou le retour à la ligne. */
    fun sansTexte(plat: String) = if (TEXTE.containsMatchIn(plat)) plat.substringBefore(':').substringBefore('\n') else plat

    private val TEXTE = Regex("^(?:nexus\\W*)?(?:(?:peux|pourrais|tu peux)[- ](?:tu |me )*)?(?:corrige|corriger|traduis|traduire|resume|resumer|reformule|reformuler|lis|analyse)\\b")
    private val TRAVAIL = Regex("^(?:nexus\\W*)?(?:(?:peux|pourrais|tu peux|est-ce que tu peux)[- ](?:tu |me )*)?(?:ecris|ecrire|redige|rediger|corrige|traduis|traduire|resume|reformule|reponds a|invente|raconte|imagine|complete|prepare|continue|analyse|lis)\\b")
    private val PHRASE = Regex("(?<=[.!?;\\n])\\s+")
    private val SUITE = Regex("(?:,)?\\s+(?:et|mais)\\s+(?=(?:je |j['’]|mon |ma |mes ))", RegexOption.IGNORE_CASE)
    private val AMORCE = Regex("^(?:(?:bonjour|salut|bonsoir|coucou|hello|nexus|alors|bon|ben|euh|oui|non|en fait|au fait|sinon|du coup|et|mais|car|tu sais|sache que|voila)[ ,!.:]+)+", RegexOption.IGNORE_CASE)

    /** Un fait à retenir, et la place qu'il prend : un fait de même place est remplacé. */
    data class Fait(val texte: String, val place: String?)

    /** Les faits durables que contient un message ordinaire. Jamais dans un texte à corriger, à traduire ou à écrire. */
    fun reperer(message: String): List<Fait> {
        if (message.length > 500 || travail(message) || '«' in message || '"' in message) return emptyList()
        return message.trim().split(PHRASE).filterNot { it.trimEnd().endsWith('?') }.flatMap { it.split(SUITE) }.mapNotNull { brut ->
            val texte = propre(AMORCE.replace(brut.trim(), ""))
            if (texte.length < 6 || secret(texte)) null else place(texte)?.let { Fait(texte, it.ifEmpty { null }) }
        }.distinctBy { it.texte }.take(3)
    }

    /** La place d'un fait ; vide s'il n'en remplace aucun ; null si ce n'est pas un fait durable. */
    private fun place(texte: String): String? {
        val t = Mots.plat(texte)
        if (PASSAGER.containsMatchIn(t)) return null
        val (regle, place) = REGLES.firstOrNull { it.first.containsMatchIn(t) } ?: return null
        return when (place) {
            null -> ""
            "NOM" -> "nom " + t.substringBefore(" s'appell")
            "ANNIVERSAIRE" -> t.substringBefore(" est le").substringBefore(" c'est le").substringBefore(" tombe le").removePrefix("l'").removePrefix("mon ")
            "DEBUT" -> regle.find(t)!!.value.trim()
            else -> place
        }
    }

    fun placeDe(texte: String) = place(texte)?.ifEmpty { null }

    private val JE = Regex("^(?:je |j'|moi |appelle[- ]moi)")
    private val POSSEDE = Regex("\\b(?:mon|ma|mes) ((?:autre |petite? |grande? |nouvelle |nouveau )?[a-z0-9-]+)")
    private val METIER = Regex("^je suis (?:une? |ancien(?:ne)? )?(?:$METIERS)\\b")

    /** Ce que la personne dit posséder ou connaître : « ma sœur », « mon chat ». Rien quand elle parle d'elle-même. */
    fun possede(texte: String): Set<String> = POSSEDE.findAll(Mots.plat(texte)).flatMap { Mots.racines(it.groupValues[1]) }.toSet()
    fun parleDeMoi(texte: String) = JE.containsMatchIn(Mots.plat(texte))

    /** Les racines d'un fait ; un métier est reconnu même si le mot « métier » n'y est pas. */
    fun racines(texte: String): Set<String> = Mots.racines(texte) + if (METIER.containsMatchIn(Mots.plat(texte))) setOf(Mots.racine("metier")) else emptySet()
}
