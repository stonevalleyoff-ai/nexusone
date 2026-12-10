package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.model.JsonTdb
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

// ---------------------------------------------------------------------------
// Tâches planifiées définies dans l'appli : l'appli lance le relais Claude à l'heure dite, avec la consigne
// ---------------------------------------------------------------------------

/** Modèles proposés ; PERSO = consigne écrite par l'utilisateur (limitée à ce que l'appli affiche). */
enum class Modele(val cle: String, val nom: String, val description: String) {
    TRI(
        "tri", "Tri de la boîte mail",
        "Gmail (et boîte relayée), documents reçus et déposés rangés selon leur type, agenda, relevés, bulletins de salaire, suivi administratif, synthèse.",
    ),
    ARCHIVAGE(
        "archivage", "Archivage des documents (Drive)",
        "Classe les pièces jointes par thème, applique tes corrections, passe complète du suivi administratif.",
    ),
    RELEVES("releves", "Analyse des relevés et des salaires", "Relevés bancaires (alertes, prélèvements, conseils) et bulletins de salaire (commentaires, points à vérifier)."),
    SUIVI("suivi", "Suivi administratif", "Contrats, papiers, santé, colis, résiliations : passe complète (sans archivage)."),
    ENERGIE("energie", "Conseils énergie", "Claude analyse ta consommation d'électricité (export Linky importé dans Finance → Factures → ⚡ Ma consommation d'électricité) et met à jour ses conseils."),
    PERSO("perso", "Tâche personnalisée", "Ta propre consigne : le résultat s'affiche en tâches, rendez-vous, conseils ou documents."),
    ;

    companion object {
        fun de(cle: String) = entries.firstOrNull { it.cle == cle } ?: PERSO
    }
}

@Serializable
data class Programme(
    val id: String,
    val modele: String,
    val nom: String,
    val actif: Boolean = true,
    /** 1 = lundi … 7 = dimanche. */
    val jours: List<Int> = (1..7).toList(),
    /** « HH:mm », triées. */
    val heures: List<String> = listOf("06:42"),
    /** Consigne d'une tâche personnalisée. */
    val consigne: String? = null,
)

@Serializable
data class Lancement(val programme: String, val nom: String, val le: Long, val manuel: Boolean, val resultat: String)

object Planning {
    val JOURS_OUVRES = listOf(1, 2, 3, 4, 5)
    val WEEK_END = listOf(6, 7)
    val TOUS = (1..7).toList()

    /** « 7:30 », « 07:30 », « 7h30 », « 7.30 », « 7 30 », « 730 », « 0730 », « 7h » ou « 7 ». */
    fun heure(h: String): LocalTime? {
        val t = h.trim().lowercase().replace(Regex("[h.,\\s]+"), ":").trimEnd(':')
        val m = Regex("(\\d{1,2}):(\\d{2})").matchEntire(t)
            ?: Regex("(\\d{1,2})(\\d{2})").matchEntire(t)
            ?: Regex("(\\d{1,2})").matchEntire(t)?.let { return heureMinute(it.groupValues[1], "0") }
            ?: return null
        return heureMinute(m.groupValues[1], m.groupValues[2])
    }

    private fun heureMinute(h: String, m: String): LocalTime? {
        val hh = h.toIntOrNull() ?: return null
        val mm = m.toIntOrNull() ?: return null
        return if (hh in 0..23 && mm in 0..59) LocalTime.of(hh, mm) else null
    }

