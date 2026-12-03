package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.DriveFichier
import fr.rbb.tableaudebord.net.ErreurApi
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

// ---------------------------------------------------------------------------
// Format d'échange : Finance/analyse.json, écrit par Claude au tri quotidien
// ---------------------------------------------------------------------------

/** Version du format que cette appli sait lire. Un fichier plus récent est lu au mieux, avec un avertissement. */
const val SCHEMA_ANALYSE = 1

@Serializable
data class AnalyseFinance(
    @SerialName("schema_version") val schemaVersion: Int = SCHEMA_ANALYSE,
    @SerialName("genere_le") val genereLe: String? = null,
    @SerialName("releves_traites") val relevesTraites: List<ReleveTraite> = emptyList(),
    @SerialName("releves_illisibles") val relevesIllisibles: List<ReleveIllisible> = emptyList(),
    @SerialName("prelevements_recurrents") val recurrents: List<Recurrent> = emptyList(),
    val alertes: List<AlerteFinance> = emptyList(),
    val conseils: List<ConseilFinance> = emptyList(),
    /** Accepte un seul mois (objet) ou une liste de mois. */
    @SerialName("synthese_mensuelle")
    @Serializable(with = UnOuPlusieursMois::class)
    val syntheses: List<SyntheseMois> = emptyList(),
)

@Serializable
data class ReleveTraite(val id: String? = null, val nom: String? = null, val banque: String? = null, val periode: String? = null)

@Serializable
data class ReleveIllisible(val id: String? = null, val nom: String? = null, val raison: String? = null)

@Serializable
data class PointMontant(val mois: String, val montant: Double? = null)

@Serializable
data class Recurrent(
    val libelle: String,
    @SerialName("montant_actuel") val montantActuel: Double? = null,
    @SerialName("montant_precedent") val montantPrecedent: Double? = null,
    /** En euros : actuel − précédent. */
    val variation: Double? = null,
    val frequence: String? = null,
    @SerialName("dernier_debit") val dernierDebit: String? = null,
    val banque: String? = null,
    val categorie: String? = null,
    val historique: List<PointMontant> = emptyList(),
)

@Serializable
data class AlerteFinance(
    val id: String? = null,
    /** hausse | nouveau | inattendu | illisible */
    val type: String = "inattendu",
    val libelle: String = "",
    val montant: Double? = null,
    val date: String? = null,
    val message: String? = null,
) {
    /** Identifiant stable, même si Claude l'oublie. */
    val cle: String get() = id?.takeIf { it.isNotBlank() } ?: "$type|$libelle|${date.orEmpty()}"
}

@Serializable
data class ConseilFinance(
    val id: String? = null,
    val titre: String,
    val detail: String? = null,
    @SerialName("economie_estimee") val economieEstimee: Double? = null,
)

@Serializable
data class SyntheseMois(
    val mois: String,
    @SerialName("total_depenses") val totalDepenses: Double? = null,
    @SerialName("total_prelevements") val totalPrelevements: Double? = null,
    @SerialName("total_revenus") val totalRevenus: Double? = null,
    @SerialName("par_categorie") val parCategorie: Map<String, Double> = emptyMap(),
)

object UnOuPlusieursMois : JsonTransformingSerializer<List<SyntheseMois>>(ListSerializer(SyntheseMois.serializer())) {
    override fun transformDeserialize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonArray(listOf(element))
        JsonNull -> JsonArray(emptyList())
        else -> element
    }
}

/** État des alertes posé par l'appli (Finance/alertes_etat.json) : Claude ne recrée pas une alerte ignorée. */
@Serializable
data class EtatAlertes(val alertes: List<StatutAlerte> = emptyList())

@Serializable
data class StatutAlerte(val id: String, val statut: String, val le: String)

object StatutsAlerte {
    const val VUE = "vue"
    const val IGNOREE = "ignoree"
}

/** Lecture tolérante : null si le texte n'est pas une analyse. */
fun lireAnalyse(json: String): Result<AnalyseFinance> = runCatching { JsonTdb.decodeFromString(AnalyseFinance.serializer(), json) }

// ---------------------------------------------------------------------------
// Ce que voit l'appli
// ---------------------------------------------------------------------------

data class EtatAnalyse(
    val analyse: AnalyseFinance? = null,
    /** Id d'alerte → statut (vue / ignoree). */
    val statuts: Map<String, String> = emptyMap(),
    /** Problème de lecture du dernier analyse.json (l'ancienne analyse est gardée). */
    val probleme: String? = null,
) {
    fun statut(a: AlerteFinance): String? = statuts[a.cle]

    /** Alertes à montrer en premier : ni vues ni ignorées, les plus récentes d'abord. */
    val nonLues: List<AlerteFinance>
        get() = analyse?.alertes.orEmpty().filter { statut(it) == null }.sortedByDescending { it.date.orEmpty() }

    val versionTropRecente: Boolean get() = (analyse?.schemaVersion ?: 0) > SCHEMA_ANALYSE
}

