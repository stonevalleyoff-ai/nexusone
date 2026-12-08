package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.BuildConfig
import fr.rbb.tableaudebord.net.GoogleApi

/**
 * Dossiers Drive de l'appli. Fixés à la compilation si on le souhaite (vides par défaut : le dépôt est public), sinon
 * trouvés (ou créés) dans son Drive au premier lancement, puis gardés.
 */
object Dossiers {
    private const val NOM_TDB = "Tableau de bord"
    private const val NOM_PJ = "Pièces jointes Gmail"

    private var prefs: android.content.SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.getSharedPreferences("tdb_dossiers", Context.MODE_PRIVATE)
    }

    val tdb: String get() = BuildConfig.DOSSIER_TDB.ifEmpty { prefs?.getString("tdb", null).orEmpty() }
    val pj: String get() = BuildConfig.DOSSIER_PJ.ifEmpty { prefs?.getString("pj", null).orEmpty() }

    val prets: Boolean get() = tdb.isNotEmpty() && pj.isNotEmpty()

    /** Trouve ou crée les deux dossiers à la racine du Drive (une seule fois). */
    suspend fun assurer(api: GoogleApi) {
        if (prets) return
        val p = prefs ?: return
        if (tdb.isEmpty()) p.edit().putString("tdb", trouverOuCreer(api, NOM_TDB)).apply()
        if (pj.isEmpty()) p.edit().putString("pj", trouverOuCreer(api, NOM_PJ)).apply()
    }

    private suspend fun trouverOuCreer(api: GoogleApi, nom: String): String =
        api.listerDrive(
            "'root' in parents and name = '$nom' and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
        ).firstOrNull()?.id ?: api.creerDossier("root", nom)
}
