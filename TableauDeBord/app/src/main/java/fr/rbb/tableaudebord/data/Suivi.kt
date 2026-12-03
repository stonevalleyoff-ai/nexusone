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
import java.time.LocalDate
import java.time.temporal.ChronoUnit

// ---------------------------------------------------------------------------
// Tableau de bord/suivi.json, écrit par Claude (tri du matin et archivage du dimanche)
// ---------------------------------------------------------------------------

const val SCHEMA_SUIVI = 1

@Serializable
data class SuiviAdmin(
    @SerialName("schema_version") val schemaVersion: Int = SCHEMA_SUIVI,
    @SerialName("genere_le") val genereLe: String? = null,
    val contrats: List<Contrat> = emptyList(),
    val papiers: List<Papier> = emptyList(),
    val ordonnances: List<Ordonnance> = emptyList(),
    val remboursements: List<Remboursement> = emptyList(),
    val retours: List<RetourColis> = emptyList(),
    val resiliations: List<Resiliation> = emptyList(),
)

@Serializable
data class Hausse(val ancien: Double? = null, val nouveau: Double? = null, val depuis: String? = null)

@Serializable
data class Contrat(
    val id: String,
    val organisme: String,
    val type: String? = null,
    val objet: String? = null,
    val montant: Double? = null,
    val frequence: String? = null,
    /** Prochaine échéance ou date anniversaire. */
    @SerialName("date_echeance") val dateEcheance: String? = null,
    val tacite: Boolean? = null,
    @SerialName("preavis_jours") val preavisJours: Int? = null,
    /** Dernier jour pour résilier avant la reconduction. */
    @SerialName("resiliation_avant") val resiliationAvant: String? = null,
    @SerialName("resiliable_a_tout_moment") val resiliableATousMoment: Boolean? = null,
    val hausse: Hausse? = null,
    val documents: List<String> = emptyList(),
    val statut: String = "actif",
)

@Serializable
data class Papier(
    val id: String,
    val type: String,
    val titulaire: String? = null,
    @SerialName("expire_le") val expireLe: String? = null,
    /** Date à laquelle lancer la démarche (délais de la mairie, de l'ANTS…). */
    @SerialName("prevoir_le") val prevoirLe: String? = null,
    val conseil: String? = null,
    val document: String? = null,
)

@Serializable
data class Ordonnance(
    val id: String,
    val medecin: String? = null,
    val date: String? = null,
    @SerialName("renouveler_le") val renouvelerLe: String? = null,
    val objet: String? = null,
)

@Serializable
data class Remboursement(
    val id: String,
    val acte: String,
    @SerialName("date_acte") val dateActe: String? = null,
    val montant: Double? = null,
    /** attendu | recu | en_retard */
    val statut: String = "attendu",
    @SerialName("verifier_le") val verifierLe: String? = null,
    val detail: String? = null,
)

@Serializable
data class RemboursementColis(val montant: Double? = null, val statut: String = "attendu", val depuis: String? = null)

@Serializable
data class RetourColis(
    val id: String,
    val marchand: String,
    val objet: String? = null,
    @SerialName("livre_le") val livreLe: String? = null,
    @SerialName("retour_avant") val retourAvant: String? = null,
    val remboursement: RemboursementColis? = null,
)

@Serializable
data class Resiliation(
    /** Id de la demande faite dans l'appli. */
    val id: String,
    val organisme: String,
    /** La cible de la demande (id du contrat ou libellé du prélèvement), recopiée par Claude. */
    val cible: String? = null,
    /** brouillon | impossible */
    val statut: String = "brouillon",
    val destinataire: String? = null,
    val objet: String? = null,
    val note: String? = null,
    @SerialName("cree_le") val creeLe: String? = null,
)

/** Tableau de bord/demandes.json, écrit par l'appli : éléments réglés, demandes de résiliation. */
@Serializable
data class Demandes(
    val etats: List<EtatSuivi> = emptyList(),
    val resiliations: List<DemandeResiliation> = emptyList(),
)

@Serializable
data class EtatSuivi(val id: String, val statut: String, val le: String)

@Serializable
data class DemandeResiliation(
    val id: String,
    /** Id du contrat, ou libellé du prélèvement. */
    val cible: String,
    val organisme: String,
    val motif: String? = null,
    val le: String,
)

fun lireSuivi(json: String): Result<SuiviAdmin> = runCatching { JsonTdb.decodeFromString(SuiviAdmin.serializer(), json) }

// ---------------------------------------------------------------------------
// Rappels : ce qu'il faut anticiper, d'après les dates
// ---------------------------------------------------------------------------

