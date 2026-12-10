package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.time.LocalDate

// ---------------------------------------------------------------------------
// Factures par contrat : Tableau de bord/Finance/factures.json, écrit par Claude au tri du matin
// (un bloc = un contrat : électricité, eau, chaque assurance, internet, crédit…), lu par l'appli.
// ---------------------------------------------------------------------------

@Serializable
data class FichierFactures(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("genere_le") val genereLe: String? = null,
    /** Vrai une fois les 12 derniers mois de factures retrouvés (archivage). */
    @SerialName("inventaire_fait") val inventaireFait: Boolean = false,
    val blocs: List<BlocFacture> = emptyList(),
    @SerialName("documents_traites") val documentsTraites: List<DocTraite> = emptyList(),
)

@Serializable
data class BlocFacture(
    /** Stable : « <categorie>-<fournisseur>[-<objet>] ». */
    val id: String,
    val categorie: String = "autre",
    /** Libellé affiché (« Assurance auto — Clio ») ; sinon le nom de la catégorie. */
    val nom: String? = null,
    val fournisseur: String = "",
    val contrat: LienContrat? = null,
    @SerialName("montant_mensuel") val montantMensuel: Double? = null,
    @SerialName("montant_annuel") val montantAnnuel: Double? = null,
    /** mensuel | bimestriel | trimestriel | semestriel | annuel | ponctuel */
    val frequence: String? = null,
    @SerialName("mode_paiement") val modePaiement: String? = null,
    @SerialName("prochaine_echeance") val prochaineEcheance: String? = null,
    @SerialName("resiliation_avant") val resiliationAvant: String? = null,
    val factures: List<Facture> = emptyList(),
    val hausse: HausseFacture? = null,
    val note: String? = null,
    /** actif | resilie | a_verifier */
    val statut: String = "actif",
    /** Eau (et énergies au compteur) : prix TTC de l'unité facturée (€/m³), relevé sur la dernière facture. */
    @SerialName("prix_unitaire") val prixUnitaire: Double? = null,
    /** Part fixe annuelle TTC (abonnement), relevée sur la dernière facture. */
    @SerialName("abonnement_annuel") val abonnementAnnuel: Double? = null,
)

@Serializable
data class LienContrat(
    /** Id du contrat dans suivi.json. */
    @SerialName("suivi_id") val suiviId: String? = null,
    val titre: String? = null,
    @SerialName("drive_id") val driveId: String? = null,
    val debut: String? = null,
    /** Claude n'a pas retrouvé le contrat lui-même. */
    val introuvable: Boolean = false,
)

@Serializable
data class Facture(
    val id: String,
    val date: String? = null,
    val periode: String? = null,
    val montant: Double? = null,
    /** facture | echeancier | avis_echeance | regularisation | contrat | avenant | resiliation */
    val type: String = "facture",
    @SerialName("drive_id") val driveId: String? = null,
    val titre: String? = null,
    /** Index du compteur relevé sur la facture (m³ pour l'eau). */
    @SerialName("index_compteur") val indexCompteur: Double? = null,
    /** Date du relevé de cet index (AAAA-MM-JJ) ; à défaut, [date]. */
    @SerialName("date_releve") val dateReleve: String? = null,
    /** Quantité facturée sur la période (m³ pour l'eau). */
    val quantite: Double? = null,
)

@Serializable
data class HausseFacture(
    val ancien: Double? = null,
    val nouveau: Double? = null,
    val depuis: String? = null,
    val pourcentage: Double? = null,
)

@Serializable
data class DocTraite(val id: String, val bloc: String? = null)

