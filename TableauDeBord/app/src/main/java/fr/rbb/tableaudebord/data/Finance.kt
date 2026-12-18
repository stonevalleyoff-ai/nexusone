package fr.rbb.tableaudebord.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.time.LocalDate
import java.time.YearMonth

// ---------------------------------------------------------------------------
// Base (fichier séparé, chiffré avec la même clé que la base principale)
// ---------------------------------------------------------------------------

object TypeLigne {
    const val PRELEVEMENT = "prelevement"
    const val COURANT = "courant"
    const val EPARGNE = "epargne"
    val TOUS = listOf(PRELEVEMENT, COURANT, EPARGNE)

    /**
     * Dépense d'une carte à débit différé (carte affaire) : notée le mois où elle est faite,
     * prélevée en une fois à la fin du mois qui suit de [DECALAGE_CARTE] mois.
     */
    const val CARTE_DIFFEREE = "carte_differee"
    const val DECALAGE_CARTE = 2L

    /** Ce que le fichier d'import peut contenir. */
    val IMPORTABLES = TOUS + CARTE_DIFFEREE
}

/** Un prélèvement à venir de la carte à débit différé. */
data class EcheanceCarte(
    /** Mois (AAAA-MM) à la fin duquel le montant est prélevé. */
    val moisPrelevement: String,
    /** Mois des dépenses prélevées. */
    val moisDepenses: String,
    val montant: Double,
    /** Le mois des dépenses n'est pas fini : le montant peut encore monter. */
    val enCours: Boolean,
    val nbDepenses: Int,
)

/** Une ligne du mois : un prélèvement, une dépense courante ou un versement d'épargne. */
@Entity(tableName = "ligne_finance", indices = [Index("mois")])
data class LigneFinance(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** AAAA-MM */
    val mois: String,
    val type: String,
    val categorie: String,
    val organisme: String? = null,
    val montant: Double? = null,
    val banque: String? = null,
    val ordre: Int = 0,
)

/** Un mois : salaire, état (archivé ou non) et, pour les mois venus de l'Excel, le bilan d'origine. */
@Entity(tableName = "mois_finance")
data class MoisFinance(
    @PrimaryKey val mois: String,
    val salaire: Double? = null,
    val archive: Boolean = false,
    /** Bilan repris de l'onglet annuel de l'Excel ; oublié dès que le mois est modifié dans l'appli. */
    val resumePrelevement: Double? = null,
    val resumeCourant: Double? = null,
    val resumeEpargne: Double? = null,
    val resumeArgentDePoche: Double? = null,
) {
    val aUnResume: Boolean get() = resumePrelevement != null || resumeCourant != null || resumeEpargne != null
    fun sansResume() = copy(resumePrelevement = null, resumeCourant = null, resumeEpargne = null, resumeArgentDePoche = null)
}

@Dao
interface FinanceDao {
    @Query("SELECT * FROM mois_finance ORDER BY mois")
    fun mois(): Flow<List<MoisFinance>>

    @Query("SELECT * FROM ligne_finance ORDER BY mois, type, ordre, id")
    fun lignes(): Flow<List<LigneFinance>>

    @Query("SELECT * FROM mois_finance WHERE mois = :mois")
    suspend fun unMois(mois: String): MoisFinance?

    @Query("SELECT * FROM ligne_finance WHERE mois = :mois ORDER BY type, ordre, id")
    suspend fun lignesDuMois(mois: String): List<LigneFinance>

