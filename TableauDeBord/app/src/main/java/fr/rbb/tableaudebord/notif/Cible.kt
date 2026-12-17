package fr.rbb.tableaudebord.notif

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import fr.rbb.tableaudebord.ui.MainActivity

/**
 * Où ouvrir l'appli quand on touche une notification. Valeurs : « aujourdhui », « mails », « taches »,
 * « tache:<id> », « dossier:<id> », « liste:<id> », « agenda », « documents », « finance », « factures »,
 * « analyse », « energie », « salaire », « suivi », « reglages_claude », « imprimer ».
 */
object Cible {
    const val EXTRA = "fr.rbb.tableaudebord.OUVRIR"

    fun intent(context: Context, cible: String?): PendingIntent = PendingIntent.getActivity(
        context,
        // Un code par cible : sinon Android réutilise la première et toutes les notifications ouvrent le même endroit.
        (cible ?: "").hashCode(),
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .apply { if (cible != null) putExtra(EXTRA, cible) },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** La cible commune à plusieurs lignes, sinon [defaut]. */
    fun commune(cibles: List<String?>, defaut: String): String {
        val distinctes = cibles.filterNotNull().distinct()
        if (distinctes.size == 1) return distinctes.first()
        // Plusieurs dossiers ou tâches : l'onglet Tâches.
        if (distinctes.isNotEmpty() && distinctes.all { it.startsWith("dossier:") || it.startsWith("tache:") || it.startsWith("liste:") }) return "taches"
        return defaut
    }
}
