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
        val actifs = blocs.filter { it.statut != "resilie" }
        val (liensExcel, resteExcel) = attribuer(actifs, excel) { s -> listOfNotNull(s.organisme, s.categorie) to s.dernier.second }
        val (liensBanque, resteBanque) = attribuer(actifs, banque) { r -> listOfNotNull(r.libelle, r.categorie) to r.montantActuel }
        val liens = LinkedHashMap<String, LienPrelevements>()
        blocs.forEach { b -> if (b.id in liensExcel || b.id in liensBanque) liens[b.id] = LienPrelevements(liensExcel[b.id], liensBanque[b.id]) }
        return Rapprochement(liens, resteExcel, resteBanque)
    }

    /**
     * 1. Le fournisseur est nommé des deux côtés : toutes les paires possibles sont classées ensemble
     *    (catégorie qui concorde, puis montant le plus proche), pour que deux contrats d'un même fournisseur
     *    (habitation et auto chez le même assureur) ou de même catégorie (deux crédits) ne se volent pas leur prélèvement.
     * 2. Ensuite seulement, la catégorie, pour un prélèvement qui ne nomme aucun fournisseur et sans ambiguïté.
     */
    private fun <T> attribuer(blocs: List<BlocFacture>, candidats: List<T>, textes: (T) -> Pair<List<String>, Double?>): Pair<Map<String, T>, List<T>> {
        val libres = candidats.toMutableList()
        val liens = HashMap<String, T>()
        data class Paire<T>(val b: BlocFacture, val c: T, val concorde: Boolean, val ecart: Double)
        // Par le fournisseur (« EDF »), puis, pour les contrats restants, par le nom du contrat (un abonnement au nom de produit différent de celui de la société).
        for (identite in listOf<(BlocFacture) -> Set<String>>({ mots(it.fournisseur) }, { mots(it.nom) })) {
            val paires = blocs.filter { it.id !in liens }.flatMap { b ->
                val siens = identite(b)
                if (siens.isEmpty()) emptyList()
                else libres.mapNotNull { c ->
                    val (t, montant) = textes(c)
                    if (siens.none { it in t.flatMap { x -> mots(x) } }) null
                    else Paire(b, c, concorde(b, t), ecart(Factures.montants(b).mensuel, montant))
                }
            }.sortedWith(compareByDescending<Paire<T>> { it.concorde }.thenBy { it.ecart })
            paires.forEach { p ->
                if (p.b.id !in liens && p.c in libres) { liens[p.b.id] = p.c; libres.remove(p.c) }
            }
        }
        blocs.filter { it.id !in liens }.forEach { b ->
            val categorie = CategorieFacture.de(b.categorie)
            if (categorie == CategorieFacture.AUTRE) return@forEach
            val noms = setOf(simple(categorie.nom), simple(categorie.cle))
            val retenus = libres.filter { c -> textes(c).first.let { t -> t.all { mots(it).isEmpty() } && t.any { simple(it) in noms } } }
            if (retenus.size == 1) { liens[b.id] = retenus.single(); libres.remove(retenus.single()) }
        }
        return liens to libres
    }

    /** Le prélèvement reprend un mot propre à la catégorie du contrat (« auto », « habitation », « mobile »…). */
    private fun concorde(b: BlocFacture, textes: List<String>): Boolean {
        val propres = simple(CategorieFacture.de(b.categorie).nom).split(' ').filter { it.length >= 3 && it !in GENERIQUES }.toSet() +
            simple(b.nom.orEmpty()).split(' ').filter { it.length >= 3 && it !in GENERIQUES }
        val siens = textes.flatMap { simple(it).split(' ') }.toSet()
        return propres.any { it in siens }
    }

    private fun ecart(a: Double?, b: Double?) = if (a == null || b == null) Double.MAX_VALUE else kotlin.math.abs(a - b)

    private val GENERIQUES = setOf("assurance", "autre", "contrat", "abonnement", "credit", "location", "loa", "les", "des", "par")

    private val VIDES = setOf(
        "sa", "sas", "sarl", "eurl", "sca", "scop", "the", "and", "les", "des", "une", "pour", "par", "sur", "aux",
        "france", "groupe", "group", "services", "service", "societe", "cie", "compagnie", "client", "clients", "particuliers",
        "assurance", "assurances", "assur", "mutuelle", "mutuel", "prlv", "sepa", "prelevement", "prelev", "echeance", "echeances",
        "facture", "factures", "contrat", "abonnement", "abo", "mensuel", "mensualite", "cotisation", "banque", "credit",
        "energie", "energies", "electricite", "eau", "gaz", "internet", "mobile", "box", "telecom", "habitation", "auto",
        "maison", "forfait", "premium", "plus", "pro", "compte", "model", "frais", "abonnements", "mobilite",
    )

    private fun simple(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    /** Les mots qui désignent vraiment un fournisseur (« Orange », « Maif »). */
    internal fun mots(s: String?): Set<String> =
        simple(s.orEmpty()).split(' ').filter { it.length >= 3 && it !in VIDES && !it.all(Char::isDigit) }.toSet()
}
