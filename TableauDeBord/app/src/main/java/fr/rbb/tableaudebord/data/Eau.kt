package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.model.JsonTdb
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * Consommation d'eau : relevés du compteur (saisis par l'utilisateur ou lus par Claude sur les factures),
 * estimation à l'année et montant de la prochaine facture (ou de la régularisation s'il y a des mensualités).
 */
@Serializable
data class ReleveEau(
    val id: String,
    /** AAAA-MM-JJ */
    val date: String,
    /** Index du compteur en m³ (chiffres noirs ; les rouges sont des litres, en décimales). */
    val index: Double,
    /** moi | facture */
    val source: String = "moi",
    /** Le compteur a été changé : les calculs repartent de ce relevé. */
    @SerialName("nouveau_compteur") val nouveauCompteur: Boolean = false,
)

/** Ce que l'utilisateur a corrigé lui-même ; un champ null reprend la valeur lue sur les factures. */
@Serializable
data class TarifEau(
    /** Prix TTC du m³ (eau + assainissement + taxes). */
    @SerialName("prix_m3") val prixM3: Double? = null,
    /** Abonnement (part fixe) TTC par an. */
    @SerialName("abonnement_an") val abonnementAn: Double? = null,
    /** Mensualité prélevée, si le contrat est mensualisé (factures de régularisation). */
    val mensualite: Double? = null,
    /** Date de la prochaine facture, AAAA-MM-JJ. */
    @SerialName("prochaine_facture") val prochaineFacture: String? = null,
)

data class EtatEau(
    val releves: List<ReleveEau> = emptyList(),
    val tarif: TarifEau = TarifEau(),
)

data class ProchaineFactureEau(
    val date: LocalDate,
    /** Index de la dernière facture : le décompte part de là. */
    val depuis: LocalDate,
    val m3: Double,
    /** Consommation + abonnement de la période ; null sans prix connu. */
    val montant: Double?,
    /** Mensualités prélevées sur la période (contrat mensualisé). */
    val dejaPaye: Double?,
    /** montant − dejaPaye : positif = à payer en plus, négatif = remboursé. */
    val regularisation: Double?,
)

data class BilanEau(
    /** Relevés (les miens et ceux des factures), du plus récent au plus ancien. */
    val releves: List<ReleveEau>,
    val litresJour: Double?,
    val m3An: Double?,
    val coutAn: Double?,
    /** Rythme entre les deux derniers relevés. */
    val litresJourRecent: Double?,
    /** Le rythme récent dépasse deux fois l'habitude : fuite possible. */
    val fuite: Boolean,
    /** Consommation habituelle d'un foyer du même nombre de personnes. */
    val repereM3An: Double?,
    val prixM3: Double?,
    /** D'où vient le prix : « toi », « facture » ou « facture (prix moyen, abonnement compris) ». */
    val sourcePrix: String?,
    val abonnementAn: Double,
    val prochaine: ProchaineFactureEau?,
    /** Montant facturé sur les 12 derniers mois (factures et régularisations du contrat d'eau). */
    val facture12Mois: Double?,
    /** Ce qui manque pour estimer, en clair ; null si tout est là. */
    val manque: String?,
)

object Eau {
    /** ≈ 150 L par jour et par personne (moyenne française). */
    const val M3_PAR_PERSONNE_AN = 54.75

    /** Le contrat d'eau en cours (le plus fourni s'il y en a plusieurs). */
    fun contrat(blocs: List<BlocFacture>): BlocFacture? =
        blocs.filter { it.categorie == "eau" && it.statut != "resilie" }.maxByOrNull { it.factures.size }

    /** Index lus sur les factures, sous forme de relevés. */
    fun relevesFactures(bloc: BlocFacture?): List<ReleveEau> = bloc?.factures.orEmpty().mapNotNull { f ->
        val index = f.indexCompteur ?: return@mapNotNull null
        val date = (f.dateReleve ?: f.date)?.takeIf { jour(it) != null } ?: return@mapNotNull null
        ReleveEau("facture-" + f.id, date.take(10), index, source = "facture")
    }

    /** Relevés fusionnés et triés du plus ancien au plus récent ; un même jour, celui de la facture l'emporte. */
    fun tous(miens: List<ReleveEau>, bloc: BlocFacture?): List<ReleveEau> =
        (relevesFactures(bloc) + miens).groupBy { it.date }
            .map { (_, r) -> r.firstOrNull { it.source == "facture" } ?: r.last() }
            .sortedBy { it.date }