/** Catégories de contrats, rangées par famille (l'ordre d'affichage). */
enum class CategorieFacture(val cle: String, val nom: String, val famille: String, val emoji: String) {
    ELECTRICITE("electricite", "Électricité", "Énergie et eau", "⚡"),
    GAZ("gaz", "Gaz", "Énergie et eau", "🔥"),
    CHAUFFAGE("chauffage", "Fioul, bois, granulés", "Énergie et eau", "🪵"),
    EAU("eau", "Eau", "Énergie et eau", "💧"),
    INTERNET("internet", "Internet et télévision", "Télécom", "🌐"),
    MOBILE("mobile", "Mobile", "Télécom", "📱"),
    ASSURANCE_HABITATION("assurance_habitation", "Assurance habitation", "Assurances", "🏠"),
    ASSURANCE_AUTO("assurance_auto", "Assurance auto", "Assurances", "🚗"),
    ASSURANCE_MOTO("assurance_moto", "Assurance moto", "Assurances", "🏍️"),
    MUTUELLE("mutuelle", "Mutuelle santé", "Assurances", "🩺"),
    ASSURANCE_EMPRUNTEUR("assurance_emprunteur", "Assurance emprunteur", "Assurances", "🏦"),
    PREVOYANCE("prevoyance", "Prévoyance, décès", "Assurances", "🛡️"),
    ASSURANCE_SCOLAIRE("assurance_scolaire", "Assurance scolaire", "Assurances", "🎒"),
    PROTECTION_JURIDIQUE("protection_juridique", "Protection juridique", "Assurances", "⚖️"),
    ASSURANCE_ANIMAUX("assurance_animaux", "Assurance animaux", "Assurances", "🐾"),
    GARANTIE("garantie", "Garantie d'appareil", "Assurances", "🧰"),
    ASSURANCE_AUTRE("assurance_autre", "Autre assurance", "Assurances", "📑"),
    LOYER("loyer", "Loyer", "Logement et crédits", "🔑"),
    CHARGES("charges", "Charges, copropriété", "Logement et crédits", "🏢"),
    CREDIT_IMMOBILIER("credit_immobilier", "Crédit immobilier", "Logement et crédits", "🏡"),
    CREDIT("credit", "Crédit, location (LOA)", "Logement et crédits", "💳"),
    IMPOTS_LOCAUX("impots_locaux", "Taxe foncière, impôts locaux", "Logement et crédits", "🏛️"),
    ENTRETIEN("entretien", "Entretien, alarme, services", "Logement et crédits", "🔧"),
    STREAMING("streaming", "Vidéo, musique", "Abonnements", "🎬"),
    PRESSE("presse", "Presse, livres", "Abonnements", "📰"),
    SPORT("sport", "Sport, loisirs", "Abonnements", "🏋️"),
    TRANSPORT("transport", "Transports", "Abonnements", "🚆"),
    LOGICIEL("logiciel", "Logiciels, stockage", "Abonnements", "💻"),
    ABONNEMENT("abonnement", "Autre abonnement", "Abonnements", "🔁"),
    BANQUE("banque", "Banque, cartes", "Autres", "🏦"),
    AUTRE("autre", "Autre contrat", "Autres", "📄"),
    ;

    companion object {
        fun de(cle: String) = entries.firstOrNull { it.cle == cle } ?: AUTRE
        val FAMILLES = entries.map { it.famille }.distinct()
    }
}

/** Montants d'un bloc ramenés au mois et à l'année ; [estime] si l'un est déduit de l'autre ou de la dernière facture. */
data class MontantsBloc(val mensuel: Double?, val annuel: Double?, val estime: Boolean)

object Factures {
    /** Nombre d'échéances par an selon la fréquence. */
    fun parAn(frequence: String?): Int? = when (frequence) {
        "mensuel" -> 12; "bimestriel" -> 6; "trimestriel" -> 4; "semestriel" -> 2; "annuel" -> 1; else -> null
    }

    fun montants(b: BlocFacture): MontantsBloc {
        val m = b.montantMensuel
        val a = b.montantAnnuel
        if (m != null && a != null) return MontantsBloc(m, a, false)
        if (m != null) return MontantsBloc(m, m * 12, true)
        if (a != null) return MontantsBloc(a / 12, a, true)
        // Sinon : la dernière facture ou échéance × sa fréquence.
        val n = parAn(b.frequence) ?: return MontantsBloc(null, null, false)
        val derniere = b.factures.filter { it.montant != null && it.type in setOf("facture", "echeancier", "avis_echeance") }
            .maxByOrNull { it.date.orEmpty() }?.montant ?: return MontantsBloc(null, null, false)
        return MontantsBloc(derniere * n / 12, derniere * n, true)
    }