enum class Categorie(val icone: String, val nom: String) {
    CONTRAT("📑", "Contrat"),
    PAPIER("🪪", "Papiers"),
    ORDONNANCE("💊", "Ordonnance"),
    REMBOURSEMENT("🏥", "Remboursement"),
    RETOUR("📦", "Retour"),
    RESILIATION("✉️", "Résiliation"),
}

data class RappelSuivi(
    /** Id de l'élément dans suivi.json (aussi celui du rappel). */
    val id: String,
    val categorie: Categorie,
    val titre: String,
    val detail: String,
    /** Date de la limite (AAAA-MM-JJ), ou null si c'est déjà le moment. */
    val date: String?,
    /** Clé de notification : pour un contrat, l'id + l'échéance (l'échéance de l'an prochain sera notifiée aussi). */
    val cleNotif: String = id,
)

/**
 * Un contrat marqué « fait » ou « ignoré » ne l'est que pour son échéance en cours : marqué plus de 31 jours avant
 * la date limite (donc pour l'échéance d'une année précédente), il est de nouveau rappelé.
 */
fun contratRegle(c: Contrat, regles: Set<String>, reglesLe: Map<String, String>): Boolean {
    if (c.id !in regles) return false
    val le = reglesLe[c.id]?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return true
    val limite = c.resiliationAvant?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return true
    return !le.isBefore(limite.minusDays(31))
}

private fun jours(aujourdhui: LocalDate, iso: String?): Long? =
    iso?.let { runCatching { ChronoUnit.DAYS.between(aujourdhui, LocalDate.parse(it.take(10))) }.getOrNull() }

private val euros = java.text.NumberFormat.getCurrencyInstance(java.util.Locale.FRANCE)

/**
 * Éléments qui demandent d'agir bientôt, hors ceux marqués faits ou ignorés :
 * résiliation possible dans 30 jours, papier à renouveler (date « prévoir » atteinte ou expiration dans 60 jours),
 * ordonnance dans 7 jours, retour de colis dans 3 jours, remboursement en retard, brouillon de résiliation prêt.
 */
fun rappels(
    s: SuiviAdmin?,
    regles: Set<String>,
    aujourdhui: LocalDate = LocalDate.now(),
    /** id → date (AAAA-MM-JJ) où l'élément a été marqué ; sert aux contrats, qui reviennent chaque année. */
    reglesLe: Map<String, String> = emptyMap(),
): List<RappelSuivi> {
    if (s == null) return emptyList()
    val r = mutableListOf<RappelSuivi>()
    s.contrats.filter { it.statut == "actif" && !contratRegle(it, regles, reglesLe) }.forEach { c ->
        val n = jours(aujourdhui, c.resiliationAvant)
        if (n != null && n in 0..30) {
            r += RappelSuivi(
                c.id, Categorie.CONTRAT,
                "Résilier ou garder : ${c.objet ?: c.organisme}",
                listOfNotNull(
                    "à décider avant le ${jourEnClair(c.resiliationAvant)}",
                    c.montant?.let { euros.format(it) + (c.frequence?.let { f -> " ($f)" } ?: "") },
                    c.hausse?.nouveau?.let { "en hausse" },
                ).joinToString(" · "),
                c.resiliationAvant,
                cleNotif = c.id + "@" + c.resiliationAvant,
            )
        }
    }
    s.papiers.filter { it.id !in regles }.forEach { p ->
        val expire = jours(aujourdhui, p.expireLe)
        val prevoir = jours(aujourdhui, p.prevoirLe)
        if ((prevoir != null && prevoir <= 0) || (expire != null && expire <= 60)) {
            r += RappelSuivi(
                p.id, Categorie.PAPIER,
                "Renouveler : ${p.type}" + (p.titulaire?.let { " ($it)" } ?: ""),
                listOfNotNull(
                    p.expireLe?.let { if ((expire ?: 0) < 0) "expiré depuis le $it" else "expire le $it" },
                    p.conseil,
                ).joinToString(" · "),
                p.expireLe,
            )
        }
    }
    s.ordonnances.filter { it.id !in regles }.forEach { o ->
        val n = jours(aujourdhui, o.renouvelerLe)
        if (n != null && n <= 7) {
            r += RappelSuivi(
                o.id, Categorie.ORDONNANCE,
                "Renouveler l'ordonnance" + (o.medecin?.let { " ($it)" } ?: ""),
                listOfNotNull(o.objet, "avant le ${jourEnClair(o.renouvelerLe)}").joinToString(" · "),
                o.renouvelerLe,
            )
        }
    }
    s.remboursements.filter { it.id !in regles && it.statut == "en_retard" }.forEach { b ->
        r += RappelSuivi(
            b.id, Categorie.REMBOURSEMENT,
            "Remboursement non reçu : ${b.acte}",
            listOfNotNull(b.dateActe?.let { "acte du $it" }, b.montant?.let { euros.format(it) }, b.detail).joinToString(" · "),
            null,
        )
    }
    s.retours.filter { it.id !in regles }.forEach { t ->
        val n = jours(aujourdhui, t.retourAvant)
        if (n != null && n in 0..3) {
            r += RappelSuivi(
                t.id, Categorie.RETOUR,
                "Dernier délai de retour : ${t.marchand}",
                listOfNotNull(t.objet, "avant le ${jourEnClair(t.retourAvant)}").joinToString(" · "),
                t.retourAvant,
            )
        }
        if (t.remboursement?.statut == "en_retard") {
            r += RappelSuivi(
                t.id + "-remb", Categorie.REMBOURSEMENT,
                "Remboursement de retour non reçu : ${t.marchand}",
                listOfNotNull(t.objet, t.remboursement.montant?.let { euros.format(it) }).joinToString(" · "),
                null,
            )
        }
    }
    s.resiliations.filter { it.id !in regles }.forEach { x ->
        r += RappelSuivi(
            x.id, Categorie.RESILIATION,
            if (x.statut == "brouillon") "Lettre de résiliation prête : ${x.organisme}" else "Résiliation à faire toi-même : ${x.organisme}",
            x.note ?: if (x.statut == "brouillon") "Brouillon dans Gmail : relis-le et envoie-le" else "",
            null,
        )
    }
    return r.sortedBy { it.date ?: "0000" }
}