    @Query("SELECT COUNT(*) FROM ligne_finance")
    suspend fun nombreLignes(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enregistrerMois(m: MoisFinance)

    @Insert
    suspend fun ajouter(l: LigneFinance): Long

    @Insert
    suspend fun ajouterTout(l: List<LigneFinance>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enregistrerTousMois(m: List<MoisFinance>)

    @Update
    suspend fun modifier(l: LigneFinance)

    @Delete
    suspend fun supprimer(l: LigneFinance)

    @Query("DELETE FROM ligne_finance")
    suspend fun viderLignes()

    @Query("DELETE FROM mois_finance")
    suspend fun viderMois()

    @Query("DELETE FROM ligne_finance WHERE mois IN (:mois)")
    suspend fun viderLignesDe(mois: List<String>)

    @Query("DELETE FROM mois_finance WHERE mois IN (:mois)")
    suspend fun viderMoisDe(mois: List<String>)

    @Transaction
    suspend fun remplacerTout(mois: List<MoisFinance>, lignes: List<LigneFinance>) {
        viderLignes()
        viderMois()
        enregistrerTousMois(mois)
        ajouterTout(lignes)
    }

    /** Remplace seulement les mois présents dans l'import : ceux saisis uniquement dans l'appli sont gardés. */
    @Transaction
    suspend fun remplacerMois(mois: List<MoisFinance>, lignes: List<LigneFinance>) {
        val cles = mois.map { it.mois }.distinct()
        cles.chunked(500).forEach {
            viderLignesDe(it)
            viderMoisDe(it)
        }
        enregistrerTousMois(mois)
        ajouterTout(lignes)
    }
}

@Database(entities = [LigneFinance::class, MoisFinance::class], version = 1, exportSchema = false)
abstract class FinanceBase : RoomDatabase() {
    abstract fun dao(): FinanceDao

    companion object {
        fun ouvrir(context: Context): FinanceBase {
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, FinanceBase::class.java, "finance.db")
                .openHelperFactory(SupportOpenHelperFactory(CleBase.obtenir(context)))
                .build()
        }
    }
}

// ---------------------------------------------------------------------------
// Fichier d'import (tiré de l'Excel de suivi des finances)
// ---------------------------------------------------------------------------

@Serializable
data class ImportFinance(
    val version: Int = 1,
    val mois: List<ImportMois> = emptyList(),
)

@Serializable
data class ImportMois(
    val mois: String,
    val salaire: Double? = null,
    val archive: Boolean = true,
    val resume: ImportResume? = null,
    val lignes: List<ImportLigne> = emptyList(),
)

@Serializable
data class ImportResume(
    val prelevement: Double? = null,
    val courant: Double? = null,
    val epargne: Double? = null,
    val depense: Double? = null,
    @SerialName("argent_de_poche") val argentDePoche: Double? = null,
)

@Serializable
data class ImportLigne(
    val type: String,
    val categorie: String,
    val organisme: String? = null,
    val montant: Double? = null,
    val banque: String? = null,
)

// ---------------------------------------------------------------------------
// Calculs
// ---------------------------------------------------------------------------

/** Bilan d'un mois, calculé comme dans l'Excel. */
data class BilanMois(
    val mois: String,
    val salaire: Double?,
    val prelevement: Double,
    val courant: Double,
    val epargne: Double,
    val archive: Boolean,
    /** Totaux repris tels quels de l'onglet annuel de l'Excel. */
    val importe: Boolean,
    val argentDePocheImporte: Double? = null,
    /** Carte à débit différé : dépenses d'il y a deux mois, prélevées à la fin de ce mois (déjà dans [prelevement]). */
    val carteDifferee: Double = 0.0,
    /** Dépenses faites ce mois-ci avec la carte, prélevées plus tard (hors du bilan de ce mois). */
    val carteDepensee: Double = 0.0,
) {
    val depense: Double get() = prelevement + courant
    val argentDePoche: Double? get() = argentDePocheImporte ?: salaire?.let { it - depense - epargne }
    /** Objectif d'épargne de l'Excel : 15 % du salaire. */
    val epargneRestante: Double? get() = salaire?.let { it * 0.15 - epargne }
    fun part(montant: Double): Double? = salaire?.takeIf { it > 0 }?.let { montant / it }
}

/** Un prélèvement suivi dans le temps (même catégorie et même organisme). */
data class SuiviPrelevement(
    val categorie: String,
    val organisme: String?,
    /** (mois AAAA-MM, montant) dans l'ordre. */
    val points: List<Pair<String, Double>>,
) {
    val cle: String get() = cleDe(categorie, organisme)
    val nom: String get() = if (organisme.isNullOrBlank()) categorie else "$categorie · $organisme"
    val dernier: Pair<String, Double> get() = points.last()
    val premier: Pair<String, Double> get() = points.first()
    val evolution: Double? get() = premier.second.takeIf { it > 0 }?.let { dernier.second / it - 1 }

    /** Prix mensuel moyen et coût total par année. */
    val parAnnee: List<AnneePrix>
        get() = points.groupBy { it.first.take(4).toInt() }.toSortedMap().map { (an, pts) ->
            AnneePrix(an, pts.sumOf { it.second } / pts.size, pts.sumOf { it.second }, pts.size, pts.maxOf { it.second })
        }

    /** Les changements de prix : (mois, ancien, nouveau). */
    val changements: List<Triple<String, Double, Double>>
        get() = points.zipWithNext().filter { (a, b) -> kotlin.math.abs(a.second - b.second) > 0.004 }
            .map { (a, b) -> Triple(b.first, a.second, b.second) }

    companion object {
        fun cleDe(categorie: String, organisme: String?) =
            categorie.trim().lowercase() + "|" + (organisme?.trim()?.lowercase() ?: "")
    }
}

data class AnneePrix(val annee: Int, val moyenneMensuelle: Double, val total: Double, val nbMois: Int, val max: Double)

data class EtatFinance(
    val mois: Map<String, MoisFinance> = emptyMap(),
    val lignes: Map<String, List<LigneFinance>> = emptyMap(),
) {
    val vide: Boolean get() = mois.isEmpty() && lignes.isEmpty()

    /** Tous les mois connus (avec lignes ou bilan), du plus ancien au plus récent. */
    val moisConnus: List<String> get() = (mois.keys + lignes.keys).toSortedSet().toList()

    val annees: List<Int> get() = moisConnus.map { it.take(4).toInt() }.distinct()

    fun lignesDe(m: String, type: String) = lignes[m].orEmpty().filter { it.type == type }

    /** Mois des dépenses de carte prélevées à la fin de [m]. */
    fun moisDepensesCarte(m: String): String = YearMonth.parse(m).minusMonths(TypeLigne.DECALAGE_CARTE).toString()

    /** Montant de la carte à débit différé prélevé à la fin de [m] (les dépenses d'il y a deux mois). */
    fun carteDebitee(m: String): Double = lignesDe(moisDepensesCarte(m), TypeLigne.CARTE_DIFFEREE).sumOf { it.montant ?: 0.0 }

    /** Y a-t-il une carte à débit différé (des dépenses notées) ? */
    val aUneCarteDifferee: Boolean get() = lignes.values.any { ls -> ls.any { it.type == TypeLigne.CARTE_DIFFEREE } }

    /**
     * Les prélèvements de carte des fins de mois [depuis], [depuis]+1 et [depuis]+2 : les deux premiers portent
     * sur des mois de dépenses terminés, le troisième sur le mois en cours (encore provisoire).
     */
    fun echeancesCarte(depuis: String, aujourdhui: String = DepotFinance.moisCourant()): List<EcheanceCarte> =
        (0L..TypeLigne.DECALAGE_CARTE).map { k ->
            val fin = YearMonth.parse(depuis).plusMonths(k).toString()
            val dep = moisDepensesCarte(fin)
            val ls = lignesDe(dep, TypeLigne.CARTE_DIFFEREE)
            EcheanceCarte(fin, dep, ls.sumOf { it.montant ?: 0.0 }, dep >= aujourdhui, ls.size)
        }

    fun bilan(m: String): BilanMois? {
        val mf = mois[m]
        val ls = lignes[m].orEmpty()
        if (mf == null && ls.isEmpty()) return null
        fun somme(t: String) = ls.filter { it.type == t }.sumOf { it.montant ?: 0.0 }
        val importe = mf?.aUnResume == true
        // Les totaux repris de l'Excel comptent déjà tout ce qui a été prélevé ce mois-là.
        val carte = if (importe) 0.0 else carteDebitee(m)
        return BilanMois(
            mois = m,
            salaire = mf?.salaire,
            prelevement = if (importe) mf!!.resumePrelevement ?: 0.0 else somme(TypeLigne.PRELEVEMENT) + carte,
            courant = if (importe) mf!!.resumeCourant ?: 0.0 else somme(TypeLigne.COURANT),
            epargne = if (importe) mf!!.resumeEpargne ?: 0.0 else somme(TypeLigne.EPARGNE),
            archive = mf?.archive ?: false,
            importe = importe,
            argentDePocheImporte = if (importe) mf!!.resumeArgentDePoche else null,
            carteDifferee = carte,
            carteDepensee = somme(TypeLigne.CARTE_DIFFEREE),
        )
    }

    fun bilansAnnee(an: Int): List<BilanMois> =
        (1..12).mapNotNull { bilan(String.format(java.util.Locale.ROOT, "%04d-%02d", an, it)) }

    /** Les prélèvements suivis, du plus récent au plus ancien, puis par nom. */
    val prelevements: List<SuiviPrelevement>
        get() {
            val groupes = LinkedHashMap<String, MutableList<LigneFinance>>()
            lignes.values.flatten().filter { it.type == TypeLigne.PRELEVEMENT && (it.montant ?: 0.0) > 0 }
                .sortedBy { it.mois }
                .forEach { groupes.getOrPut(SuiviPrelevement.cleDe(it.categorie, it.organisme)) { mutableListOf() } += it }
            return groupes.values.map { ls ->
                val dernier = ls.last()
                // Un montant par mois : deux lignes de même catégorie et organisme (deux contrats) s'additionnent,
                // comme dans le total du mois.
                val points = ls.groupBy { it.mois }.toSortedMap().map { (m, l) -> m to l.sumOf { it.montant ?: 0.0 } }
                SuiviPrelevement(dernier.categorie, dernier.organisme, points)
            }.sortedWith(compareByDescending<SuiviPrelevement> { it.dernier.first }.thenBy { it.nom.lowercase() })
        }

    /** Dernier mois avant [m] qui a des lignes (modèle pour préparer un nouveau mois). */
    fun moisModele(m: String): String? = lignes.keys.filter { it < m }.maxOrNull()
}

// ---------------------------------------------------------------------------
// Dépôt
// ---------------------------------------------------------------------------

class DepotFinance(private val dao: FinanceDao) {

