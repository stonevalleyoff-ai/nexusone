package fr.rbb.tableaudebord

/** Identifiants fixes de ton Drive et autorisations demandées à Google. */
object Config {
    /** Dossier Drive « Tableau de bord » : synthèses écrites par Claude + retours.json. */
    const val DOSSIER_TABLEAU_DE_BORD = "1VPyS80MAIqZa9JpLlSm5PZyxaHtxg7aL"

    /** Dossier Drive « Pièces jointes Gmail » : documents rangés par mois. */
    const val DOSSIER_PIECES_JOINTES = "1hjpan16e1q9PohbBuPOf7Xj6Wy5X9YoR"

    /** Préfixes des synthèses quotidiennes, une par boîte : synthese-gmail-AAAA-MM-JJ.json. */
    val BOITES = listOf("gmail", "laposte", BOITE_CLAUDE)

    /**
     * Tâches ajoutées à la demande dans une conversation avec Claude (synthese-claude-AAAA-MM-JJ.json).
     * Pas un tri du matin : jamais signalée « pas à jour ».
     */
    const val BOITE_CLAUDE = "claude"
    fun prefixeSynthese(boite: String) = "synthese-$boite-"

    const val FICHIER_RETOURS = "retours.json"

    /**
     * Tâches planifiées de Claude lancées par le bouton Actualiser (boîte → id de la tâche).
     * Le jeton de chaque tâche se colle dans l'appli (menu ⋮) ; il n'est jamais dans le code.
     */
    val TRIS = linkedMapOf(
        // Ce tri traite aussi la boîte laposte.net relayée par l'appli (l'ancien tri La Poste sur le PC est arrêté).
        "gmail" to "trig_01K2wqqyQ1tFpe8EbN8BzKXS",
    )

    /** Pas de nouveau lancement d'un tri moins de 10 minutes après le précédent. */
    const val TRI_RELANCE_MIN_MS = 10 * 60_000L

    /** Sous-dossier de « Tableau de bord » où l'appli relaie les boîtes lues par IMAP (lu par le tri Claude). */
    const val DOSSIER_RELAIS = "Relais mails"

    /** Serveur IMAP de laposte.net (connexion chiffrée, port 993). */
    const val SERVEUR_LAPOSTE = "imap.laposte.net"

    /** Sous-dossier de « Tableau de bord » où l'appli dépose les fichiers que Claude renomme et range. */
    const val DOSSIER_A_TRIER = "À trier"

    /** Données de l'Excel « Finance », à importer une fois dans l'onglet Finance. */
    const val FICHIER_IMPORT_FINANCE = "finance-import.json"

    /** Une synthèse plus vieille que ça est signalée comme « pas à jour ». */
    const val SYNTHESE_PERIMEE_HEURES = 36L

    /** Temps passé hors de l'appli avant de redemander l'empreinte. */
    const val VERROU_APRES_MS = 60_000L

    val SCOPES = listOf(
        "https://www.googleapis.com/auth/drive.readonly",
        "https://www.googleapis.com/auth/drive.file",
        "https://www.googleapis.com/auth/calendar.events.readonly",
    )
}