    fun nom(b: BlocFacture) = b.nom?.takeIf { it.isNotBlank() } ?: CategorieFacture.de(b.categorie).nom

    /**
     * Blocs à afficher : sans les masqués, corrections de l'utilisateur appliquées (factures déplacées) en attendant
     * que Claude les reprenne, rangés par famille puis du plus cher au moins cher ; les résiliés à la fin.
     */
    fun visibles(f: FichierFactures?, masques: Set<String>, corrections: Map<String, String>): List<BlocFacture> {
        if (f == null) return emptyList()
        var blocs = f.blocs
        // Une facture déplacée par l'utilisateur : retirée de son bloc, ajoutée au bloc choisi (s'il existe).
        corrections.forEach { (factureId, vers) ->
            val facture = blocs.firstNotNullOfOrNull { b -> b.factures.firstOrNull { it.id == factureId } } ?: return@forEach
            if (blocs.none { it.id == vers }) return@forEach
            blocs = blocs.map { b ->
                when (b.id) {
                    vers -> if (b.factures.any { it.id == factureId }) b else b.copy(factures = (b.factures + facture).sortedByDescending { it.date.orEmpty() })
                    else -> b.copy(factures = b.factures.filter { it.id != factureId })
                }
            }
        }
        val ordre = CategorieFacture.entries.associate { it.cle to it.ordinal }
        return blocs.filter { it.id !in masques }
            .sortedWith(
                compareBy<BlocFacture>({ it.statut == "resilie" }, { ordre[it.categorie] ?: Int.MAX_VALUE })
                    .thenByDescending { montants(it).mensuel ?: 0.0 },
            )
    }

    data class Total(val mensuel: Double, val annuel: Double, val contrats: Int, val hausses: Int, val sansMontant: Int)

    fun total(blocs: List<BlocFacture>): Total {
        val actifs = blocs.filter { it.statut != "resilie" }
        val m = actifs.map { montants(it) }
        return Total(
            mensuel = m.sumOf { it.mensuel ?: 0.0 },
            annuel = m.sumOf { it.annuel ?: 0.0 },
            contrats = actifs.size,
            hausses = actifs.count { it.hausse?.nouveau != null },
            sansMontant = m.count { it.mensuel == null },
        )
    }

    /** Date limite de résiliation proche (45 jours) : celle du bloc, sinon celle du contrat dans le suivi. */
    fun resiliationProche(b: BlocFacture, suivi: List<Contrat>, aujourdhui: LocalDate = LocalDate.now()): String? {
        val date = b.resiliationAvant ?: suivi.firstOrNull { it.id == b.contrat?.suiviId }?.resiliationAvant ?: return null
        val d = runCatching { LocalDate.parse(date.take(10)) }.getOrNull() ?: return null
        return date.takeIf { !d.isBefore(aujourdhui) && !d.isAfter(aujourdhui.plusDays(45)) }
    }

    fun lire(json: String): Result<FichierFactures> = runCatching { JsonTdb.decodeFromString(FichierFactures.serializer(), json) }
}

/** Réglages de l'onglet Factures (réglables aussi par Claude, reglages.json section « factures »). */
@Serializable
data class ReglagesFactures(
    /** Ancien volet en haut de Finance : lu pour les anciens fichiers, sans effet depuis l'onglet Factures. */
    val afficher: Boolean = true,
    /** Idem : sans effet. */
    val replie: Boolean = false,
    @SerialName("blocs_masques") val blocsMasques: List<String> = emptyList(),
)

data class EtatFactures(
    val fichier: FichierFactures? = null,
    val reglages: ReglagesFactures = ReglagesFactures(),
    /** Facture → bloc choisi par l'utilisateur, en attendant que Claude reprenne la correction. */
    val corrections: Map<String, String> = emptyMap(),
    val probleme: String? = null,
) {
    val blocs get() = Factures.visibles(fichier, reglages.blocsMasques.toSet(), corrections)
}