    val etat: Flow<EtatFinance> = combine(dao.mois(), dao.lignes()) { mois, lignes ->
        EtatFinance(mois.associateBy { it.mois }, lignes.groupBy { it.mois })
    }

    suspend fun estVide(): Boolean = dao.nombreLignes() == 0

    /** Toute modification d'un mois remplace le bilan repris de l'Excel par le calcul de l'appli. */
    private suspend fun toucher(mois: String) {
        val m = dao.unMois(mois)
        when {
            m == null -> dao.enregistrerMois(MoisFinance(mois))
            m.aUnResume -> dao.enregistrerMois(m.sansResume())
        }
    }

    suspend fun definirSalaire(mois: String, salaire: Double?) {
        val m = dao.unMois(mois) ?: MoisFinance(mois)
        // Comme toute modification : le bilan repris de l'Excel laisse la place au calcul (argent de poche compris).
        dao.enregistrerMois((if (m.aUnResume) m.sansResume() else m).copy(salaire = salaire))
    }

    suspend fun enregistrerLigne(l: LigneFinance) {
        toucher(l.mois)
        if (l.id == 0L) {
            val ordre = (dao.lignesDuMois(l.mois).filter { it.type == l.type }.maxOfOrNull { it.ordre } ?: 0) + 1
            dao.ajouter(l.copy(ordre = ordre))
        } else {
            dao.modifier(l)
        }
    }

