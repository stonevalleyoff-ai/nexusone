package fr.rbb.nexuspoche

import fr.rbb.nexuspoche.moteur.Dialogue
import fr.rbb.nexuspoche.moteur.Fil
import fr.rbb.nexuspoche.moteur.Moteur
import fr.rbb.nexuspoche.moteur.Utf8
import java.util.Locale

/** Ce que la mesure a trouvé sur ce téléphone. */
data class Bilan(
    val lectureJetonsS: Double,
    /** Vitesse d'écriture (jetons par seconde) pour chaque nombre de fils essayé. */
    val parFils: Map<Int, Double>,
    val fils: Int,
    val ecritureJetonsS: Double,
    val motsS: Double,
    /** Vitesse de la fin par rapport au début, en % : en dessous de 100, le téléphone chauffe et ralentit. */
    val tenue: Int,
) {
    val verdict get() = when {
        motsS >= 5 -> "Rapide : la réponse s'écrit plus vite qu'on ne la lit."
        motsS >= 2.5 -> "Confortable : la réponse s'écrit à peu près à la vitesse de la parole."
        motsS >= 1.2 -> "Utilisable, mais il faut patienter."
        else -> "Trop lent pour discuter avec ce modèle."
    }
}

/** Une mesure d'environ une minute : lire un texte, trouver le bon nombre de fils, puis écrire longtemps. */
object Mesure {
    private const val TEXTE = "Le jardin de la maison descend en pente douce jusqu'à la rivière. Au printemps, les pommiers " +
        "fleurissent les premiers, puis viennent les lilas et les roses. Le voisin passe le samedi pour parler du temps, " +
        "des travaux de la route et du marché. En été, on mange dehors, à l'ombre du grand noyer, et les enfants jouent " +
        "près de l'eau jusqu'au soir. À l'automne, il faut ramasser les feuilles, rentrer le bois et vérifier la toiture " +
        "avant les pluies. L'hiver est plus calme : on lit, on répare ce qui a cassé dans l'année et on prépare le potager. "

    const val ETAPES = 4

    fun lancer(
        moteur: Moteur, dialogue: Dialogue, candidats: List<Int>, continuer: () -> Boolean, surEtape: (Int, String) -> Unit,
        horloge: () -> Long = { System.nanoTime() / 1_000_000 },
    ): Bilan? {
        fun duree(debut: Long) = (horloge() - debut).coerceAtLeast(1)

        surEtape(1, "Recherche du meilleur réglage")
        moteur.reglerFils(candidats.first())
        moteur.vider()
        moteur.lire(dialogue.question("Raconte en détail une journée à la campagne."))
        val parFils = linkedMapOf<Int, Double>()
        for (n in candidats) {
            moteur.reglerFils(n)
            moteur.suivant() ?: break                             // le premier passage prépare les fils : il ne compte pas
            val t = horloge()
            var faits = 0
            while (faits < 24 && continuer()) { moteur.suivant() ?: break; faits++ }
            if (!continuer()) return null
            if (faits >= 8) parFils[n] = faits * 1000.0 / duree(t)
        }
        val fils = parFils.maxByOrNull { it.value }?.key ?: candidats.first()
        moteur.reglerFils(fils)

        surEtape(2, "Lecture d'un texte")
        val t = horloge()
        val lus = moteur.lire("${dialogue.fin}\n" + dialogue.question(TEXTE + "\nRaconte la suite de ce texte, saison après saison, en détail."))
        val lecture = lus * 1000.0 / duree(t)
        if (!continuer()) return null

        surEtape(3, "Écriture d'une longue réponse")
        val flux = Utf8()
        val texte = StringBuilder()
        val instants = mutableListOf(horloge())
        while (instants.size <= 160 && continuer()) {
            texte.append(flux.ajouter(moteur.suivant() ?: break))
            instants += horloge()
        }
        if (!continuer()) return null
        val n = instants.size - 1
        if (n < 12) return null
        val total = (instants.last() - instants.first()).coerceAtLeast(1)
        val tiers = n / 3
        val debut = (instants[tiers] - instants[0]).coerceAtLeast(1)
        val fin = (instants[n] - instants[n - tiers]).coerceAtLeast(1)
        surEtape(4, "Terminé")
        moteur.vider()
        return Bilan(
            lectureJetonsS = lecture, parFils = parFils, fils = fils, ecritureJetonsS = n * 1000.0 / total,
            motsS = Fil.compterMots(texte.toString()) * 1000.0 / total, tenue = (100 * debut / fin).toInt(),
        )
    }

    private fun un(v: Double) = "%.1f".format(Locale.FRANCE, v)

    /** Le texte à envoyer : des mesures et le modèle du téléphone, rien de personnel. */
    fun rapport(b: Bilan, telephone: String, modele: String, chargementS: Double, chaleur: String?, memoire: String? = null) = buildString {
        appendLine("NEXUS de poche ${BuildConfig.VERSION_NAME}, mesure de vitesse")
        appendLine("Téléphone : $telephone")
        appendLine("Modèle : $modele, chargé en ${un(chargementS)} s")
        if (memoire != null) appendLine("Mémoire : $memoire")
        appendLine("Lecture : ${un(b.lectureJetonsS)} jetons/s")
        appendLine("Écriture : ${un(b.ecritureJetonsS)} jetons/s, soit ${un(b.motsS)} mots/s")
        appendLine("Fils : " + b.parFils.entries.joinToString { "${it.key} → ${un(it.value)}" } + " (gardé : ${b.fils})")
        append("Vitesse à la fin : ${b.tenue} % du début")
        if (chaleur != null) append("\nBatterie : $chaleur")
    }
}
