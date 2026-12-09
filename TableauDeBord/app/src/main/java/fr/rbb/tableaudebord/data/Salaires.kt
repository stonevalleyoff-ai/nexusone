package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------
// Finance/salaires.json, écrit par Claude : bulletins de salaire relevés et commentés
// ---------------------------------------------------------------------------

@Serializable
data class AnalyseSalaires(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("genere_le") val genereLe: String? = null,
    val bulletins: List<Bulletin> = emptyList(),
    val alertes: List<AlerteSalaire> = emptyList(),
    val commentaires: List<CommentaireSalaire> = emptyList(),
    val annees: List<AnneeSalaire> = emptyList(),
) {
    /**
     * Bulletins du plus ancien au plus récent. Un même mois peut en compter plusieurs (deux employeurs, rappel,
     * bulletin rectificatif) : le principal (net le plus élevé) vient en dernier.
     */
    val parMois: List<Bulletin> get() = bulletins.sortedWith(compareBy<Bulletin>({ it.mois }, { it.netAPayer ?: 0.0 }))

    /** Bulletin principal du mois le plus récent. */
    val dernier: Bulletin? get() = parMois.lastOrNull()

    /** Autres bulletins du même mois que [b]. */
    fun memeMois(b: Bulletin): List<Bulletin> = bulletins.filter { it.mois == b.mois && it !== b }

    /** Bulletin précédent [b] chez le même employeur (sans employeur connu : le précédent tout court). */
    fun precedent(b: Bulletin): Bulletin? {
        val avant = parMois.filter { it.mois < b.mois }
        val employeur = b.employeur?.trim()?.lowercase()
        return if (employeur.isNullOrEmpty()) avant.lastOrNull() else avant.lastOrNull { it.employeur?.trim()?.lowercase() == employeur }
    }

    /** Totaux par mois, tous bulletins confondus (pour les courbes). */
    val totauxParMois: List<TotalMois>
        get() = bulletins.groupBy { it.mois }.toSortedMap().map { (m, l) ->
            TotalMois(m, l.mapNotNull { it.netAPayer }.takeIf { it.isNotEmpty() }?.sum(), l.mapNotNull { it.brut }.takeIf { it.isNotEmpty() }?.sum(), l.size)
        }
}

data class TotalMois(val mois: String, val net: Double?, val brut: Double?, val nb: Int)

@Serializable
data class Prime(val libelle: String = "", val montant: Double? = null)

@Serializable
data class Conges(val acquis: Double? = null, val pris: Double? = null, val solde: Double? = null)

@Serializable
data class Bulletin(
    val mois: String,
    val employeur: String? = null,
    @SerialName("salaire_base") val salaireBase: Double? = null,
    val heures: Double? = null,
    @SerialName("heures_sup") val heuresSup: Double? = null,
    val primes: List<Prime> = emptyList(),
    val brut: Double? = null,
    @SerialName("cotisations_salariales") val cotisations: Double? = null,
    @SerialName("net_imposable") val netImposable: Double? = null,
    @SerialName("prelevement_source") val prelevementSource: Double? = null,
    @SerialName("taux_pas") val tauxPas: Double? = null,
    @SerialName("net_a_payer") val netAPayer: Double? = null,
    @SerialName("cout_employeur") val coutEmployeur: Double? = null,
    val conges: Conges? = null,
    @SerialName("rtt_solde") val rttSolde: Double? = null,
    val commentaire: String? = null,
    @SerialName("drive_id") val driveId: String? = null,
)

@Serializable
data class AlerteSalaire(
    val id: String? = null,
    val type: String = "info",
    val libelle: String = "",
    val mois: String? = null,
    val montant: Double? = null,
    val message: String? = null,
)

@Serializable
data class CommentaireSalaire(val id: String? = null, val titre: String = "", val texte: String? = null)

@Serializable
data class AnneeSalaire(
    val annee: Int,
    val brut: Double? = null,
    @SerialName("net_imposable") val netImposable: Double? = null,
    @SerialName("net_a_payer") val netAPayer: Double? = null,
    @SerialName("prelevement_source") val prelevementSource: Double? = null,
)

fun lireSalaires(json: String): Result<AnalyseSalaires> = runCatching { JsonTdb.decodeFromString(AnalyseSalaires.serializer(), json) }

/** Variation du net à payer par rapport au bulletin précédent (null s'il manque une valeur). */
fun variationNet(a: AnalyseSalaires, b: Bulletin): Double? {
    val avant = a.precedent(b)?.netAPayer ?: return null
    return b.netAPayer?.minus(avant)
}

data class EtatSalaires(
    val analyse: AnalyseSalaires? = null,
    val probleme: String? = null,
    /** Mois du dernier bulletin déjà vu dans l'appli (pour la ligne « nouveau bulletin » d'Aujourd'hui). */
    val vuJusqua: String? = null,
) {
    /** Dernier bulletin, s'il n'a pas encore été vu. */
    val nouveau: Bulletin? get() = analyse?.dernier?.takeIf { (vuJusqua ?: "") < it.mois }
}

/** Les bulletins de salaire sont des données sensibles : l'analyse est gardée chiffrée sur le téléphone. */
class DepotSalaires(context: Context, private val coffre: Coffre, private val finance: DepotAnalyse) {

    private val prefs = context.getSharedPreferences("tdb_salaires", Context.MODE_PRIVATE)

    private val _etat = MutableStateFlow(EtatSalaires())
    val etat: StateFlow<EtatSalaires> = _etat.asStateFlow()

    init {
        _etat.value = EtatSalaires(
            analyse = coffre.lire(CLE_ANALYSE)?.let { lireSalaires(it).getOrNull() },
            probleme = prefs.getString(CLE_PROBLEME, null),
            vuJusqua = prefs.getString(CLE_VU, null),
        )
    }

    suspend fun synchroniser(api: GoogleApi) {
        val dossier = finance.dossierFinance(api, creer = false) ?: return
        val f = api.listerDrive("'$dossier' in parents and name = '$FICHIER' and trashed = false", "modifiedTime desc").firstOrNull() ?: return
        val cle = f.id + "#" + f.modifiedTime.orEmpty()
        if (prefs.getString(CLE_FICHIER, null) == cle) return
        val texte = api.telechargerTexte(f.id)
        val lu = lireSalaires(texte)
        if (lu.isSuccess) {
            coffre.ecrire(CLE_ANALYSE, texte)
            prefs.edit().putString(CLE_FICHIER, cle).remove(CLE_PROBLEME).apply()
            _etat.value = _etat.value.copy(analyse = lu.getOrNull(), probleme = null)
        } else {
            val raison = "salaires.json illisible, l'analyse précédente est gardée (" +
                (lu.exceptionOrNull()?.message ?: "format inattendu").lineSequence().first().take(120) + ")"
            prefs.edit().putString(CLE_PROBLEME, raison).apply()
            _etat.value = _etat.value.copy(probleme = raison)
        }
    }

    /** Le dernier bulletin a été regardé : il ne s'affiche plus comme nouveau. */
    fun marquerVu() {
        val mois = _etat.value.analyse?.dernier?.mois ?: return
        prefs.edit().putString(CLE_VU, mois).apply()
        _etat.value = _etat.value.copy(vuJusqua = mois)
    }

    companion object {
        const val FICHIER = "salaires.json"
        private const val CLE_ANALYSE = "analyse_salaires"
        private const val CLE_FICHIER = "fichier"
        private const val CLE_PROBLEME = "probleme"
        private const val CLE_VU = "vu_jusqua"
    }
}
