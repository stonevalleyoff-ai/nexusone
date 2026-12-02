package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.tempo.Couleur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

// ---------------------------------------------------------------------------
// Lecture d'un export Linky (site Enedis « Mes données ») : courbe de charge ou consommation journalière
// ---------------------------------------------------------------------------

/** Une mesure : intervalle qui commence à [debut] (heure locale), d'une durée [minutes], énergie [wh]. */
data class Mesure(val debut: LocalDateTime, val minutes: Long, val wh: Double)

/** Consommation d'un jour Tempo (de 6h à 6h le lendemain). [estime] : pas de détail horaire, HP/HC estimés. */
@Serializable
data class JourConso(val jour: String, val hpWh: Double, val hcWh: Double, val estime: Boolean = false)

object Linky {
    private val iso = Regex("""^\s*"?(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2})?(?:\.\d+)?(?:Z|[+-]\d{2}:?\d{2})?)"?\s*[;,\t]\s*"?(-?[\d ]+(?:[.,]\d+)?)"?""")
    private val fr = Regex("""^\s*"?(\d{2}/\d{2}/\d{4})(?:\s+(\d{2}:\d{2})(?::\d{2})?)?"?\s*[;,\t]\s*"?(-?[\d ]+(?:[.,]\d+)?)"?""")
    private val formatFr = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

    private fun nombre(t: String) = t.replace(" ", "").replace(',', '.').toDoubleOrNull()

    /** Heure locale (le fichier donne l'heure de Paris, avec ou sans décalage). */
    private fun dateHeure(t: String): LocalDateTime? = runCatching {
        if (t.length > 16 && (t.contains('+') || t.endsWith("Z") || t.lastIndexOf('-') > 10)) OffsetDateTime.parse(
            if (Regex("[+-]\\d{4}$").containsMatchIn(t)) t.dropLast(2) + ":" + t.takeLast(2) else t,
        ).atZoneSameInstant(java.time.ZoneId.of("Europe/Paris")).toLocalDateTime()
        else LocalDateTime.parse(if (t.length == 16) "$t:00" else t)
    }.getOrNull()

    /**
     * Lit le fichier. Courbe de charge (pas de 10 à 60 min) : valeurs en W (puissance moyenne, cas d'Enedis), sauf si
     * l'en-tête parle de kW (export Excel), de Wh ou de kWh ; l'horodate marque la fin de l'intervalle. Journalier : valeurs en Wh (ou kWh).
     */
    fun lire(texte: String): Result<List<Mesure>> = runCatching {
        val lignes = texte.lineSequence().toList()
        val entete = lignes.take(40).joinToString(" ").lowercase()
        val kwh = Regex("\\bkwh\\b").containsMatchIn(entete)
        val wh = kwh || Regex("\\bwh\\b").containsMatchIn(entete)
        // Export Excel « Puissance moyenne soutirée » : valeurs en kW.
        val kw = !wh && Regex("\\bkw\\b").containsMatchIn(entete)
        val points = lignes.mapNotNull { l ->
            iso.find(l)?.let { m -> dateHeure(m.groupValues[1])?.let { d -> nombre(m.groupValues[2])?.let { d to it } } }
                ?: fr.find(l)?.let { m ->
                    val d = runCatching { LocalDateTime.parse(m.groupValues[1] + " " + m.groupValues[2].ifEmpty { "00:00" }, formatFr) }.getOrNull()
                    d?.let { dd -> nombre(m.groupValues[3])?.let { dd to it } }
                }
        }.sortedBy { it.first }.distinctBy { it.first }
        require(points.size >= 2) { "aucune mesure reconnue dans ce fichier" }
        val pas = points.zipWithNext { a, b -> Duration.between(a.first, b.first).toMinutes() }.groupingBy { it }.eachCount()
            .maxByOrNull { it.value }!!.key
        require(pas > 0) { "dates incohérentes" }
        if (pas < 24 * 60) {
            // Courbe : l'horodate est la fin de l'intervalle.
            points.map { (fin, v) ->
                val e = when {
                    kwh -> v * 1000
                    wh -> v
                    kw -> v * 1000 * pas / 60.0
                    else -> v * pas / 60.0
                }
                Mesure(fin.minusMinutes(pas), pas, e)
            }
        } else {
            points.map { (d, v) -> Mesure(d.toLocalDate().atStartOfDay(), 24 * 60, if (kwh) v * 1000 else v) }
        }
    }

    /** Heures creuses Tempo : 22h-6h. Le jour Tempo va de 6h à 6h le lendemain. */
    fun parJourTempo(mesures: List<Mesure>, partHcEstimee: Double = 0.30): List<JourConso> {
        val jours = linkedMapOf<String, DoubleArray>()
        val estimes = mutableSetOf<String>()
        mesures.forEach { m ->
            if (m.minutes >= 24 * 60) {
                val j = m.debut.toLocalDate().toString()
                val a = jours.getOrPut(j) { DoubleArray(2) }
                a[0] += m.wh * (1 - partHcEstimee)
                a[1] += m.wh * partHcEstimee
                estimes += j
            } else {
                val j = m.debut.minusHours(6).toLocalDate().toString()
                val a = jours.getOrPut(j) { DoubleArray(2) }
                if (m.debut.hour in 6..21) a[0] += m.wh else a[1] += m.wh
            }
        }
        return jours.map { (j, a) -> JourConso(j, a[0], a[1], j in estimes) }.sortedBy { it.jour }
    }