    suspend fun supprimerLigne(l: LigneFinance) {
        toucher(l.mois)
        dao.supprimer(l)
    }

    suspend fun archiver(mois: String, archive: Boolean) {
        val m = dao.unMois(mois) ?: MoisFinance(mois)
        dao.enregistrerMois(m.copy(archive = archive))
    }

    /**
     * Prépare un mois à partir d'un mois modèle : les prélèvements avec leur montant,
     * les dépenses courantes et l'épargne avec leurs catégories (montants à saisir).
     */
    suspend fun preparer(mois: String, modele: String?) {
        if (dao.lignesDuMois(mois).isNotEmpty()) return
        val existant = dao.unMois(mois)
        val salaire = existant?.salaire ?: modele?.let { dao.unMois(it)?.salaire }
        dao.enregistrerMois((existant ?: MoisFinance(mois)).copy(salaire = salaire))
        if (modele == null) return
        // Les dépenses de carte changent chaque mois : elles ne sont pas reprises.
        val copie = dao.lignesDuMois(modele).filter { it.type != TypeLigne.CARTE_DIFFEREE }.map {
            it.copy(
                id = 0,
                mois = mois,
                montant = if (it.type == TypeLigne.PRELEVEMENT) it.montant else null,
            )
        }
        dao.ajouterTout(copie)
    }

