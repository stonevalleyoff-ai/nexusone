package fr.rbb.nexuspoche.memoire

import fr.rbb.nexuspoche.moteur.Echange

/** Ce qu'une source a trouvé pour une question. */
sealed interface Trouvaille {
    /** Le code répond lui-même, mot pour mot : c'est immédiat, et rien ne peut être inventé. */
    data class Reponse(val texte: String) : Trouvaille

    /** De quoi éclairer le modèle. [origine] est montrée sous sa réponse. */
    data class Aide(
        val origine: String,
        /** Quelques mots rappelés après la question. */
        val rappel: String? = null,
        /** Un ancien échange, remis comme un vrai tour de la discussion : c'est ce que les petits modèles comprennent le mieux. */
        val echange: Echange? = null,
        /** Une mise en garde à donner avec la réponse, quoi que le modèle écrive. */
        val prudence: String? = null,
    ) : Trouvaille
}

/** Un endroit où chercher des faits avant de répondre. La mémoire est la première ; les suivantes s'ajoutent derrière elle. */
interface Source {
    fun chercher(question: String): Trouvaille?
}