    /** Relevés exploitables : depuis le dernier changement de compteur (ou la dernière baisse d'index). */
    fun serie(releves: List<ReleveEau>): List<ReleveEau> {
        var debut = 0
        releves.forEachIndexed { i, r ->
            if (i > 0 && (r.nouveauCompteur || r.index < releves[i - 1].index)) debut = i
        }
        return releves.drop(debut)
    }

    /** Refus en clair, ou null si le relevé peut être ajouté. */
    fun verifier(r: ReleveEau, existants: List<ReleveEau>, aujourdhui: LocalDate): String? {
        val d = jour(r.date) ?: return "Date illisible."
        if (d.isAfter(aujourdhui)) return "La date est dans le futur."
        if (r.index < 0 || r.index > 9_999_999) return "Index impossible : il se lit en m³ (chiffres noirs)."
        if (r.nouveauCompteur) return null
        val avant = existants.filter { it.date < r.date }.maxByOrNull { it.date }
        if (avant != null && r.index < avant.index) {
            return "L'index est plus bas que celui du ${jourCourt(avant.date)} (${m3(avant.index)} m³). " +
                "Vérifie les chiffres, ou coche « Nouveau compteur » s'il a été changé."
        }
        val apres = existants.filter { it.date > r.date }.minByOrNull { it.date }
        if (apres != null && r.index > apres.index) return "L'index est plus haut que celui du ${jourCourt(apres.date)} (${m3(apres.index)} m³)."
        return null
    }

    /** « 1 234,5 », « 1234.567 » ou « 1234 » → m³. */
    fun lireIndex(texte: String): Double? =
        texte.replace(" ", "").replace(" ", "").replace("m³", "").replace("m3", "").replace(',', '.').trim()
            .takeIf { it.isNotEmpty() }?.toDoubleOrNull()

    fun bilan(miens: List<ReleveEau>, tarif: TarifEau, bloc: BlocFacture?, personnes: Int?, aujourdhui: LocalDate): BilanEau {
        val releves = tous(miens, bloc)
        val serie = serie(releves)
        val premier = serie.firstOrNull()
        val dernier = serie.lastOrNull()
        val jours = if (premier != null && dernier != null) ChronoUnit.DAYS.between(jour(premier.date), jour(dernier.date)) else 0L
        val m3Jour = if (jours >= 7) (dernier!!.index - premier!!.index) / jours else null
        val recent = serie.takeLast(2).takeIf { it.size == 2 }?.let { (a, b) ->
            val j = ChronoUnit.DAYS.between(jour(a.date), jour(b.date))
            if (j >= 3) (b.index - a.index) / j else null
        }
        // Comparer le récent à l'habitude n'a de sens que si l'habitude couvre bien plus que la dernière période.
        val fuite = m3Jour != null && recent != null && serie.size >= 3 && jours >= 30 && recent > 2 * m3Jour && recent * 1000 > 100

        val prix = prix(tarif, bloc)
        val abonnement = tarif.abonnementAn ?: bloc?.abonnementAnnuel ?: 0.0
        val m3An = m3Jour?.let { it * 365.25 }
        val coutAn = if (m3An != null && prix != null) m3An * prix.first + abonnement else null

        val prochaine = prochaine(serie, m3Jour, tarif, bloc, prix?.first, abonnement, aujourdhui)
        val facture12 = bloc?.factures.orEmpty()
            .filter { (it.type == "facture" || it.type == "regularisation") && it.montant != null }
            .filter { f -> jour(f.date ?: "")?.let { !it.isBefore(aujourdhui.minusMonths(12)) } == true }
            .takeIf { it.isNotEmpty() }?.sumOf { it.montant!! }

        val manque = when {
            releves.isEmpty() -> "Ajoute un relevé de ton compteur d'eau : un deuxième, quelques semaines plus tard, suffit pour estimer l'année."
            serie.size < 2 || jours < 7 -> "Encore un relevé, au moins une semaine après le dernier, pour estimer ta consommation."
            prix == null -> "Prix du m³ inconnu : Claude le lit sur ta prochaine facture d'eau, ou indique-le dans le tarif."
            else -> null
        }
        return BilanEau(
            releves = releves.reversed(),
            litresJour = m3Jour?.let { it * 1000 },
            m3An = m3An,
            coutAn = coutAn,
            litresJourRecent = recent?.let { it * 1000 },
            fuite = fuite,
            repereM3An = personnes?.takeIf { it > 0 }?.let { it * M3_PAR_PERSONNE_AN },
            prixM3 = prix?.first,
            sourcePrix = prix?.second,
            abonnementAn = abonnement,
            prochaine = prochaine,
            facture12Mois = facture12,
            manque = manque,
        )
    }