class DepotFactures(context: Context, private val coffre: Coffre, private val finance: DepotAnalyse) {

    private val prefs = context.getSharedPreferences("tdb_factures", Context.MODE_PRIVATE)

    private val _etat = MutableStateFlow(EtatFactures())
    val etat: StateFlow<EtatFactures> = _etat.asStateFlow()

    private val mapCorrections = MapSerializer(String.serializer(), String.serializer())

    init {
        _etat.value = EtatFactures(
            fichier = coffre.lire(CLE_FICHIER_LU)?.let { Factures.lire(it).getOrNull() },
            reglages = prefs.getString(CLE_REGLAGES, null)?.let { runCatching { JsonTdb.decodeFromString(ReglagesFactures.serializer(), it) }.getOrNull() }
                ?: ReglagesFactures(),
            corrections = prefs.getString(CLE_CORRECTIONS, null)?.let { runCatching { JsonTdb.decodeFromString(mapCorrections, it) }.getOrNull() }
                ?: emptyMap(),
            probleme = prefs.getString(CLE_PROBLEME, null),
        )
    }

    suspend fun synchroniser(api: GoogleApi) {
        val dossier = finance.dossierFinance(api, creer = false) ?: return
        val f = api.listerDrive("'$dossier' in parents and name = '$FICHIER' and trashed = false", "modifiedTime desc").firstOrNull() ?: return
        val cle = f.id + "#" + f.modifiedTime.orEmpty()
        if (prefs.getString(CLE_VERSION, null) == cle) return
        val texte = api.telechargerTexte(f.id)
        val lu = Factures.lire(texte)
        if (lu.isSuccess) {
            val fichier = lu.getOrThrow()
            coffre.ecrire(CLE_FICHIER_LU, texte)
            // Corrections reprises par Claude (la facture est dans le bloc choisi) : plus besoin de les appliquer ici.
            val restantes = _etat.value.corrections.filter { (facture, vers) ->
                fichier.blocs.firstOrNull { it.id == vers }?.factures?.any { it.id == facture } != true
            }
            prefs.edit().putString(CLE_VERSION, cle).remove(CLE_PROBLEME)
                .putString(CLE_CORRECTIONS, JsonTdb.encodeToString(mapCorrections, restantes)).apply()
            _etat.value = _etat.value.copy(fichier = fichier, probleme = null, corrections = restantes)
        } else {
            val raison = "factures.json illisible, les blocs précédents sont gardés (" +
                (lu.exceptionOrNull()?.message ?: "format inattendu").lineSequence().first().take(120) + ")"
            prefs.edit().putString(CLE_PROBLEME, raison).apply()
            _etat.value = _etat.value.copy(probleme = raison)
        }
    }

    fun changerReglages(r: ReglagesFactures) {
        prefs.edit().putString(CLE_REGLAGES, JsonTdb.encodeToString(ReglagesFactures.serializer(), r)).apply()
        _etat.value = _etat.value.copy(reglages = r)
    }


    fun masquer(blocId: String) = changerReglages(_etat.value.reglages.let { it.copy(blocsMasques = (it.blocsMasques + blocId).distinct()) })

    /** Facture rangée dans le mauvais bloc : déplacée tout de suite dans l'appli ; Claude la reprend au tri suivant. */
    fun corriger(factureId: String, versBloc: String) {
        val c = _etat.value.corrections + (factureId to versBloc)
        prefs.edit().putString(CLE_CORRECTIONS, JsonTdb.encodeToString(mapCorrections, c)).apply()
        _etat.value = _etat.value.copy(corrections = c)
    }

    companion object {
        const val FICHIER = "factures.json"
        /** Note de retours.json qui porte une correction (lue par Claude). */
        const val PREFIXE_CORRECTION = "classer dans : "
        private const val CLE_FICHIER_LU = "factures"
        private const val CLE_VERSION = "fichier"
        private const val CLE_PROBLEME = "probleme"
        private const val CLE_REGLAGES = "reglages"
        private const val CLE_CORRECTIONS = "corrections"
    }
}