    /** « Tous les jours à 06:42 », « Jours ouvrés à 12:00 et 18:00 », « Lun., ven. à 12:00 ». */
    fun texte(p: Programme): String {
        val jours = p.jours.distinct().sorted()
        val quand = when (jours) {
            TOUS -> "Tous les jours"
            JOURS_OUVRES -> "Jours ouvrés"
            WEEK_END -> "Le week-end"
            else -> jours.joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.FRENCH) }
                .replaceFirstChar { it.uppercase() }
        }
        val heures = p.heures.sorted()
        return if (heures.isEmpty()) "$quand (aucune heure)" else "$quand à " + when (heures.size) {
            1 -> heures[0]
            else -> heures.dropLast(1).joinToString(", ") + " et " + heures.last()
        }
    }

    /** Prochaine occurrence d'un programme strictement après [apres], ou null s'il n'en a pas. */
    fun prochaine(p: Programme, apres: LocalDateTime): LocalDateTime? {
        if (!p.actif || p.jours.isEmpty()) return null
        val heures = p.heures.mapNotNull { heure(it) }.sorted()
        if (heures.isEmpty()) return null
        for (d in 0..7) {
            val jour = apres.toLocalDate().plusDays(d.toLong())
            if (jour.dayOfWeek.value !in p.jours) continue
            heures.map { jour.atTime(it) }.firstOrNull { it.isAfter(apres) }?.let { return it }
        }
        return null
    }

    /** Prochain moment où au moins un programme tourne, et lesquels. */
    fun prochainPassage(ps: List<Programme>, apres: LocalDateTime): Pair<LocalDateTime, List<Programme>>? {
        val dates = ps.mapNotNull { p -> prochaine(p, apres)?.let { it to p } }
        val premier = dates.minOfOrNull { it.first } ?: return null
        return premier to dates.filter { it.first == premier }.map { it.second }
    }

    /** Programmes dont une occurrence tombe dans ]depuis, jusqua]. */
    fun echus(ps: List<Programme>, depuis: LocalDateTime, jusqua: LocalDateTime): List<Programme> =
        ps.filter { p -> prochaine(p, depuis)?.let { !it.isAfter(jusqua) } == true }

    /**
     * Programmes dont une occurrence de ]depuis, jusqua] n'a laissé aucune trace dans l'historique
     * (ni lancement automatique ni lancement à la main après elle) : l'alarme n'a pas sonné.
     */
    fun manques(
        ps: List<Programme>,
        historique: List<Lancement>,
        depuis: LocalDateTime,
        jusqua: LocalDateTime,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): List<Programme> = ps.filter { p ->
        var t = prochaine(p, depuis)
        var manque = false
        while (t != null && !t.isAfter(jusqua)) {
            // Une minute de marge : l'historique note l'heure de fin du lancement, parfois juste avant l'occurrence suivante.
            val debut = t.atZone(zone).toInstant().toEpochMilli() - 60_000
            if (historique.none { it.programme == p.id && it.le >= debut }) manque = true
            t = prochaine(p, t)
        }
        manque
    }

    /** Programmes proposés à la première ouverture (désactivés : à activer quand on quitte les horaires de claude.ai). */
    fun parDefaut(): List<Programme> = listOf(
        Programme("tri", Modele.TRI.cle, Modele.TRI.nom, actif = false, jours = TOUS, heures = listOf("06:42")),
        Programme("archivage", Modele.ARCHIVAGE.cle, Modele.ARCHIVAGE.nom, actif = false, jours = listOf(7), heures = listOf("09:52")),
    )
}

data class EtatProgrammes(
    val programmes: List<Programme> = emptyList(),
    val historique: List<Lancement> = emptyList(),
    val enCours: Set<String> = emptySet(),
)

class DepotProgrammes(context: Context) {

    private val prefs = context.getSharedPreferences("tdb_programmes", Context.MODE_PRIVATE)

    private val _etat = MutableStateFlow(EtatProgrammes())
    val etat: StateFlow<EtatProgrammes> = _etat.asStateFlow()

    init {
        val ps = prefs.getString(CLE_PROGRAMMES, null)
            ?.let { runCatching { JsonTdb.decodeFromString(ListSerializer(Programme.serializer()), it) }.getOrNull() }
            ?: Planning.parDefaut().also { enregistrer(it) }
        val h = prefs.getString(CLE_HISTORIQUE, null)
            ?.let { runCatching { JsonTdb.decodeFromString(ListSerializer(Lancement.serializer()), it) }.getOrNull() }
            .orEmpty()
        _etat.value = EtatProgrammes(ps, h)
    }

    val programmes: List<Programme> get() = _etat.value.programmes

    private fun enregistrer(ps: List<Programme>) {
        prefs.edit().putString(CLE_PROGRAMMES, JsonTdb.encodeToString(ListSerializer(Programme.serializer()), ps)).apply()
        _etat.value = _etat.value.copy(programmes = ps)
    }

    fun sauver(p: Programme) {
        val propre = p.copy(heures = p.heures.mapNotNull { Planning.heure(it)?.toString() }.distinct().sorted(), jours = p.jours.distinct().sorted())
        val ps = programmes
        enregistrer(if (ps.any { it.id == propre.id }) ps.map { if (it.id == propre.id) propre else it } else ps + propre)
    }

    fun supprimer(id: String) = enregistrer(programmes.filterNot { it.id == id })

    /** Toute la liste d'un coup (réglages demandés par Claude dans Drive, déjà validés). */
    fun remplacer(ps: List<Programme>) =
        enregistrer(ps.map { p -> p.copy(heures = p.heures.mapNotNull { Planning.heure(it)?.toString() }.distinct().sorted(), jours = p.jours.distinct().sorted()) })

    fun nouveau(modele: Modele): Programme = Programme(
        id = modele.cle + "-" + System.currentTimeMillis(),
        modele = modele.cle,
        nom = modele.nom,
        actif = true,
        jours = if (modele == Modele.ARCHIVAGE) listOf(7) else Planning.TOUS,
        heures = listOf("12:00"),
        consigne = if (modele == Modele.PERSO) "" else null,
    )

