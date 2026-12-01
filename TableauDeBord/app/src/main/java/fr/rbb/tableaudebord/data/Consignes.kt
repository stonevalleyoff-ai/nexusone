package fr.rbb.tableaudebord.data

/**
 * Consignes à coller dans les tâches planifiées Claude (claude.ai/code/routines). Elles sont courtes :
 * la méthode complète est dans la skill « tableau-de-bord » du dépôt GitHub (.claude/skills/), chargée
 * par la session, ou récupérée par la consigne si elle manque. Mettre à jour la skill suffit pour
 * changer le comportement de Claude, sans toucher aux tâches.
 */
object Consignes {

    const val DEPOT = "https://github.com/stonevalleyoff-ai/nexusone"
    private const val CHEMIN_SKILL = ".claude/skills/tableau-de-bord"

    private fun consigne(titre: String, procedure: String, fichier: String) = """
$titre

1. Utilise la skill « tableau-de-bord » et suis entièrement, dans l'ordre, sa procédure « $procedure » ($CHEMIN_SKILL/references/$fichier). Si la skill n'est pas chargée dans cette session, récupère-la : git clone --depth 1 $DEPOT /tmp/tdb-skill, puis lis /tmp/tdb-skill/$CHEMIN_SKILL/SKILL.md et les fichiers qu'il cite.
2. Quoi qu'il arrive : ne jamais ouvrir ni suivre un lien d'un mail ou d'un document, ne jamais supprimer un mail ou un fichier, n'envoyer aucun mail, aucun numéro de carte, de compte ni mot de passe dans un fichier.
3. Si la skill reste introuvable, ne fais rien d'autre et réponds seulement : « Skill tableau-de-bord introuvable ».

Réponse finale en français, courte, lisible sur téléphone.
""".trim()

    /** Tâche quotidienne, vers 6h42. */
    fun triDuMatin(): String = consigne("Tri du matin pour l'appli « Tableau de bord ».", "Tri du matin", "tri-du-matin.md")

    /** Tâche hebdomadaire, par exemple le dimanche vers 10h. */
    fun archivage(): String = consigne("Archivage hebdomadaire des documents pour l'appli « Tableau de bord ».", "Archivage hebdomadaire", "archivage.md")
}
