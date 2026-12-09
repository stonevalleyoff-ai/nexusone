package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.ErreurApi
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate

// ---------------------------------------------------------------------------
// Archivage hebdomadaire (tâche Claude) : Tableau de bord/Archives/<Thème>/<Sous-thème>/
// ---------------------------------------------------------------------------

/** Archives/archives_journal.json, écrit par Claude. Les chemins commencent par « Archives/ » ou « Pièces jointes Gmail/ ». */
@Serializable
data class JournalArchives(
    @SerialName("maj_le") val majLe: String? = null,
    val deplacements: List<Deplacement> = emptyList(),
    @SerialName("a_classer") val aClasser: List<AClasser> = emptyList(),
)

@Serializable
data class Deplacement(
    val id: String,
    val titre: String = "",
    @SerialName("ancien_titre") val ancienTitre: String? = null,
    val de: String? = null,
    val vers: String = "",
    val le: String = "",
    val correction: Boolean = false,
    val annulation: Boolean = false,
)

@Serializable
data class AClasser(val id: String, val titre: String = "", val raison: String? = null, val depuis: String? = null)

/** archives_corrections.json (dossier « Tableau de bord »), écrit par l'appli, appliqué par Claude à l'archivage suivant. */
@Serializable
data class Corrections(val corrections: List<Correction> = emptyList())

@Serializable
data class Correction(
    val id: String,
    val titre: String,
    /** « Archives/Thème/Sous-thème », ou l'ancien dossier pour une annulation. */
    val vers: String,
    val annulation: Boolean = false,
    val le: String,
)

data class EtatArchives(
    val dossier: String? = null,
    val journal: JournalArchives? = null,
    /** Corrections pas encore appliquées par Claude. */
    val enAttente: List<Correction> = emptyList(),
) {
    /** Derniers classements automatiques (pas les corrections), les plus récents d'abord. */
    val derniers: List<Deplacement>
        get() = journal?.deplacements.orEmpty().sortedByDescending { it.le }

    fun enAttentePour(id: String): Correction? = enAttente.lastOrNull { it.id == id }
}

/**
 * Une correction est faite quand le journal a, pour ce fichier, une correction datée d'après. Le même jour,
 * il faut en plus que la destination soit la même : sinon une seconde correction faite le jour où Claude a
 * appliqué la première serait prise pour déjà faite.
 */
fun correctionAppliquee(c: Correction, j: JournalArchives?): Boolean =
    j?.deplacements.orEmpty().any {
        it.id == c.id && (it.correction || it.annulation) &&
            (it.le.take(10) > c.le.take(10) || (it.le.take(10) == c.le.take(10) && memeChemin(it.vers, c.vers)))
    }

private fun memeChemin(a: String, b: String) = a.trim().trimEnd('/').equals(b.trim().trimEnd('/'), ignoreCase = true)

