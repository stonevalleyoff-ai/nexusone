package fr.rbb.nexuspoche

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import fr.rbb.nexuspoche.memoire.Souvenir
import fr.rbb.nexuspoche.modele.Modele
import fr.rbb.nexuspoche.moteur.Chrono
import fr.rbb.nexuspoche.ui.Actions
import fr.rbb.nexuspoche.ui.Appli
import org.junit.Rule
import org.junit.Test

/** ./gradlew recordPaparazziDebug -Pcaptures : une image de chaque écran, sans téléphone. */
class Captures {
    @get:Rule val p = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5.copy(softButtons = false))

    private fun image(nom: String, etat: Etat) = p.snapshot(nom) { Appli(etat, Actions()) }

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
        val s = Souvenirs(faits = listOf(Souvenir(3, "Je suis allergique aux noix", 0), Souvenir(2, "Ma sœur s'appelle Léa", 0), Souvenir(1, "J'habite à Dijon", 0)),
            passees = listOf(Passee(9, "Une idée de goûter rapide pour des enfants ?", "aujourd'hui", 3), Passee(8, "Explique-moi simplement comment marche une pompe à chaleur", "hier", 1), Passee(7, "Écris un message pour ma sœur", "le 12 décembre", 2)), enCours = 9)
        image("h-souvenirs", pret.copy(page = Page.SOUVENIRS, souvenirs = s))
        image("i-souvenirs-vides", pret.copy(page = Page.SOUVENIRS, souvenirs = Souvenirs(actifs = false)))
        image("j-reprendre", parle.copy(souvenirs = s))
        image("k-souvenirs-dans-la-discussion", parle.copy(souvenirs = s, messages = listOf(
            Message(true, "J'habite à Lyon maintenant.", retenus = listOf(Souvenir(4, "J'habite à Lyon maintenant", 0) to Souvenir(1, "J'habite à Dijon", 0))),
            Message(false, "C'est noté, bienvenue à Lyon !"),
            Message(true, "Comment s'appelle ma sœur ?"), Message(false, "Tu m'as dit : « Ma sœur s'appelle Léa »."),
            Message(true, "Une idée de goûter rapide ?"), Message(false, "Des tartines au beurre avec une pomme, sans aucune noix.", "Vérifie toi-même les ingrédients : je peux me tromper sur une allergie.", source = "Ce que tu m'as dit : Je suis allergique aux noix", chrono = Chrono(40, 1900, 90, 11_000, 48)))))
        image("l-accueil-souvenirs", pret.copy(voix = Voix(installee = true), souvenirs = s))
    }
}
