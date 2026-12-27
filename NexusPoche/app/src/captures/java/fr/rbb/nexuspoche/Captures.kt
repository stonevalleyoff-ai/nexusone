package fr.rbb.nexuspoche

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import fr.rbb.nexuspoche.memoire.Souvenir
import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.moteur.Chrono
import fr.rbb.nexuspoche.savoir.Demande
import fr.rbb.nexuspoche.savoir.Extrait
import fr.rbb.nexuspoche.savoir.Ou
import fr.rbb.nexuspoche.ui.Actions
import fr.rbb.nexuspoche.ui.Appli
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

/** ./gradlew recordPaparazziDebug -Pcaptures : une image de chaque écran, sans téléphone. */
class Captures {
    @get:Rule val p = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5.copy(softButtons = false))

    /** [descendu] : de combien une longue page a défilé. */
    private fun image(nom: String, etat: Etat, descendu: Int = 0) = p.snapshot(nom) {
        if (descendu == 0) Appli(etat, Actions())
        else Box(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).offset(y = (-descendu).dp).requiredHeight(2400.dp)) { Appli(etat, Actions()) }
    }

    private val dialogue = listOf(
        Message(true, "Explique-moi simplement comment marche une pompe à chaleur"),
        Message(false, "Une **pompe à chaleur** prend la chaleur de l'air dehors, même quand il fait froid, et la fait entrer dans la maison.\n\n" +
            "- Un liquide capte la chaleur en s'évaporant.\n- Le compresseur la rend plus chaude.\n- Le radiateur la rend à la pièce.",
            chrono = Chrono(40, 1900, 90, 11_000, 48)),
        Message(true, "Et ça consomme beaucoup ?"),
    )

    @Test fun ecrans() {
        val base = Etat()
        image("1-accueil", base)
        image("2-telechargement", base.copy(reception = Reception.EnCours(430_000_000, 6_000_000)))
        image("3-reprendre", base.copy(commences = mapOf(Modele.MALIN to 430_000_000L), erreur = "Connexion perdue. Ce qui est déjà téléchargé est gardé : touche « Reprendre »."))
        val pret = base.copy(installes = setOf(Modele.MALIN), pret = Modele.MALIN)
        image("4-pret", pret)
        image("5-discussion-vide", pret.copy(page = Page.DISCUSSION, prepare = true))
        image("6-discussion", pret.copy(page = Page.DISCUSSION, messages = dialogue + Message(false, ""), repond = true, lecture = 40))
        val b = Bilan(42.0, mapOf(4 to 7.9, 6 to 6.1), 4, 7.6, 4.1, 88)
        image("7-mesure", pret.copy(page = Page.MESURE, bilan = b, rapport = Mesure.rapport(b, "Samsung SM-A366B, Android 16, puce QTI SM6475, 8 cœurs, 5,6 Go de mémoire", "gemma-4-E2B-it-Q4_0.gguf", 4.2, "28,1 °C puis 30,4 °C")))
        image("8-apropos", base.copy(page = Page.APROPOS))
        val parle = pret.copy(page = Page.DISCUSSION, voix = Voix(installee = true))
        image("9-voix-a-telecharger", pret)
        image("a-voix-proposee", pret.copy(page = Page.DISCUSSION, voix = Voix(proposee = true)))
        image("b-voix-telechargement", pret.copy(page = Page.DISCUSSION, voix = Voix(proposee = true), reception = Reception.EnCours(52_000_000, 3_000_000), recoitVoix = true))
        image("c-ecoute", parle.copy(messages = dialogue.take(2), voix = Voix(true, moment = Moment.ECOUTE, entendu = "Et ça consomme beaucoup d'électricité en")))
        image("d-ecoute-ouvre", parle.copy(voix = Voix(true, moment = Moment.OUVRE, mainsLibres = false)))
        image("e-parole", parle.copy(messages = dialogue.dropLast(1).map { if (it.deMoi) it else it.copy(voixS = 2.4) }, voix = Voix(true, moment = Moment.PAROLE)))
        image("f-discussion-parler", parle.copy(messages = dialogue.take(2)))
        image("g-voix-installee", pret.copy(voix = Voix(installee = true)))
        val s = Souvenirs(faits = listOf(Souvenir(3, "Je suis allergique aux noix", 0), Souvenir(2, "Ma sœur s'appelle Léa", 0), Souvenir(1, "J'habite à Rennes", 0)),
            passees = listOf(Passee(9, "Une idée de goûter rapide pour des enfants ?", "aujourd'hui", 3), Passee(8, "Explique-moi simplement comment marche une pompe à chaleur", "hier", 1), Passee(7, "Écris un message pour ma sœur", "le 12 décembre", 2)), enCours = 9)
        image("h-souvenirs", pret.copy(page = Page.SOUVENIRS, souvenirs = s))
        image("i-souvenirs-vides", pret.copy(page = Page.SOUVENIRS, souvenirs = Souvenirs(actifs = false)))
        image("j-reprendre", parle.copy(souvenirs = s))
        image("k-souvenirs-dans-la-discussion", parle.copy(souvenirs = s, messages = listOf(
            Message(true, "J'habite à Lyon maintenant.", retenus = listOf(Souvenir(4, "J'habite à Lyon maintenant", 0) to Souvenir(1, "J'habite à Rennes", 0))),
            Message(false, "C'est noté, bienvenue à Lyon !"),
            Message(true, "Comment s'appelle ma sœur ?"), Message(false, "Tu m'as dit : « Ma sœur s'appelle Léa »."),
            Message(true, "Une idée de goûter rapide ?"), Message(false, "Des tartines au beurre avec une pomme, sans aucune noix.", "Vérifie toi-même les ingrédients : je peux me tromper sur une allergie.", source = "Ce que tu m'as dit : Je suis allergique aux noix", chrono = Chrono(40, 1900, 90, 11_000, 48)))))
        val mont = Demande(Ou.WIKIPEDIA, "Quelle est la hauteur du mont Blanc ?", false)
        val passage = "Le mont Blanc (en italien : Monte Bianco), dans le massif du Mont-Blanc, est le point culminant de la chaîne des Alpes. Avec une altitude de 4 807 mètres, il est le plus haut sommet d'Europe occidentale."
        val cite = Message(false, passage, cherche = "Cherché sur Wikipédia : « mont Blanc »", offre = mont.copy(ou = Ou.INTERNET),
            pages = listOf(Extrait("Mont Blanc", "Wikipédia", "https://fr.wikipedia.org/wiki/Mont_Blanc", passage, cle = passage.substringAfter("Alpes. "))))
        val enLigne = parle.copy(savoir = Savoir(setOf(Ou.WIKIPEDIA, Ou.INTERNET)))
        image("m-wikipedia", enLigne.copy(messages = listOf(Message(true, mont.quoi), cite)))
        val prix = listOf(
            Extrait("Le prix du timbre augmente au 1er janvier", "journal.exemple.fr", "https://journal.exemple.fr/timbre", "La lettre verte jusqu'à 20 grammes passe de 1,52 euro à 1,67 euro le 1er janvier 2027. Les timbres déjà achetés restent valables sans complément.",
                LocalDate.of(2026, 12, 14), "La lettre verte jusqu'à 20 grammes passe de 1,52 euro à 1,67 euro le 1er janvier 2027."),
            Extrait("Tarifs postaux 2027", "exemple.fr", "https://exemple.fr/tarifs", "20 g — 2026 : 1,52 € ; 2027 : 1,67 €\n100 g — 2026 : 3,04 € ; 2027 : 3,34 €", cle = "20 g — 2026 : 1,52 € ; 2027 : 1,67 €"))
        image("n-internet", enLigne.copy(messages = listOf(Message(true, "Prix du timbre vert en 2027"), Message(false, "x", pages = prix, cherche = "Cherché sur Internet : « Prix du timbre vert en 2027 »"))))
        image("o-accord", parle.copy(messages = listOf(Message(true, "Cherche sur Internet le prix du timbre"),
            Message(false, "Il me faut ton accord pour chercher sur Internet. ${PocheViewModel.ENVOI_INTERNET} Ni tes souvenirs, ni le reste de la discussion ne partent. Tu pourras le couper à l'accueil.", offre = mont.copy(ou = Ou.INTERNET), accord = true))))
        image("p-sans-page", parle.copy(messages = listOf(Message(true, mont.quoi), Message(false, "Le mont Blanc mesure environ 4 810 mètres.", offre = mont, chrono = Chrono(40, 1900, 12, 3_000, 7)))))
        image("q-explique", enLigne.copy(messages = listOf(Message(true, mont.quoi), cite, Message(true, "Avec cet extrait, réponds à ma question en une ou deux phrases simples."),
            Message(false, "Le mont Blanc est la plus haute montagne des Alpes. Il mesure 4 810 mètres.", "À vérifier\u00a0: «\u00a04 810\u00a0» n'est pas dans l'extrait.", source = "D'après l'extrait de Wikipédia"))))
        image("r-recherche", enLigne.copy(messages = listOf(Message(true, mont.quoi), Message(false, "")), repond = true, savoir = Savoir(setOf(Ou.WIKIPEDIA), Ou.WIKIPEDIA)))
        image("l-accueil-souvenirs", pret.copy(voix = Voix(installee = true), souvenirs = s))
        image("t-apropos-bas", base.copy(page = Page.APROPOS), descendu = 480)
        image("s-accueil-faits", pret.copy(voix = Voix(installee = true), souvenirs = s, savoir = Savoir(setOf(Ou.WIKIPEDIA))), descendu = 760)
    }
}