/** Chemins de classement possibles d'après themes.json : « Archives/Thème » et « Archives/Thème/Sous-thème ». */
fun cheminsThemes(json: String): List<String> {
    val racine = runCatching { JsonTdb.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: return emptyList()
    val themes = racine["themes"] as? JsonObject ?: return emptyList()
    return themes.flatMap { (theme, sous) ->
        listOf("Archives/$theme") + ((sous as? JsonArray)?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?.map { "Archives/$theme/$it" }.orEmpty())
    }
}

class DepotArchives(context: Context) {

    private val prefs = context.getSharedPreferences("tdb_archives", Context.MODE_PRIVATE)

    private val _etat = MutableStateFlow(EtatArchives())
    val etat: StateFlow<EtatArchives> = _etat.asStateFlow()

    init {
        val journal = prefs.getString(CLE_JOURNAL, null)?.let { lireJournal(it) }
        _etat.value = EtatArchives(prefs.getString(CLE_DOSSIER, null), journal, lireCorrections().corrections)
    }

    private fun lireJournal(t: String) = runCatching { JsonTdb.decodeFromString(JournalArchives.serializer(), t) }.getOrNull()

    private fun lireCorrections(): Corrections =
        prefs.getString(CLE_CORRECTIONS, null)?.let { runCatching { JsonTdb.decodeFromString(Corrections.serializer(), it) }.getOrNull() }
            ?: Corrections()

    suspend fun dossier(api: GoogleApi): String? {
        prefs.getString(CLE_DOSSIER, null)?.let { return it }
        if (Config.DOSSIER_TABLEAU_DE_BORD.isEmpty()) return null
        val id = api.listerDrive(
            "'${Config.DOSSIER_TABLEAU_DE_BORD}' in parents and name = '$NOM_DOSSIER' " +
                "and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
        ).firstOrNull()?.id ?: return null
        prefs.edit().putString(CLE_DOSSIER, id).apply()
        _etat.value = _etat.value.copy(dossier = id)
        return id
    }

    suspend fun synchroniser(api: GoogleApi) {
        val dossier = dossier(api)
        if (dossier != null) {
            val f = try {
                api.listerDrive("'$dossier' in parents and name = '$FICHIER_JOURNAL' and trashed = false", "modifiedTime desc").firstOrNull()
            } catch (e: ErreurApi) {
                if (e.code == 404) prefs.edit().remove(CLE_DOSSIER).apply()
                throw e
            }
            if (f != null) {
                val cle = f.id + "#" + f.modifiedTime.orEmpty()
                if (prefs.getString(CLE_FICHIER, null) != cle) {
                    val texte = api.telechargerTexte(f.id)
                    lireJournal(texte)?.let { j ->
                        prefs.edit().putString(CLE_JOURNAL, texte).putString(CLE_FICHIER, cle).apply()
                        _etat.value = _etat.value.copy(journal = j)
                    }
                }
            }
        }
        // Corrections faites par Claude : on les retire de la liste envoyée.
        val toutes = lireCorrections().corrections
        val restantes = toutes.filterNot { correctionAppliquee(it, _etat.value.journal) }
        if (restantes.size != toutes.size) enregistrer(restantes)
        envoyer(api)
    }

    /** Chemins de classement proposés : themes.json, sinon les dossiers d'Archives. */
    suspend fun themes(api: GoogleApi): List<String> {
        val dossier = dossier(api) ?: return emptyList()
        val fichier = api.listerDrive("'$dossier' in parents and name = 'themes.json' and trashed = false").firstOrNull()
        val depuisFichier = fichier?.let { cheminsThemes(api.telechargerTexte(it.id)) }.orEmpty()
        if (depuisFichier.isNotEmpty()) return depuisFichier
        return api.enfants(dossier).filter { it.estDossier && it.name != NOM_A_CLASSER }.map { "Archives/${it.name}" }
    }

    fun reclasser(id: String, titre: String, vers: String) =
        ajouter(Correction(id, titre, vers.trim().trimEnd('/'), annulation = false, le = LocalDate.now().toString()))

    /** Remet le fichier là où il était avant ce classement ; Claude ne le reclassera plus. */
    fun annuler(d: Deplacement) {
        val de = d.de ?: return
        ajouter(Correction(d.id, d.titre, de, annulation = true, le = LocalDate.now().toString()))
    }

    fun retirer(c: Correction) = enregistrer(lireCorrections().corrections - c)

    private fun ajouter(c: Correction) = enregistrer(lireCorrections().corrections.filterNot { it.id == c.id } + c)

    private fun enregistrer(liste: List<Correction>) {
        prefs.edit()
            .putString(CLE_CORRECTIONS, JsonTdb.encodeToString(Corrections.serializer(), Corrections(liste)))
            .putBoolean(CLE_SALE, true)
            .apply()
        _etat.value = _etat.value.copy(enAttente = liste)
    }

    private val verrouEnvoi = Mutex()

    private suspend fun envoyer(api: GoogleApi) = verrouEnvoi.withLock {
        if (!prefs.getBoolean(CLE_SALE, false) || Config.DOSSIER_TABLEAU_DE_BORD.isEmpty()) return@withLock
        // Drapeau baissé avant la lecture : une correction faite pendant l'envoi le relève et part au suivant.
        prefs.edit().putBoolean(CLE_SALE, false).commit()
        try {
            val contenu = JsonTdb.encodeToString(Corrections.serializer(), lireCorrections())
            val id = ecrireJsonAppli(
                api, Config.DOSSIER_TABLEAU_DE_BORD, FICHIER_CORRECTIONS, prefs.getString(CLE_ID_CORRECTIONS, null), contenu,
            )
            prefs.edit().putString(CLE_ID_CORRECTIONS, id).apply()
        } catch (e: Throwable) {
            prefs.edit().putBoolean(CLE_SALE, true).apply()
            throw e
        }
    }

    companion object {
        const val NOM_DOSSIER = "Archives"
        const val NOM_A_CLASSER = "À classer"
        const val FICHIER_JOURNAL = "archives_journal.json"
        const val FICHIER_CORRECTIONS = "archives_corrections.json"
        private const val CLE_DOSSIER = "dossier"
        private const val CLE_JOURNAL = "journal"
        private const val CLE_FICHIER = "fichier"
        private const val CLE_CORRECTIONS = "corrections"
        private const val CLE_SALE = "a_envoyer"
        private const val CLE_ID_CORRECTIONS = "id_corrections"
    }
}