// ---------------------------------------------------------------------------
// Synchronisation avec Drive
// ---------------------------------------------------------------------------

/**
 * Dossier « Finance » du Drive (dans « Tableau de bord ») : relevés déposés par l'appli,
 * analyse.json écrit par Claude, alertes_etat.json écrit par l'appli.
 * L'analyse (données bancaires) est gardée chiffrée sur le téléphone.
 */
class DepotAnalyse(context: Context, private val coffre: Coffre) {

    private val prefs = context.getSharedPreferences("tdb_analyse", Context.MODE_PRIVATE)

    private val _etat = MutableStateFlow(EtatAnalyse())
    val etat: StateFlow<EtatAnalyse> = _etat.asStateFlow()

    init {
        val analyse = coffre.lire(CLE_ANALYSE)?.let { lireAnalyse(it).getOrNull() }
        val statuts = prefs.getString(CLE_STATUTS, null)
            ?.let { runCatching { JsonTdb.decodeFromString(EtatAlertes.serializer(), it) }.getOrNull() }
            ?.alertes.orEmpty().associate { it.id to it.statut }
        _etat.value = EtatAnalyse(analyse, statuts, prefs.getString(CLE_PROBLEME, null))
    }

    // ---------- Dossiers ----------

    private suspend fun sousDossier(api: GoogleApi, parent: String, nom: String, creer: Boolean): String? =
        api.listerDrive(
            "'$parent' in parents and name = '$nom' and mimeType = 'application/vnd.google-apps.folder' and trashed = false",
        ).firstOrNull()?.id ?: if (creer) api.creerDossier(parent, nom) else null

    suspend fun dossierFinance(api: GoogleApi, creer: Boolean): String? {
        prefs.getString(CLE_DOSSIER, null)?.let { return it }
        if (Config.DOSSIER_TABLEAU_DE_BORD.isEmpty()) return null
        val id = sousDossier(api, Config.DOSSIER_TABLEAU_DE_BORD, NOM_DOSSIER, creer) ?: return null
        prefs.edit().putString(CLE_DOSSIER, id).apply()
        return id
    }

    suspend fun dossierReleves(api: GoogleApi, creer: Boolean): String? {
        prefs.getString(CLE_RELEVES, null)?.let { return it }
        val finance = dossierFinance(api, creer) ?: return null
        val id = sousDossier(api, finance, NOM_RELEVES, creer) ?: return null
        prefs.edit().putString(CLE_RELEVES, id).apply()
        return id
    }

    private fun oublierDossiers() {
        prefs.edit().remove(CLE_DOSSIER).remove(CLE_RELEVES).remove(CLE_ID_ETAT).apply()
    }

    // ---------- Lecture de l'analyse ----------

    suspend fun synchroniser(api: GoogleApi) {
        val dossier = try {
            dossierFinance(api, creer = false)
        } catch (e: ErreurApi) {
            if (e.code == 404) oublierDossiers()
            throw e
        } ?: return
        val fichier: DriveFichier = api.listerDrive(
            "'$dossier' in parents and name = '$FICHIER_ANALYSE' and trashed = false",
            "modifiedTime desc",
        ).firstOrNull() ?: return envoyerStatuts(api, dossier)
        val cle = fichier.id + "#" + fichier.modifiedTime.orEmpty()
        if (prefs.getString(CLE_FICHIER, null) != cle) {
            val texte = api.telechargerTexte(fichier.id)
            val lecture = lireAnalyse(texte)
            if (lecture.isSuccess) {
                coffre.ecrire(CLE_ANALYSE, texte)
                prefs.edit().putString(CLE_FICHIER, cle).remove(CLE_PROBLEME).apply()
                _etat.value = _etat.value.copy(analyse = lecture.getOrNull(), probleme = null)
            } else {
                // Fichier mal formé : on garde l'ancienne analyse et on le dit.
                val raison = "analyse.json illisible, l'analyse précédente est gardée (" +
                    (lecture.exceptionOrNull()?.message ?: "format inattendu").lineSequence().first().take(120) + ")"
                prefs.edit().putString(CLE_PROBLEME, raison).apply()
                _etat.value = _etat.value.copy(probleme = raison)
            }
        }
        envoyerStatuts(api, dossier)
    }

    // ---------- Alertes vues / ignorées ----------

    fun marquer(a: AlerteFinance, statut: String?) {
        val statuts = _etat.value.statuts.toMutableMap()
        if (statut == null) statuts.remove(a.cle) else statuts[a.cle] = statut
        enregistrerStatuts(statuts)
    }