// ---------------------------------------------------------------------------
// Synchronisation
// ---------------------------------------------------------------------------

data class EtatSuiviVue(
    val suivi: SuiviAdmin? = null,
    val demandes: Demandes = Demandes(),
    val probleme: String? = null,
) {
    /** Ids marqués faits ou ignorés dans l'appli. */
    val regles: Set<String> get() = demandes.etats.map { it.id }.toSet()
    val reglesLe: Map<String, String> get() = demandes.etats.associate { it.id to it.le }
    val rappels: List<RappelSuivi> get() = rappels(suivi, regles, reglesLe = reglesLe)
    fun contratRegle(c: Contrat): Boolean = contratRegle(c, regles, reglesLe)
    fun demandeEnCours(cible: String): DemandeResiliation? = demandes.resiliations.firstOrNull { it.cible == cible }
}

/** suivi.json (Claude) et demandes.json (appli). Données de santé : le suivi est gardé chiffré sur le téléphone. */
class DepotSuivi(context: Context, private val coffre: Coffre) {

    private val prefs = context.getSharedPreferences("tdb_suivi", Context.MODE_PRIVATE)

    private val _etat = MutableStateFlow(EtatSuiviVue())
    val etat: StateFlow<EtatSuiviVue> = _etat.asStateFlow()

    init {
        _etat.value = EtatSuiviVue(
            suivi = coffre.lire(CLE_SUIVI)?.let { lireSuivi(it).getOrNull() },
            demandes = lireDemandes(),
            probleme = prefs.getString(CLE_PROBLEME, null),
        )
    }

    private fun lireDemandes(): Demandes =
        prefs.getString(CLE_DEMANDES, null)?.let { runCatching { JsonTdb.decodeFromString(Demandes.serializer(), it) }.getOrNull() }
            ?: Demandes()

    private fun enregistrer(d: Demandes) {
        prefs.edit().putString(CLE_DEMANDES, JsonTdb.encodeToString(Demandes.serializer(), d)).putBoolean(CLE_SALE, true).apply()
        _etat.value = _etat.value.copy(demandes = d)
    }

    /** Élément réglé (« fait ») ou à ne plus rappeler (« ignore ») ; null le remet. */
    fun marquer(id: String, statut: String?) {
        val d = lireDemandes()
        val etats = d.etats.filterNot { it.id == id } + listOfNotNull(statut?.let { EtatSuivi(id, it, LocalDate.now().toString()) })
        enregistrer(d.copy(etats = etats))
    }

    /** Demande à Claude de préparer la lettre de résiliation (brouillon Gmail, jamais envoyé). */
    fun demanderResiliation(cible: String, organisme: String, motif: String?) {
        val d = lireDemandes()
        if (d.resiliations.any { it.cible == cible }) return
        val id = "rs-" + System.currentTimeMillis()
        enregistrer(d.copy(resiliations = d.resiliations + DemandeResiliation(id, cible, organisme, motif?.trim()?.ifEmpty { null }, LocalDate.now().toString())))
    }