    fun debut(id: String) {
        _etat.value = _etat.value.copy(enCours = _etat.value.enCours + id)
    }

    fun noter(p: Programme, manuel: Boolean, resultat: String) {
        val h = (listOf(Lancement(p.id, p.nom, System.currentTimeMillis(), manuel, resultat)) + _etat.value.historique).take(30)
        prefs.edit().putString(CLE_HISTORIQUE, JsonTdb.encodeToString(ListSerializer(Lancement.serializer()), h)).apply()
        _etat.value = _etat.value.copy(historique = h, enCours = _etat.value.enCours - p.id)
    }

    /**
     * Journal technique des passages (alarme armée, alarme reçue, rattrapage, démarrage…), 80 lignes au plus.
     * Publié dans Drive (journal-appli.json) pour comprendre à distance un tri qui n'est pas parti.
     */
    fun journal(texte: String) {
        val ligne = java.time.LocalDateTime.now().withNano(0).toString() + " " + texte
        val lignes = (listOf(ligne) + journalLignes).take(80)
        prefs.edit().putString(CLE_JOURNAL, lignes.joinToString("\n")).apply()
    }

    val journalLignes: List<String>
        get() = prefs.getString(CLE_JOURNAL, null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    /** Publie le journal et l'historique dans Drive s'ils ont changé. */
    suspend fun publierJournal(api: fr.rbb.tableaudebord.net.GoogleApi) {
        val contenu = kotlinx.serialization.json.buildJsonObject {
            put("journal", kotlinx.serialization.json.JsonArray(journalLignes.map { kotlinx.serialization.json.JsonPrimitive(it) }))
            put("lancements", kotlinx.serialization.json.JsonArray(_etat.value.historique.take(30).map { l ->
                kotlinx.serialization.json.JsonPrimitive(
                    java.time.Instant.ofEpochMilli(l.le).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().withNano(0).toString() +
                        " " + l.nom + (if (l.manuel) " (à la main)" else "") + " : " + l.resultat,
                )
            }))
            put("programmes", kotlinx.serialization.json.JsonArray(programmes.map { p ->
                kotlinx.serialization.json.JsonPrimitive(p.nom + " · " + (if (p.actif) "actif" else "inactif") + " · " + p.heures.joinToString(",") + " · jours " + p.jours.joinToString(""))
            }))
        }.toString()
        val empreinte = java.security.MessageDigest.getInstance("SHA-256").digest(contenu.toByteArray()).joinToString("") { "%02x".format(it) }
        if (!Dossiers.prets || empreinte == prefs.getString(CLE_JOURNAL_EMPREINTE, null)) return
        val avecDate = contenu.replaceFirst("{", "{\"maj_le\":\"" + java.time.OffsetDateTime.now().withNano(0) + "\",")
        val id = ecrireJsonAppli(api, fr.rbb.tableaudebord.Config.DOSSIER_TABLEAU_DE_BORD, "journal-appli.json", prefs.getString(CLE_JOURNAL_ID, null), avecDate)
        prefs.edit().putString(CLE_JOURNAL_ID, id).putString(CLE_JOURNAL_EMPREINTE, empreinte).apply()
    }

    /** Dernier passage du planificateur (pour rattraper une alarme manquée de peu). */
    var dernierPassage: Long
        get() = prefs.getLong(CLE_PASSAGE, 0L)
        set(v) = prefs.edit().putLong(CLE_PASSAGE, v).apply()

    /**
     * Programmes qui n'ont pas pu partir à leur heure (pas de réseau, délai dépassé) : id → heure prévue.
     * Le travail de secours les relance dès que la connexion revient.
     */
    var aRelancer: Map<String, Long>
        get() = prefs.getStringSet(CLE_A_RELANCER, emptySet()).orEmpty().mapNotNull { ligne ->
            val quand = ligne.substringAfterLast('|').toLongOrNull() ?: return@mapNotNull null
            ligne.substringBeforeLast('|') to quand
        }.toMap()
        set(v) = prefs.edit().putStringSet(CLE_A_RELANCER, v.map { (id, quand) -> "$id|$quand" }.toSet()).apply()

    companion object {
        private const val CLE_PROGRAMMES = "programmes"
        private const val CLE_HISTORIQUE = "historique"
        private const val CLE_PASSAGE = "dernier_passage"
        private const val CLE_A_RELANCER = "a_relancer"
        private const val CLE_JOURNAL = "journal"
        private const val CLE_JOURNAL_ID = "journal_id"
        private const val CLE_JOURNAL_EMPREINTE = "journal_empreinte"
    }
}
