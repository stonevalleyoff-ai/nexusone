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
data class JourConso(
    val jour: String,
    val hpWh: Double,
    val hcWh: Double,
    val estime: Boolean = false,
    /** Minutes mesurées de ce jour Tempo, et leur plage (minutes depuis 6h, fin exclue) : un import peut n'en couvrir qu'une partie. */
    val minutes: Int = 24 * 60,
    val de: Int = 0,
    val a: Int = 24 * 60,
    /** Wh par heure d'horloge (indice 0 = 0h-1h, 6 = 6h-7h…) ; absent si l'import est journalier. */
    val heures: List<Double>? = null,
    /** Puissance moyenne la plus forte sur un pas de mesure (30 ou 60 min), en W. */
    @kotlinx.serialization.SerialName("pointe_w") val pointeW: Double? = null,
) {
    /** Jour presque complet : compté comme un jour (moyennes) et pour l'abonnement du mois. */
    val complet: Boolean get() = minutes >= 12 * 60
}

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
        }.sortedBy { it.first }.let(::sansDoublons)
        require(points.size >= 2) { "aucune mesure reconnue dans ce fichier" }
        val pas = points.zipWithNext { a, b -> Duration.between(a.first, b.first).toMinutes() }.groupingBy { it }.eachCount()
            .maxByOrNull { it.value }!!.key
        require(pas > 0) { "dates incohérentes" }
        if (pas < 24 * 60) {
            // Courbe : l'horodate est la fin de l'intervalle. Un export peut changer de pas (60 puis 30 min) : un point
            // prend l'écart avec le précédent quand cet écart se répète (vrai changement de pas) ; un écart isolé (mesure
            // manquante, trou) ne vaut pas allongement de l'intervalle : pas le plus courant.
            val ecarts = points.zipWithNext { a, b -> Duration.between(a.first, b.first).toMinutes() }
            fun ecart(i: Int): Long? = when {
                i == 0 -> ecarts.firstOrNull()
                else -> ecarts.getOrNull(i - 1)
            }
            points.mapIndexed { i, (fin, v) ->
                val g = ecart(i)
                val repete = g != null && (g == ecart(i - 1).takeIf { i > 0 } || g == ecart(i + 1))
                val p = if (g != null && g in PAS_POSSIBLES && repete) g else pas
                val e = when {
                    kwh -> v * 1000
                    wh -> v
                    kw -> v * 1000 * p / 60.0
                    else -> v * p / 60.0
                }
                Mesure(fin.minusMinutes(p), p, e)
            }
        } else {
            points.map { (d, v) -> Mesure(d.toLocalDate().atStartOfDay(), 24 * 60, if (kwh) v * 1000 else v) }
        }
    }

    private val PAS_POSSIBLES = setOf(5L, 10L, 15L, 30L, 60L)

    /**
     * Horodates en double : au changement d'heure d'octobre, l'heure 2h-3h existe deux fois (ses deux mesures
     * s'additionnent) ; ailleurs, une ligne répétée n'est gardée qu'une fois.
     */
    private fun sansDoublons(points: List<Pair<LocalDateTime, Double>>): List<Pair<LocalDateTime, Double>> =
        points.groupBy { it.first }.map { (d, l) ->
            val heureRepetee = d.monthValue == 10 && d.dayOfWeek == java.time.DayOfWeek.SUNDAY && d.dayOfMonth >= 25 &&
                (d.hour == 2 || (d.hour == 3 && d.minute == 0))
            if (l.size == 2 && heureRepetee) d to l.sumOf { it.second } else l.first()
        }

    /** Heures creuses Tempo : 22h-6h. Le jour Tempo va de 6h à 6h le lendemain. */
    fun parJourTempo(mesures: List<Mesure>, partHcEstimee: Double = 0.30): List<JourConso> {
        val jours = linkedMapOf<String, DoubleArray>()
        val estimes = mutableSetOf<String>()
        // Minutes couvertes, début et fin de la plage couverte (minutes depuis 6h).
        val couverture = mutableMapOf<String, LongArray>()
        val heures = mutableMapOf<String, DoubleArray>()
        val pointes = mutableMapOf<String, Double>()
        mesures.forEach { m ->
            if (m.minutes >= 24 * 60) {
                val j = m.debut.toLocalDate().toString()
                val a = jours.getOrPut(j) { DoubleArray(2) }
                a[0] += m.wh * (1 - partHcEstimee)
                a[1] += m.wh * partHcEstimee
                estimes += j
                couverture[j] = longArrayOf(24 * 60L, 0, 24 * 60L)
            } else {
                val debutJour = m.debut.minusHours(6).toLocalDate()
                val j = debutJour.toString()
                val a = jours.getOrPut(j) { DoubleArray(2) }
                if (m.debut.hour in 6..21) a[0] += m.wh else a[1] += m.wh
                heures.getOrPut(j) { DoubleArray(24) }[m.debut.hour] += m.wh
                if (m.minutes in 1..60) pointes[j] = maxOf(pointes[j] ?: 0.0, m.wh * 60.0 / m.minutes)
                val de = Duration.between(debutJour.atTime(6, 0), m.debut).toMinutes()
                val c = couverture.getOrPut(j) { longArrayOf(0, Long.MAX_VALUE, 0) }
                c[0] += m.minutes
                c[1] = minOf(c[1], de)
                c[2] = maxOf(c[2], de + m.minutes)
            }
        }
        return jours.map { (j, a) ->
            val c = couverture[j] ?: longArrayOf(24 * 60L, 0, 24 * 60L)
            JourConso(
                j, a[0], a[1], j in estimes, c[0].coerceAtMost(24 * 60L).toInt(), c[1].coerceIn(0, 24 * 60L).toInt(), c[2].coerceIn(0, 24 * 60L).toInt(),
                heures = heures[j]?.takeIf { j !in estimes }?.toList(),
                pointeW = pointes[j]?.takeIf { j !in estimes },
            )
        }.sortedBy { it.jour }
    }

    /**
     * Un même jour Tempo vu par deux imports (fin de janvier puis début de février) : deux morceaux qui ne se
     * recouvrent pas s'additionnent ; sinon on garde le mieux couvert (réimport du même fichier).
     */
    fun fusionner(ancien: JourConso?, nouveau: JourConso): JourConso = when {
        ancien == null -> nouveau
        !ancien.estime && !nouveau.estime && (ancien.a <= nouveau.de || nouveau.a <= ancien.de) &&
            ancien.minutes + nouveau.minutes <= 24 * 60 ->
            JourConso(
                nouveau.jour, ancien.hpWh + nouveau.hpWh, ancien.hcWh + nouveau.hcWh, false,
                ancien.minutes + nouveau.minutes, minOf(ancien.de, nouveau.de), maxOf(ancien.a, nouveau.a),
                heures = if (ancien.heures != null && nouveau.heures != null) ancien.heures.zip(nouveau.heures) { x, y -> x + y } else null,
                pointeW = listOfNotNull(ancien.pointeW, nouveau.pointeW).maxOrNull(),
            )
        nouveau.minutes >= ancien.minutes -> nouveau
        else -> ancien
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
        // Un jour très partiel (bord d'un import) n'est pas compté comme un jour : ses kWh, si.
        parCouleur[c] = ConsoCouleur(prev.jours + if (j.complet) 1 else 0, prev.hpKwh + hp, prev.hcKwh + hc, prev.cout + cout)
        val m = mois.getOrPut(j.jour.take(7)) { DoubleArray(4) }
        m[0] += hp + hc
        m[1] += cout
        m[2] += (hp + hc) * t.base
        if (j.complet) m[3] = 1.0
    }
    // Abonnement : seulement pour les mois qui ont au moins un jour (presque) complet.
    val nbMois = mois.values.count { it[3] > 0 }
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
        debut = (jours.firstOrNull { it.complet } ?: jours.first()).jour,
        fin = (jours.lastOrNull { it.complet } ?: jours.last()).jour,
        parCouleur = parCouleur,
        coutTempo = coutTempo,
        coutBase = coutBase,
        mois = mois.map { (m, a) -> MoisEnergie(m, a[0], a[1] + t.aboTempo * a[3], a[2] + t.aboBase * a[3]) },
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
    val foyer: Foyer = Foyer(),
    val analyse: AnalyseConso? = null,
    /** Une ville est choisie pour la météo (nécessaire pour séparer le chauffage). */
    val meteo: Boolean = false,
    val chargement: Boolean = false,
    val message: String? = null,
)