    fun toutMarquerVu() {
        val statuts = _etat.value.statuts.toMutableMap()
        _etat.value.nonLues.forEach { statuts[it.cle] = StatutsAlerte.VUE }
        enregistrerStatuts(statuts)
    }

    private fun enregistrerStatuts(statuts: Map<String, String>) {
        val anciens = JsonTdb.decodeFromString(EtatAlertes.serializer(), prefs.getString(CLE_STATUTS, null) ?: "{}")
            .alertes.associateBy { it.id }
        val aujourdhui = LocalDate.now().toString()
        val etat = EtatAlertes(statuts.map { (id, s) -> anciens[id]?.takeIf { it.statut == s } ?: StatutAlerte(id, s, aujourdhui) })
        prefs.edit().putString(CLE_STATUTS, JsonTdb.encodeToString(EtatAlertes.serializer(), etat)).putBoolean(CLE_SALE, true).apply()
        _etat.value = _etat.value.copy(statuts = statuts)
    }

    private val verrouEnvoi = Mutex()

    private suspend fun envoyerStatuts(api: GoogleApi, dossier: String) = verrouEnvoi.withLock {
        if (!prefs.getBoolean(CLE_SALE, false)) return@withLock
        // Drapeau baissé avant la lecture : une alerte lue pendant l'envoi le relève et part au suivant.
        prefs.edit().putBoolean(CLE_SALE, false).commit()
        try {
            val contenu = prefs.getString(CLE_STATUTS, null) ?: return@withLock
            val id = ecrireJsonAppli(api, dossier, FICHIER_ETAT, prefs.getString(CLE_ID_ETAT, null), contenu)
            prefs.edit().putString(CLE_ID_ETAT, id).apply()
        } catch (e: Throwable) {
            prefs.edit().putBoolean(CLE_SALE, true).apply()
            throw e
        }
    }

    // ---------- Import des relevés ----------

    /** Dépose les relevés (et leurs métadonnées) dans Finance/Relevés. Renvoie le nombre envoyés. */
    suspend fun importer(api: GoogleApi, releves: List<ReleveAImporter>): Int {
        val dossier = dossierReleves(api, creer = true) ?: return 0
        val existants = api.listerDrive("'$dossier' in parents and trashed = false").map { it.name }.toMutableSet()
        var n = 0
        for (r in releves) {
            val nom = Releves.nomLibre(Releves.nomDrive(r), existants)
            existants += nom
            api.deposer(dossier, nom, r.mime, r.fichier, "Relevé ${r.banque} ${r.periode} importé depuis l'appli")
            api.creerJson(dossier, "$nom.meta.json", Releves.metadonnees(r, nom))
            r.fichier.delete()
            n++
        }
        return n
    }

    companion object {
        const val NOM_DOSSIER = "Finance"
        const val NOM_RELEVES = "Relevés"
        const val FICHIER_ANALYSE = "analyse.json"
        const val FICHIER_ETAT = "alertes_etat.json"
        private const val CLE_ANALYSE = "analyse_finance"
        private const val CLE_FICHIER = "fichier"
        private const val CLE_PROBLEME = "probleme"
        private const val CLE_STATUTS = "statuts"
        private const val CLE_SALE = "statuts_a_envoyer"
        private const val CLE_DOSSIER = "dossier_finance"
        private const val CLE_RELEVES = "dossier_releves"
        private const val CLE_ID_ETAT = "id_alertes_etat"
    }
}

// ---------------------------------------------------------------------------
// Relevés à importer
// ---------------------------------------------------------------------------

data class ReleveAImporter(
    val fichier: File,
    val nomOrigine: String,
    val mime: String,
    val format: String,
    val banque: String,
    val compte: String,
    /** AAAA-MM */
    val periode: String,
)

/** Fichier refusé à l'import, avec la raison. */
data class ReleveRefuse(val nom: String, val raison: String)

object Releves {
    /** Extension → format. */
    val FORMATS = mapOf(
        "csv" to "CSV", "pdf" to "PDF", "xls" to "Excel", "xlsx" to "Excel",
        "ofx" to "OFX", "qfx" to "OFX", "qif" to "QIF",
    )

    const val TAILLE_MAX = 20L * 1024 * 1024

    /** Types proposés par le sélecteur de fichiers (l'extension est revérifiée ensuite). */
    val TYPES_SELECTEUR = arrayOf(
        "text/csv", "text/comma-separated-values", "text/plain", "application/pdf",
        "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/x-ofx", "application/vnd.intu.qfx", "application/x-qif", "application/octet-stream",
    )