    /** Saison Tempo (septembre → août) d'un jour : « 2025-2026 ». */
    fun saison(jour: LocalDate): String =
        if (jour.monthValue >= 9) "${jour.year}-${jour.year + 1}" else "${jour.year - 1}-${jour.year}"
}

// ---------------------------------------------------------------------------
// Tarifs et comparaison
// ---------------------------------------------------------------------------

/** Prix TTC en €/kWh ; abonnements en €/mois (0 = non pris en compte). Valeurs par défaut : grille d'août 2026, à vérifier. */
@Serializable
data class Tarifs(
    val bleuHc: Double = 0.1356,
    val bleuHp: Double = 0.1654,
    val blancHc: Double = 0.1536,
    val blancHp: Double = 0.1921,
    val rougeHc: Double = 0.1615,
    val rougeHp: Double = 0.7295,
    val base: Double = 0.1952,
    val aboTempo: Double = 0.0,
    val aboBase: Double = 0.0,
) {
    fun prix(c: Couleur, hp: Boolean): Double = when (c) {
        Couleur.ROUGE -> if (hp) rougeHp else rougeHc
        Couleur.BLANC -> if (hp) blancHp else blancHc
        else -> if (hp) bleuHp else bleuHc
    }
}

data class ConsoCouleur(val jours: Int = 0, val hpKwh: Double = 0.0, val hcKwh: Double = 0.0, val cout: Double = 0.0) {
    val kwh get() = hpKwh + hcKwh
}

data class MoisEnergie(val mois: String, val kwh: Double, val coutTempo: Double, val coutBase: Double)

data class BilanEnergie(
    val debut: String,
    val fin: String,
    val parCouleur: Map<Couleur, ConsoCouleur>,
    val coutTempo: Double,
    val coutBase: Double,
    val mois: List<MoisEnergie>,
    /** Jours dont la couleur est inconnue (comptés en bleu). */
    val joursSansCouleur: Int,
    /** Une partie des jours n'a pas de détail horaire : HP/HC estimés. */
    val estime: Boolean,
    val conseils: List<String>,
) {
    val totalKwh get() = parCouleur.values.sumOf { it.kwh }
    /** Économie de Tempo par rapport à l'option Base (négatif = Tempo coûte plus). */
    val economie get() = coutBase - coutTempo
    val partRougeHp get() = parCouleur[Couleur.ROUGE]?.hpKwh?.div(totalKwh.takeIf { it > 0 } ?: 1.0) ?: 0.0
}

fun bilanEnergie(jours: List<JourConso>, couleurs: Map<String, Couleur>, t: Tarifs): BilanEnergie? {
    if (jours.isEmpty()) return null
    val parCouleur = mutableMapOf<Couleur, ConsoCouleur>()
    val mois = linkedMapOf<String, DoubleArray>()
    var sansCouleur = 0
    jours.forEach { j ->
        val c = couleurs[j.jour]?.takeIf { it != Couleur.INCONNUE } ?: Couleur.BLEU.also { sansCouleur++ }
        val hp = j.hpWh / 1000
        val hc = j.hcWh / 1000
        val cout = hp * t.prix(c, true) + hc * t.prix(c, false)
        val prev = parCouleur[c] ?: ConsoCouleur()
        parCouleur[c] = ConsoCouleur(prev.jours + 1, prev.hpKwh + hp, prev.hcKwh + hc, prev.cout + cout)
        val m = mois.getOrPut(j.jour.take(7)) { DoubleArray(3) }
        m[0] += hp + hc
        m[1] += cout
        m[2] += (hp + hc) * t.base
    }
    val nbMois = mois.size
    val coutTempo = parCouleur.values.sumOf { it.cout } + t.aboTempo * nbMois
    val coutBase = mois.values.sumOf { it[2] } + t.aboBase * nbMois
    val total = parCouleur.values.sumOf { it.kwh }.takeIf { it > 0 } ?: 1.0
    val rouge = parCouleur[Couleur.ROUGE]
    val conseils = mutableListOf<String>()
    val partRougeHp = (rouge?.hpKwh ?: 0.0) / total
    if (rouge != null && rouge.jours > 0) {
        val moyRougeHp = rouge.hpKwh / rouge.jours
        val bleu = parCouleur[Couleur.BLEU]
        val moyBleuHp = bleu?.let { it.hpKwh / it.jours.coerceAtLeast(1) } ?: 0.0
        if (moyBleuHp > 0 && moyRougeHp > moyBleuHp * 0.8) {
            conseils += "Les jours rouges, tu consommes presque autant en heures pleines qu'un jour bleu " +
                "(${"%.1f".format(moyRougeHp)} kWh contre ${"%.1f".format(moyBleuHp)}) : décaler lessives, sèche-linge et chauffage d'appoint après 22h ferait la différence."
        }
        val surcout = rouge.hpKwh * (t.rougeHp - t.base)
        if (surcout > 0) conseils += "Les heures pleines des jours rouges t'ont coûté ${"%.0f".format(surcout)} € de plus qu'au tarif Base sur la période."
    }
    if (coutTempo > coutBase) {
        conseils += "Sur cette période, l'option Base aurait coûté ${"%.0f".format(coutTempo - coutBase)} € de moins : à surveiller sur un hiver complet avant de changer."
    }
    if (jours.any { it.estime }) conseils += "Une partie du fichier est journalière : heures pleines et creuses sont estimées (70 % / 30 %). Active la courbe de charge sur le site d'Enedis pour un calcul exact."
    return BilanEnergie(
        debut = jours.first().jour,
        fin = jours.last().jour,
        parCouleur = parCouleur,
        coutTempo = coutTempo,
        coutBase = coutBase,
        mois = mois.map { (m, a) -> MoisEnergie(m, a[0], a[1] + t.aboTempo, a[2] + t.aboBase) },
        joursSansCouleur = sansCouleur,
        estime = jours.any { it.estime },
        conseils = conseils,
    )
}

