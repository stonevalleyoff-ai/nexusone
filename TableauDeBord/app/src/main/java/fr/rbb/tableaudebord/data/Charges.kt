package fr.rbb.tableaudebord.data

import java.text.Normalizer

/** Les prélèvements rattachés à un contrat : ceux de l'Excel (mois saisis) et ceux vus sur les relevés bancaires. */
data class LienPrelevements(val excel: SuiviPrelevement? = null, val banque: Recurrent? = null) {
    val vide: Boolean get() = excel == null && banque == null

    /** Montant du dernier prélèvement connu, relevé bancaire d'abord. */
    val dernierMontant: Double? get() = banque?.montantActuel ?: excel?.dernier?.second
}

data class Rapprochement(
    val parBloc: Map<String, LienPrelevements>,
    /** Prélèvements de l'Excel qu'aucun contrat n'explique. */
    val excelSeuls: List<SuiviPrelevement>,
    /** Prélèvements des relevés bancaires qu'aucun contrat n'explique. */
    val banqueSeuls: List<Recurrent>,
) {
    /** Les prélèvements sans contrat, l'Excel et la banque réunis quand ils désignent le même fournisseur. */
    val autres: List<LienPrelevements>
        get() {
            val banque = banqueSeuls.toMutableList()
            val paires = excelSeuls.map { s ->
                val siens = Charges.mots(s.organisme) + Charges.mots(s.categorie)
                val r = banque.firstOrNull { r -> Charges.mots(r.libelle).any { it in siens } }
                r?.let { banque.remove(it) }
                LienPrelevements(s, r)
            }
            return paires + banque.map { LienPrelevements(banque = it) }
        }
}

/**
 * Factures, prélèvements et énergie au même endroit : rapproche chaque contrat (bloc de factures)
 * du prélèvement qui le paie. Par le nom du fournisseur d'abord, sinon par la catégorie quand elle est sans ambiguïté.
 * Un prélèvement ne sert qu'à un contrat.
 */
object Charges {

    fun rapprocher(blocs: List<BlocFacture>, excel: List<SuiviPrelevement>, banque: List<Recurrent>): Rapprochement {
        val libresExcel = excel.toMutableList()
        val libresBanque = banque.toMutableList()
        val liens = LinkedHashMap<String, LienPrelevements>()
        // Les contrats dont le fournisseur est nommé passent d'abord : ils ont les correspondances les plus sûres.
        blocs.sortedByDescending { mots(it.fournisseur).isNotEmpty() }.forEach { b ->
            val e = meilleur(b, libresExcel) { s -> listOfNotNull(s.organisme, s.categorie) to s.dernier.second }
            val r = meilleur(b, libresBanque) { r -> listOfNotNull(r.libelle, r.categorie) to r.montantActuel }
            e?.let { libresExcel.remove(it) }
            r?.let { libresBanque.remove(it) }
            if (e != null || r != null) liens[b.id] = LienPrelevements(e, r)
        }
        return Rapprochement(liens, libresExcel, libresBanque)
    }

    private fun <T> meilleur(b: BlocFacture, candidats: List<T>, textes: (T) -> Pair<List<String>, Double?>): T? {
        if (b.statut == "resilie") return null
        val fournisseur = mots(b.fournisseur)
        val categorie = CategorieFacture.de(b.categorie)
        val nomCategorie = simple(categorie.nom)
        val mensuel = Factures.montants(b).mensuel
        val notes = candidats.mapNotNull { c ->
            val (t, montant) = textes(c)
            val leurs = t.flatMap { mots(it) }.toSet()
            val score = when {
                fournisseur.isNotEmpty() && fournisseur.any { it in leurs } -> 2
                categorie != CategorieFacture.AUTRE && t.any { simple(it) == nomCategorie || simple(it) == simple(categorie.cle) } -> 1
                else -> 0
            }
            if (score == 0) null else Triple(c, score, montant)
        }
        val haut = notes.maxOfOrNull { it.second } ?: return null
        val retenus = notes.filter { it.second == haut }
        // Par la seule catégorie, deux candidats : on ne devine pas.
        if (haut == 1 && retenus.size > 1) return null
        return retenus.minByOrNull { (_, _, m) -> if (m == null || mensuel == null) Double.MAX_VALUE else kotlin.math.abs(m - mensuel) }?.first
    }

    private val VIDES = setOf(
        "sa", "sas", "sarl", "eurl", "sca", "scop", "the", "and", "les", "des", "une", "pour", "par", "sur", "aux",
        "france", "groupe", "group", "services", "service", "societe", "cie", "compagnie", "client", "clients", "particuliers",
        "assurance", "assurances", "assur", "mutuelle", "mutuel", "prlv", "sepa", "prelevement", "prelev", "echeance", "echeances",
        "facture", "factures", "contrat", "abonnement", "abo", "mensuel", "mensualite", "cotisation", "banque", "credit",
        "energie", "energies", "electricite", "eau", "gaz", "internet", "mobile", "box", "telecom", "habitation", "auto",
    )

    private fun simple(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    /** Les mots qui désignent vraiment un fournisseur (« EDF », « Maif », « Bouygues »). */
    internal fun mots(s: String?): Set<String> =
        simple(s.orEmpty()).split(' ').filter { it.length >= 3 && it !in VIDES && !it.all(Char::isDigit) }.toSet()
}