    /** Prix du m³ et sa provenance. */
    fun prix(tarif: TarifEau, bloc: BlocFacture?): Pair<Double, String>? {
        tarif.prixM3?.let { return it to "toi" }
        bloc?.prixUnitaire?.let { return it to "facture" }
        // À défaut : montant ÷ m³ de la dernière facture qui donne les deux (abonnement compris, donc un peu surestimé).
        val f = bloc?.factures.orEmpty()
            .filter { it.type == "facture" && it.montant != null && (it.quantite ?: 0.0) > 0 }
            .maxByOrNull { it.date ?: "" } ?: return null
        val abonnementPeriode = bloc?.abonnementAnnuel?.let { a -> Factures.parAn(bloc.frequence)?.let { a / it } }
        return if (abonnementPeriode != null) {
            ((f.montant!! - abonnementPeriode) / f.quantite!!).coerceAtLeast(0.0) to "facture"
        } else {
            f.montant!! / f.quantite!! to "facture (prix moyen, abonnement compris)"
        }
    }

    private fun prochaine(
        serie: List<ReleveEau>,
        m3Jour: Double?,
        tarif: TarifEau,
        bloc: BlocFacture?,
        prix: Double?,
        abonnementAn: Double,
        aujourdhui: LocalDate,
    ): ProchaineFactureEau? {
        m3Jour ?: return null
        val dernier = serie.lastOrNull() ?: return null
        // Point de départ : l'index de la dernière facture ; sinon le premier relevé de la série.
        val base = serie.lastOrNull { it.source == "facture" } ?: serie.first()
        val depuis = jour(base.date) ?: return null
        val date = (tarif.prochaineFacture ?: bloc?.prochaineEcheance)?.let { jour(it) }
            ?: Factures.parAn(bloc?.frequence)?.let { n ->
                val derniereFacture = bloc?.factures.orEmpty().mapNotNull { jour(it.date ?: "") }.maxOrNull() ?: depuis
                var d = derniereFacture.plusMonths(12L / n)
                while (d.isBefore(aujourdhui)) d = d.plusMonths(12L / n)
                d
            }
            ?: return null
        if (!date.isAfter(depuis)) return null
        val finReleves = jour(dernier.date)!!
        val m3 = (dernier.index - base.index) + m3Jour * ChronoUnit.DAYS.between(finReleves, date).coerceAtLeast(0)
        val jours = ChronoUnit.DAYS.between(depuis, date)
        val montant = prix?.let { m3 * it + abonnementAn * jours / 365.25 }
        val mensualite = tarif.mensualite ?: bloc?.takeIf { it.frequence == "mensuel" }?.montantMensuel
        val paye = mensualite?.let { it * ChronoUnit.MONTHS.between(depuis.withDayOfMonth(1), date.withDayOfMonth(1)).coerceAtLeast(0) }
        return ProchaineFactureEau(
            date = date,
            depuis = depuis,
            m3 = m3.coerceAtLeast(0.0),
            montant = montant,
            dejaPaye = paye,
            regularisation = if (montant != null && paye != null) montant - paye else null,
        )
    }

    fun jour(s: String): LocalDate? = runCatching { LocalDate.parse(s.take(10)) }.getOrNull()
    private fun jourCourt(s: String) = jour(s)?.let { "%02d/%02d/%d".format(it.dayOfMonth, it.monthValue, it.year) } ?: s
    fun m3(v: Double): String = if (v == v.roundToInt().toDouble()) "%d".format(v.roundToInt()) else "%.3f".format(java.util.Locale.FRANCE, v).trimEnd('0').trimEnd(',')
}