    fun annulerResiliation(d: DemandeResiliation) {
        val ds = lireDemandes()
        enregistrer(ds.copy(resiliations = ds.resiliations.filterNot { it.id == d.id }))
    }

    suspend fun synchroniser(api: GoogleApi) {
        val dossier = Config.DOSSIER_TABLEAU_DE_BORD.ifEmpty { return }
        val f = api.listerDrive("'$dossier' in parents and name = '$FICHIER_SUIVI' and trashed = false", "modifiedTime desc").firstOrNull()
        if (f != null) {
            val cle = f.id + "#" + f.modifiedTime.orEmpty()
            if (prefs.getString(CLE_FICHIER, null) != cle) {
                val texte = api.telechargerTexte(f.id)
                val lu = lireSuivi(texte)
                if (lu.isSuccess) {
                    coffre.ecrire(CLE_SUIVI, texte)
                    prefs.edit().putString(CLE_FICHIER, cle).remove(CLE_PROBLEME).apply()
                    _etat.value = _etat.value.copy(suivi = lu.getOrNull(), probleme = null)
                } else {
                    val raison = "suivi.json illisible, le suivi précédent est gardé (" +
                        (lu.exceptionOrNull()?.message ?: "format inattendu").lineSequence().first().take(120) + ")"
                    prefs.edit().putString(CLE_PROBLEME, raison).apply()
                    _etat.value = _etat.value.copy(probleme = raison)
                }
            }
        }
        // Résiliations préparées par Claude : la demande est faite.
        val traitees = _etat.value.suivi?.resiliations.orEmpty().map { it.id }.toSet()
        val d = lireDemandes()
        if (d.resiliations.any { it.id in traitees }) enregistrer(d.copy(resiliations = d.resiliations.filterNot { it.id in traitees }))
        envoyer(api, dossier)
    }

    private val verrouEnvoi = Mutex()

    private suspend fun envoyer(api: GoogleApi, dossier: String) = verrouEnvoi.withLock {
        if (!prefs.getBoolean(CLE_SALE, false)) return@withLock
        // Drapeau baissé avant la lecture : une demande faite pendant l'envoi le relève et part au suivant.
        prefs.edit().putBoolean(CLE_SALE, false).commit()
        try {
            val contenu = JsonTdb.encodeToString(Demandes.serializer(), lireDemandes())
            val id = ecrireJsonAppli(api, dossier, FICHIER_DEMANDES, prefs.getString(CLE_ID_DEMANDES, null), contenu)
            prefs.edit().putString(CLE_ID_DEMANDES, id).apply()
        } catch (e: Throwable) {
            prefs.edit().putBoolean(CLE_SALE, true).apply()
            throw e
        }
    }

    // ---------- Notifications : un rappel n'est notifié qu'une fois ----------

    fun nonNotifies(): List<RappelSuivi> {
        val deja = prefs.getStringSet(CLE_NOTIFIES, emptySet()).orEmpty()
        return _etat.value.rappels.filter { it.cleNotif !in deja }
    }

    fun marquerNotifies(r: List<RappelSuivi>) {
        val deja = prefs.getStringSet(CLE_NOTIFIES, emptySet()).orEmpty()
        prefs.edit().putStringSet(CLE_NOTIFIES, deja + r.map { it.cleNotif }).apply()
    }

    companion object {
        const val FICHIER_SUIVI = "suivi.json"
        const val FICHIER_DEMANDES = "demandes.json"
        private const val CLE_SUIVI = "suivi_admin"
        private const val CLE_FICHIER = "fichier"
        private const val CLE_PROBLEME = "probleme"
        private const val CLE_DEMANDES = "demandes"
        private const val CLE_SALE = "a_envoyer"
        private const val CLE_ID_DEMANDES = "id_demandes"
        private const val CLE_NOTIFIES = "notifies"
    }
}

/** « 11 décembre » (avec l'année si ce n'est pas celle en cours) : lisible à l'écran, en notification et à voix haute. */
internal fun jourEnClair(iso: String?, aujourdhui: java.time.LocalDate = java.time.LocalDate.now()): String {
    val d = iso?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() } ?: return iso.orEmpty()
    val motif = if (d.year == aujourdhui.year) "d MMMM" else "d MMMM yyyy"
    return d.format(java.time.format.DateTimeFormatter.ofPattern(motif, java.util.Locale.FRENCH))
}
