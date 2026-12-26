package fr.rbb.nexuspoche.memoire

import java.text.Normalizer
import java.util.Locale

/** Rapproche une question de ce qui a été dit, par les mots et par quelques thèmes de la vie courante. */
object Mots {
    private val ACCENTS = Regex("\\p{Mn}+")
    private val MOT = Regex("[a-z0-9]+")
    private val MOI = Regex("\\b(je m'appelles?|m'appelles?|appelle[- ]moi|qui suis[- ]je|qui je suis)\\b")
    private val APPELLE = Regex("\\bs'appell(e|ent|ait)\\b")

    /** En minuscules, sans accents, avec des apostrophes droites. */
    fun plat(texte: String): String = Normalizer.normalize(
        texte.lowercase(Locale.FRANCE).replace("œ", "oe").replace("æ", "ae").replace('’', '\''), Normalizer.Form.NFD).replace(ACCENTS, "")

    /** Les racines des mots qui portent le sens. « S'appelle » compte comme « nom », « je m'appelle » comme « prénom ». */
    fun racines(texte: String): Set<String> =
        MOT.findAll(APPELLE.replace(MOI.replace(plat(texte), " prenom "), " nom ")).map { it.value }
            .filter { (it.length >= 2 || it[0].isDigit()) && it !in VIDES }.map(::racine).toSet()

    private val FINS = listOf("ations", "ation", "ements", "ement", "ateur", "atrice", "euse", "eur", "ique", "aient", "ante", "ant", "iere",
        "ier", "ees", "ee", "ie", "er", "ez", "ait", "ai", "ent", "e", "i")

    fun racine(mot: String): String {
        if (mot.length < 4 || mot.any { it.isDigit() }) return mot
        val seul = if (mot.last() == 's' || mot.last() == 'x') mot.dropLast(1) else mot
        val coupe = FINS.firstOrNull { seul.endsWith(it) && seul.length - it.length >= 4 }?.let { seul.dropLast(it.length) } ?: seul
        // « Chienne » et « chien », « chatte » et « chat ».
        return if (coupe.length >= 5 && coupe.last() == coupe[coupe.length - 2] && coupe.last() !in "aeiou") coupe.dropLast(1) else coupe
    }

    private fun mots(liste: String) = liste.split(' ', '\n').filter { it.isNotEmpty() }

    val VIDES: Set<String> = mots("""
        le la les un une des du de au aux ce cet cette ces ca cela ceci et ou mais donc or ni car que qui quoi dont quel quelle quels quelles
        je tu il elle on nous vous ils elles me te se moi toi lui leur leurs eux mon ma mes ton ta tes son sa ses notre nos votre vos
        ne pas plus jamais rien aucun aucune tout toute tous toutes tres trop peu assez bien mal aussi encore deja toujours
        en dans sur sous avec sans pour par vers chez entre comme si est sont suis es etes sommes etait etais etaient ete etre sera serait soit
        ai as avons avez ont avais avait avaient aurai aurait avoir eu fait fais faire faites font faut peux peut peuvent pouvez pouvoir pourrais
        pourrait veux veut voudrais voudrait vouloir dois doit devrais devrait devoir vais vas va vont aller allez dis dit dire dites sais sait savoir
        appelle appelles appellent appeler mets met mettre prends prend prendre donne donner donnes propose proposer
        comment pourquoi quand combien est-ce qu quelqu quelque quelques chose choses truc fois jour aujourd hui demain hier maintenant
        ici la-bas alors ainsi apres avant pendant depuis jusque puis ensuite oui non ok merci bonjour salut stp plait svp nexus
        ecris ecrire redige rediger explique expliquer raconte raconter resume traduis corrige aide aider idee idees petit petite grand grande
        souviens souvenir rappelle rappelles rappeler parle parler parles parlait parlais discute demande question vraiment deux trois
        meme autre autres vie personne gens bon bonne beau belle nouveau nouvelle aime aimes aimer adore deteste prefere
    """).toSet()

    /**
     * Des mots différents pour une même chose. Un mot [general] (« animal ») rejoint les précis (« chat »), mais deux mots
     * précis ne se confondent pas : une question sur le chien ne rappelle pas le chat.
     */
    private class Theme(general: String, precis: String = "", val sansMoi: Boolean = false) {
        val general = mots(general).map(::racine).toSet()
        val tous = this.general + mots(precis).map(::racine)
        fun relie(a: String, b: String) = (a in general && b in tous) || (b in general && a in tous)
    }

    private val THEMES = listOf(
        // Une allergie compte pour toute idée de repas, même demandée sans parler de soi.
        Theme("manger mange repas recette cuisine cuisiner plat diner dejeuner souper gouter menu restaurant dessert aperitif ingredients",
            "allergie allergique intolerant intolerante vegetarien vegetarienne vegan vegane diabetique diabete halal casher gluten lactose regime bois", sansMoi = true),
        Theme("prenom nom"),
        Theme("animal animaux bete betes", "chat chatte chaton chien chienne chiot lapin poisson oiseau perroquet hamster tortue cheval poule poules"),
        Theme("voiture auto vehicule bagnole carburant garage garagiste conduire vidange pneu pneus",
            "clio megane twingo captur scenic zoe renault peugeot citroen dacia sandero duster golf polo volkswagen audi bmw mercedes toyota yaris " +
                "ford fiesta fiat opel corsa tesla hyundai kia nissan skoda seat diesel camion camionnette utilitaire suv berline"),
        Theme("metier travail travaille travailles boulot bosse profession emploi job"),
        Theme("habite habites adresse ville maison logement loge quartier", "appartement"),
        Theme("age ans naissance ne nee"),
        Theme("mere maman"), Theme("pere papa"), Theme("femme epouse"), Theme("mari epoux"), Theme("conjoint conjointe compagne compagnon copain copine couple", "femme mari"),
        Theme("parents", "mere maman pere papa"),
        Theme("enfant enfants gosse gosses gamin gamins", "fils fille filles bebe jumeaux"),
        Theme("famille proches", "mere maman pere papa parents frere soeur fils fille filles enfant enfants femme mari conjoint conjointe"),
        Theme("dormir coucher sommeil lever reveil reveiller sieste", "nuit nuits matin"),
        Theme("sante maladie medicament medicaments traitement medecin docteur", "allergie allergique diabetique diabete asthmatique asthme enceinte"),
        Theme("sport entrainement", "foot football rugby tennis velo course courir natation muscu musculation yoga judo escalade randonnee"),
        Theme("chauffage chauffer", "chaudiere radiateur radiateurs poele cheminee pompe"),
    )

    fun proches(a: String, b: String) = a == b || THEMES.any { it.relie(a, b) }

    /** Vrai si un mot de la [question] rejoint un mot du [fait] par un thème qui compte même quand on ne parle pas de soi. */
    fun toujoursUtile(question: Set<String>, fait: Set<String>) =
        THEMES.any { t -> t.sansMoi && question.any { it in t.general } && fait.any { it in t.tous } }
}