// ---------------------------------------------------------------------------
// Stockage (fichier local) et état de l'écran
// ---------------------------------------------------------------------------

data class EtatEnergie(
    val jours: List<JourConso> = emptyList(),
    val tarifs: Tarifs = Tarifs(),
    val bilan: BilanEnergie? = null,
    val chargement: Boolean = false,
    val message: String? = null,
)

class DepotEnergie(private val context: Context, private val tempo: fr.rbb.tableaudebord.tempo.Tempo) {

    private val prefs = context.getSharedPreferences("tdb_energie", Context.MODE_PRIVATE)
    private val fichier get() = File(context.filesDir, "energie.json")

    private val _etat = MutableStateFlow(EtatEnergie())
    val etat: StateFlow<EtatEnergie> = _etat.asStateFlow()

    private var couleurs: Map<String, Couleur> = emptyMap()

    init {
        val jours = runCatching { JsonTdb.decodeFromString(ListSerializer(JourConso.serializer()), fichier.readText()) }.getOrDefault(emptyList())
        val tarifs = prefs.getString("tarifs", null)?.let { runCatching { JsonTdb.decodeFromString(Tarifs.serializer(), it) }.getOrNull() } ?: Tarifs()
        _etat.value = EtatEnergie(jours, tarifs)
    }

    /** Export Linky en octets : classeur Excel (.xlsx, format actuel d'Enedis) ou CSV. */
    suspend fun importerFichier(octets: ByteArray): String {
        val texte = if (Xlsx.estXlsx(octets)) {
            withContext(Dispatchers.IO) { runCatching { Xlsx.texteLinky(octets) } }
                .getOrElse { return "Classeur Excel illisible : ${it.message}" }
        } else {
            octets.toString(Charsets.UTF_8)
        }
        return importer(texte)
    }

    /** Ajoute un export Linky (les jours déjà connus sont remplacés). Renvoie le message à afficher. */
    suspend fun importer(texte: String): String = withContext(Dispatchers.IO) {
        val mesures = Linky.lire(texte).getOrElse { return@withContext "Fichier Linky illisible : ${it.message}" }
        val nouveaux = Linky.parJourTempo(mesures)
        val jours = (_etat.value.jours.associateBy { it.jour } + nouveaux.associateBy { it.jour }).values.sortedBy { it.jour }
        fichier.writeText(JsonTdb.encodeToString(ListSerializer(JourConso.serializer()), jours))
        _etat.value = _etat.value.copy(jours = jours)
        recalculer()
        "${nouveaux.size} jour(s) importé(s), du ${nouveaux.first().jour} au ${nouveaux.last().jour}."
    }

    fun changerTarifs(t: Tarifs) {
        prefs.edit().putString("tarifs", JsonTdb.encodeToString(Tarifs.serializer(), t)).apply()
        _etat.value = _etat.value.copy(tarifs = t, bilan = bilanEnergie(_etat.value.jours, couleurs, t))
    }

    fun effacer() {
        fichier.delete()
        _etat.value = _etat.value.copy(jours = emptyList(), bilan = null)
    }

    /** Couleurs Tempo des saisons couvertes (Internet), puis calcul. */
    suspend fun recalculer() {
        val jours = _etat.value.jours
        if (jours.isEmpty()) return
        _etat.value = _etat.value.copy(chargement = true)
        val saisons = jours.map { Linky.saison(LocalDate.parse(it.jour)) }.distinct()
        couleurs = runCatching { tempo.historique(saisons) }.getOrDefault(couleurs)
        _etat.value = _etat.value.copy(
            chargement = false,
            bilan = bilanEnergie(jours, couleurs, _etat.value.tarifs),
            message = if (couleurs.isEmpty()) "Couleurs Tempo indisponibles (pas d'Internet ?) : jours comptés en bleu." else null,
        )
    }

    fun messageLu() {
        _etat.value = _etat.value.copy(message = null)
    }
}