/** Fichier eau.json déposé pour Claude (lecture seule pour lui). */
@Serializable
data class FichierEau(
    val version: Int = 1,
    @SerialName("genere_le") val genereLe: String? = null,
    val releves: List<ReleveEau> = emptyList(),
    val tarif: TarifEau = TarifEau(),
    @SerialName("litres_jour") val litresJour: Int? = null,
    @SerialName("m3_an") val m3An: Double? = null,
    @SerialName("cout_an") val coutAn: Double? = null,
    @SerialName("prochaine_facture") val prochaineFacture: String? = null,
    @SerialName("prochaine_facture_m3") val prochaineFactureM3: Double? = null,
    @SerialName("prochaine_facture_montant") val prochaineFactureMontant: Double? = null,
    val regularisation: Double? = null,
    @SerialName("fuite_possible") val fuitePossible: Boolean = false,
)

class DepotEau(context: Context) {
    private val prefs = context.getSharedPreferences("tdb_eau", Context.MODE_PRIVATE)
    private val _etat = MutableStateFlow(EtatEau())
    val etat: StateFlow<EtatEau> = _etat.asStateFlow()
    private val liste = ListSerializer(ReleveEau.serializer())

    init {
        _etat.value = EtatEau(
            releves = prefs.getString("releves", null)?.let { runCatching { JsonTdb.decodeFromString(liste, it) }.getOrNull() }.orEmpty(),
            tarif = prefs.getString("tarif", null)?.let { runCatching { JsonTdb.decodeFromString(TarifEau.serializer(), it) }.getOrNull() } ?: TarifEau(),
        )
    }

    /** Ajoute un relevé ; renvoie le refus en clair, ou null. */
    fun ajouter(r: ReleveEau, bloc: BlocFacture?): String? {
        val existants = Eau.tous(_etat.value.releves, bloc)
        Eau.verifier(r, existants, LocalDate.now())?.let { return it }
        val releves = (_etat.value.releves.filter { it.date != r.date } + r).sortedBy { it.date }
        prefs.edit().putString("releves", JsonTdb.encodeToString(liste, releves)).apply()
        _etat.value = _etat.value.copy(releves = releves)
        return null
    }

    fun supprimer(id: String) {
        val releves = _etat.value.releves.filter { it.id != id }
        prefs.edit().putString("releves", JsonTdb.encodeToString(liste, releves)).apply()
        _etat.value = _etat.value.copy(releves = releves)
    }

    fun changerTarif(t: TarifEau) {
        prefs.edit().putString("tarif", JsonTdb.encodeToString(TarifEau.serializer(), t)).apply()
        _etat.value = _etat.value.copy(tarif = t)
    }

    /** Dépose eau.json dans « Tableau de bord » s'il a changé ; false s'il n'y a rien à publier. */
    suspend fun publier(api: fr.rbb.tableaudebord.net.GoogleApi, bloc: BlocFacture?, personnes: Int?): Boolean {
        val e = _etat.value
        val b = Eau.bilan(e.releves, e.tarif, bloc, personnes, LocalDate.now())
        if (b.releves.isEmpty()) return false
        val f = FichierEau(
            releves = b.releves.reversed(),
            tarif = e.tarif,
            litresJour = b.litresJour?.roundToInt(),
            m3An = b.m3An?.let { Math.round(it * 10) / 10.0 },
            coutAn = b.coutAn?.let { Math.round(it * 100) / 100.0 },
            prochaineFacture = b.prochaine?.date?.toString(),
            prochaineFactureM3 = b.prochaine?.m3?.let { Math.round(it * 10) / 10.0 },
            prochaineFactureMontant = b.prochaine?.montant?.let { Math.round(it * 100) / 100.0 },
            regularisation = b.prochaine?.regularisation?.let { Math.round(it * 100) / 100.0 },
            fuitePossible = b.fuite,
        )
        val brut = JsonTdb.encodeToString(FichierEau.serializer(), f)
        val empreinte = java.security.MessageDigest.getInstance("SHA-256").digest(brut.toByteArray()).joinToString("") { "%02x".format(it) }
        if (empreinte == prefs.getString("publie_empreinte", null) && prefs.getString("publie_id", null) != null) return true
        val contenu = JsonTdb.encodeToString(FichierEau.serializer(), f.copy(genereLe = OffsetDateTime.now().toString()))
        val id = ecrireJsonAppli(api, fr.rbb.tableaudebord.Config.DOSSIER_TABLEAU_DE_BORD, "eau.json", prefs.getString("publie_id", null), contenu)
        prefs.edit().putString("publie_id", id).putString("publie_empreinte", empreinte).apply()
        return true
    }
}