    /**
     * Importe le fichier finance-import.json du dossier Drive « Tableau de bord » : les mois présents dans le
     * fichier remplacent ceux de l'appli, les autres sont gardés.
     */
    suspend fun importerDepuisDrive(api: GoogleApi): ResultatImport {
        val fichier = api.listerDrive(
            "'${Config.DOSSIER_TABLEAU_DE_BORD}' in parents and name = '${Config.FICHIER_IMPORT_FINANCE}' and trashed = false",
            "modifiedTime desc",
        ).firstOrNull() ?: throw IllegalStateException(
            "Fichier ${Config.FICHIER_IMPORT_FINANCE} introuvable dans le dossier Drive « Tableau de bord ».",
        )
        val donnees = JsonTdb.decodeFromString(ImportFinance.serializer(), api.telechargerTexte(fichier.id))
        // Un mois mal écrit ferait planter les onglets Année et Prélèvements à chaque ouverture : refusé d'emblée.
        val moisValide = Regex("\\d{4}-(0[1-9]|1[0-2])")
        val invalides = donnees.mois.map { it.mois }.filterNot { moisValide.matches(it) }
        require(invalides.isEmpty()) {
            "Mois illisible(s) dans ${Config.FICHIER_IMPORT_FINANCE} : " + invalides.take(3).joinToString { "« $it »" } +
                " (format attendu AAAA-MM). Rien n'a été remplacé."
        }
        val mois = donnees.mois.map { m ->
            MoisFinance(
                mois = m.mois,
                salaire = m.salaire,
                archive = m.archive,
                resumePrelevement = m.resume?.prelevement,
                resumeCourant = m.resume?.courant,
                resumeEpargne = m.resume?.epargne,
                resumeArgentDePoche = m.resume?.argentDePoche,
            )
        }
        val lignes = donnees.mois.flatMap { m ->
            m.lignes.mapNotNull { l -> typeLigne(l.type)?.let { l to it } }.mapIndexed { i, (l, type) ->
                LigneFinance(0, m.mois, type, l.categorie, l.organisme, l.montant, l.banque, i)
            }
        }
        val ignorees = donnees.mois.sumOf { m -> m.lignes.count { typeLigne(it.type) == null } }
        dao.remplacerMois(mois, lignes)
        return ResultatImport(mois.size, lignes.size, ignorees)
    }

    data class ResultatImport(val mois: Int, val lignes: Int, val ignorees: Int)

    /** « prelevement », « Prélèvement », « PRELEVEMENT »… → le type de ligne ; null si inconnu. */
    private fun typeLigne(t: String): String? {
        val simple = java.text.Normalizer.normalize(t.trim().lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        if (simple.startsWith("carte")) return TypeLigne.CARTE_DIFFEREE
        return TypeLigne.IMPORTABLES.firstOrNull { it == simple || it + "s" == simple }
    }

    companion object {
        fun moisCourant(): String = YearMonth.from(LocalDate.now()).toString()
    }
}