class DepotEnergie(
    private val context: Context,
    private val tempo: fr.rbb.tableaudebord.tempo.Tempo,
    private val meteo: fr.rbb.tableaudebord.meteo.Meteo? = null,
) {

    private val prefs = context.getSharedPreferences("tdb_energie", Context.MODE_PRIVATE)
    private val fichier get() = File(context.filesDir, "energie.json")

    private val _etat = MutableStateFlow(EtatEnergie())
    val etat: StateFlow<EtatEnergie> = _etat.asStateFlow()

    private var couleurs: Map<String, Couleur> = emptyMap()
    private val fichierTemperatures get() = File(context.filesDir, "temperatures.json")
    /** Températures moyennes par jour, pour la ville [lieuTemperatures] (« lat,lon »). */
    private var temperatures: Map<String, Double> = emptyMap()
    private var lieuTemperatures: String? = null

    init {
        val jours = runCatching { JsonTdb.decodeFromString(ListSerializer(JourConso.serializer()), fichier.readText()) }.getOrDefault(emptyList())
        val tarifs = prefs.getString("tarifs", null)?.let { runCatching { JsonTdb.decodeFromString(Tarifs.serializer(), it) }.getOrNull() } ?: Tarifs()
        val foyer = prefs.getString("foyer", null)?.let { runCatching { JsonTdb.decodeFromString(Foyer.serializer(), it) }.getOrNull() } ?: Foyer()
        runCatching {
            val o = JsonTdb.decodeFromString(TemperaturesCache.serializer(), fichierTemperatures.readText())
            lieuTemperatures = o.lieu
            temperatures = o.t
        }
        _etat.value = EtatEnergie(jours, tarifs, foyer = foyer)
    }

    @Serializable
    private data class TemperaturesCache(val lieu: String, val t: Map<String, Double>)

    private fun lieu(v: fr.rbb.tableaudebord.meteo.Ville) = "%.2f,%.2f".format(java.util.Locale.US, v.lat, v.lon)

    /** Complète les températures des jours importés (une fois toutes les 6 heures au plus si des jours manquent). */
    private suspend fun completerTemperatures(jours: List<JourConso>) {
        val m = meteo ?: return
        val ville = m.etat.value.ville ?: return
        val ici = lieu(ville)
        if (ici != lieuTemperatures) {
            temperatures = emptyMap()
            lieuTemperatures = ici
        }
        val hier = LocalDate.now().minusDays(1)
        val manquants = jours.filter { it.complet && it.jour !in temperatures && !LocalDate.parse(it.jour).isAfter(hier) }
        if (manquants.isEmpty()) return
        val dernierEssai = prefs.getLong("temperatures_essai", 0)
        if (System.currentTimeMillis() - dernierEssai < 6 * 3600_000L && temperatures.isNotEmpty()) return
        prefs.edit().putLong("temperatures_essai", System.currentTimeMillis()).apply()
        val de = LocalDate.parse(manquants.first().jour)
        val a = minOf(LocalDate.parse(manquants.last().jour), hier)
        val nouvelles = runCatching { m.temperatures(ville, de, a) }.getOrDefault(emptyMap())
        if (nouvelles.isEmpty()) return
        temperatures = temperatures + nouvelles
        withContext(Dispatchers.IO) {
            runCatching { fichierTemperatures.writeText(JsonTdb.encodeToString(TemperaturesCache.serializer(), TemperaturesCache(ici, temperatures))) }
        }
    }

    private fun analyser(e: EtatEnergie, bilan: BilanEnergie?): AnalyseConso? =
        runCatching { AnalyseEnergie.analyser(e.jours, couleurs, e.tarifs, temperatures, e.foyer, bilan) }.getOrNull()

    fun changerFoyer(f: Foyer) {
        prefs.edit().putString("foyer", JsonTdb.encodeToString(Foyer.serializer(), f)).apply()
        val e = _etat.value.copy(foyer = f)
        _etat.value = e.copy(analyse = analyser(e, e.bilan))
    }

    /** energie.json pour Claude (null s'il n'y a rien d'importé). */
    fun fichierPourClaude(): FichierEnergie? {
        val e = _etat.value
        return FichierEnergie.depuis(e.jours, couleurs, temperatures, e.tarifs, e.foyer, e.bilan, e.analyse)
    }

    /** Publie energie.json dans le dossier Drive « Tableau de bord » s'il a changé. Renvoie vrai s'il existe dans Drive. */
    suspend fun publier(api: fr.rbb.tableaudebord.net.GoogleApi): Boolean {
        if (_etat.value.jours.isNotEmpty() && _etat.value.bilan == null) recalculer()
        val f = fichierPourClaude() ?: return false
        val brut = JsonTdb.encodeToString(FichierEnergie.serializer(), f)
        val empreinte = java.security.MessageDigest.getInstance("SHA-256").digest(brut.toByteArray()).joinToString("") { "%02x".format(it) }
        if (empreinte == prefs.getString("publie_empreinte", null) && prefs.getString("publie_id", null) != null) return true
        val contenu = JsonTdb.encodeToString(FichierEnergie.serializer(), f.copy(genereLe = OffsetDateTime.now().toString()))
        val id = ecrireJsonAppli(api, fr.rbb.tableaudebord.Config.DOSSIER_TABLEAU_DE_BORD, "energie.json", prefs.getString("publie_id", null), contenu)
        prefs.edit().putString("publie_id", id).putString("publie_empreinte", empreinte).apply()
        return true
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
        val tous = _etat.value.jours.associateBy { it.jour }.toMutableMap()
        nouveaux.forEach { n -> tous[n.jour] = Linky.fusionner(tous[n.jour], n) }
        val jours = tous.values.sortedBy { it.jour }
        fichier.writeText(JsonTdb.encodeToString(ListSerializer(JourConso.serializer()), jours))
        _etat.value = _etat.value.copy(jours = jours)
        recalculer()
        "${nouveaux.size} jour(s) importé(s), du ${nouveaux.first().jour} au ${nouveaux.last().jour}."
    }

    fun changerTarifs(t: Tarifs) {
        prefs.edit().putString("tarifs", JsonTdb.encodeToString(Tarifs.serializer(), t)).apply()
        val e = _etat.value.copy(tarifs = t)
        val bilan = bilanEnergie(e.jours, couleurs, t)
        _etat.value = e.copy(bilan = bilan, analyse = analyser(e, bilan))
    }

    fun effacer() {
        fichier.delete()
        _etat.value = _etat.value.copy(jours = emptyList(), bilan = null, analyse = null)
    }

    /** Couleurs Tempo des saisons couvertes (Internet), puis calcul. */
    suspend fun recalculer() {
        val jours = _etat.value.jours
        if (jours.isEmpty()) return
        _etat.value = _etat.value.copy(chargement = true)
        val saisons = jours.map { Linky.saison(LocalDate.parse(it.jour)) }.distinct()
        couleurs = couleurs + runCatching { tempo.historique(saisons) }.getOrDefault(emptyMap())
        completerTemperatures(jours)
        val bilan = bilanEnergie(jours, couleurs, _etat.value.tarifs)
        val sans = bilan?.joursSansCouleur ?: 0
        _etat.value = _etat.value.copy(
            chargement = false,
            bilan = bilan,
            analyse = analyser(_etat.value, bilan),
            meteo = meteo?.etat?.value?.ville != null,
            message = if (sans > 0) "$sans jour(s) sans couleur Tempo connue (pas d'Internet ?) : comptés en bleu. Nouvel essai à la prochaine ouverture." else null,
        )
    }

    fun messageLu() {
        _etat.value = _etat.value.copy(message = null)
    }
}