    private val BANQUES = linkedMapOf(
        "boursorama" to "Boursorama", "boursobank" to "BoursoBank", "fortuneo" to "Fortuneo", "hellobank" to "Hello bank",
        "bnp" to "BNP Paribas", "societegenerale" to "Société Générale", "creditagricole" to "Crédit Agricole",
        "creditmutuel" to "Crédit Mutuel", "caissedepargne" to "Caisse d'Épargne", "banquepopulaire" to "Banque Populaire",
        "banquepostale" to "La Banque Postale", "labanquepostale" to "La Banque Postale", "lcl" to "LCL", "cic" to "CIC",
        "ing" to "ING", "revolut" to "Revolut", "n26" to "N26", "monabanq" to "Monabanq", "qonto" to "Qonto",
        "shine" to "Shine", "orangebank" to "Orange Bank", "axa" to "AXA Banque", "hsbc" to "HSBC", "bforbank" to "BforBank",
        "nickel" to "Nickel", "lydia" to "Lydia", "sumeria" to "Sumeria", "paypal" to "PayPal",
    )

    private val MOIS = listOf(
        "janvier", "fevrier", "mars", "avril", "mai", "juin", "juillet", "aout", "septembre", "octobre", "novembre", "decembre",
    )

    fun extension(nom: String): String = nom.substringAfterLast('.', "").lowercase()

    /** Raison du refus, ou null si le fichier est accepté. */
    fun refus(nom: String, taille: Long): String? = when {
        extension(nom) !in FORMATS -> "format non pris en charge (CSV, PDF, Excel, OFX ou QIF)"
        taille <= 0 -> "fichier vide"
        taille > TAILLE_MAX -> "fichier trop gros (20 Mo au plus)"
        else -> null
    }

    private fun simplifier(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    /** Banque reconnue dans le nom du fichier, sinon « Banque ». */
    fun devinerBanque(nom: String): String {
        val s = simplifier(nom).replace(Regex("[^a-z0-9]"), "")
        val mots = simplifier(nom).split(Regex("[^a-z0-9]+")).toSet()
        return BANQUES.entries.firstOrNull { (cle, _) ->
            if (cle.length <= 3) cle in mots else s.contains(cle)
        }?.value ?: "Banque"
    }

    /** Mois couvert (AAAA-MM) lu dans le nom, sinon le mois précédent. */
    fun devinerPeriode(nom: String, aujourdhui: LocalDate = LocalDate.now()): String {
        val s = simplifier(nom)
        Regex("(20\\d\\d)[-_. ]?(0[1-9]|1[0-2])(?!\\d)").find(s)?.let { return "${it.groupValues[1]}-${it.groupValues[2]}" }
        Regex("(?<!\\d)(0[1-9]|1[0-2])[-_. ](20\\d\\d)").find(s)?.let { return "${it.groupValues[2]}-${it.groupValues[1]}" }
        MOIS.forEachIndexed { i, m ->
            Regex("$m[-_. ]?(20\\d\\d)").find(s)?.let { return "${it.groupValues[1]}-" + String.format(java.util.Locale.ROOT, "%02d", i + 1) }
        }
        return YearMonth.from(aujourdhui).minusMonths(1).toString()
    }

    fun preparer(fichier: File, nomOrigine: String, mime: String, aujourdhui: LocalDate = LocalDate.now()) = ReleveAImporter(
        fichier = fichier,
        nomOrigine = nomOrigine,
        mime = mime,
        format = FORMATS[extension(nomOrigine)] ?: "?",
        banque = devinerBanque(nomOrigine),
        compte = "",
        periode = devinerPeriode(nomOrigine, aujourdhui),
    )

    /** banque_AAAA-MM.ext (banque en minuscules, sans accents ni espaces). */
    fun nomDrive(r: ReleveAImporter): String {
        val banque = simplifier(r.banque).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "banque" }
        val compte = simplifier(r.compte).replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return banque + (if (compte.isNotEmpty()) "-$compte" else "") + "_" + r.periode + "." + extension(r.nomOrigine)
    }

    /** Ajoute « _2 », « _3 »… si le nom est déjà pris. */
    fun nomLibre(nom: String, pris: Set<String>): String {
        if (nom !in pris) return nom
        val base = nom.substringBeforeLast('.')
        val ext = nom.substringAfterLast('.', "")
        return (2..999).map { "${base}_$it.$ext" }.first { it !in pris }
    }

    fun metadonnees(r: ReleveAImporter, nomDrive: String): String = JsonTdb.encodeToString(
        MetaReleve.serializer(),
        MetaReleve(r.banque, r.compte.ifBlank { null }, r.periode, r.format, nomDrive, r.nomOrigine, LocalDate.now().toString()),
    )
}

@Serializable
data class MetaReleve(
    val banque: String,
    val compte: String? = null,
    val periode: String,
    val format: String,
    val fichier: String,
    @SerialName("nom_origine") val nomOrigine: String,
    @SerialName("importe_le") val importeLe: String,
)
