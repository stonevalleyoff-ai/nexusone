package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.EvenementAgenda
import fr.rbb.tableaudebord.net.GoogleApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

// Planning (onglet Agenda) : Google Agenda affiché heure par heure, où Claude place directement rendez-vous,
// tâches, rappels et démarches. Ce que l'utilisateur crée, déplace, modifie ou supprime depuis l'appli est noté
// dans « planning-moi.json » : Claude n'y touche plus jamais. Claude tient la liste de ce qu'il a placé et des
// conflits qu'il voit dans « planning-claude.json ». Horaires de travail (semaine type et exceptions) : section
// « planning » de reglages.json, réglable par Claude.

@Serializable
data class Plage(val debut: String, val fin: String)

@Serializable
data class JourType(
    /** 1 = lundi … 7 = dimanche. */
    val jour: Int,
    val plages: List<Plage> = emptyList(),
    /** bureau | teletravail */
    val lieu: String = "bureau",
)

@Serializable
data class ExceptionPlanning(
    val id: String = "",
    /** AAAA-MM-JJ */
    val du: String,
    /** Dernier jour inclus ; null = un seul jour. */
    val au: String? = null,
    /** teletravail | deplacement | conge | horaires */
    val type: String,
    /** Ville du déplacement, ou précision. */
    val lieu: String? = null,
    /** Horaires de ces jours-là ; null = ceux de la semaine type. */
    val plages: List<Plage>? = null,
    val note: String? = null,
)

@Serializable
data class ReglagesPlanning(
    @SerialName("semaine_type") val semaineType: List<JourType> = emptyList(),
    val exceptions: List<ExceptionPlanning> = emptyList(),
    /** Claude place lui-même tâches, rappels et démarches dans le planning. */
    @SerialName("claude_place") val claudePlace: Boolean = true,
    /** Plage affichée et utilisable pour la vie perso. */
    @SerialName("journee_debut") val journeeDebut: String = "07:00",
    @SerialName("journee_fin") val journeeFin: String = "22:00",
    @SerialName("notifier_conflits") val notifierConflits: Boolean = true,
)

/** Ce que l'utilisateur a fait depuis l'appli : Claude ne touche plus à ces événements. */
@Serializable
data class TouchePlanning(
    @SerialName("event_id") val eventId: String,
    /** cree | modifie | supprime */
    val action: String,
    val titre: String? = null,
    val debut: String? = null,
    val fin: String? = null,
    /** Tâche liée (id), pour que Claude ne la replace pas après une suppression. */
    val tache: String? = null,
    val le: String,
)

@Serializable
data class FichierPlanningMoi(
    val version: Int = 1,
    @SerialName("genere_le") val genereLe: String? = null,
    val touches: List<TouchePlanning> = emptyList(),
)

@Serializable
data class PlaceParClaude(
    val id: String,
    val titre: String? = null,
    val debut: String? = null,
    val fin: String? = null,
    val tache: String? = null,
)

@Serializable
data class ConflitClaude(
    val ids: List<String> = emptyList(),
    val texte: String,
    val le: String? = null,
)

@Serializable
data class FichierPlanningClaude(
    val version: Int = 1,
    @SerialName("maj_le") val majLe: String? = null,
    val evenements: List<PlaceParClaude> = emptyList(),
    val conflits: List<ConflitClaude> = emptyList(),
)

/** Un événement prêt à dessiner sur une journée (coupé à minuit s'il déborde). */
data class BlocPlanning(
    val id: String,
    val titre: String,
    val jour: LocalDate,
    val debut: LocalTime,
    val fin: LocalTime,
    val debutReel: LocalDateTime,
    val finReelle: LocalDateTime,
    val lieu: String?,
    val deClaude: Boolean,
    val parMoi: Boolean,
    val tache: String?,
    val ev: EvenementAgenda,
)

data class JourneeEntiere(val id: String, val titre: String, val jours: List<LocalDate>, val deClaude: Boolean, val ev: EvenementAgenda)

data class Placement(val bloc: BlocPlanning, val colonne: Int, val colonnes: Int)

data class Conflit(val a: BlocPlanning, val b: BlocPlanning, val texte: String) {
    val cle: String get() = listOf(a.id, b.id).sorted().joinToString("|") + "@" + maxOf(a.debutReel, b.debutReel)
}

/** Horaires de travail d'un jour, exception comprise. */
data class Travail(val plages: List<Pair<LocalTime, LocalTime>>, val lieu: String?, val exception: ExceptionPlanning?)

object Semainier {
    val TYPES = listOf("teletravail", "deplacement", "conge", "horaires")
    const val EXCEPTIONS_MAX = 60

    fun nomType(t: String) = when (t) {
        "teletravail" -> "Télétravail"; "deplacement" -> "Déplacement"; "conge" -> "Congé"; "horaires" -> "Horaires changés"; else -> t
    }

    fun emoji(t: String) = when (t) {
        "teletravail" -> "🏠"; "deplacement" -> "🚆"; "conge" -> "🌴"; "horaires" -> "🕘"; else -> "•"
    }

    fun heure(s: String): LocalTime? = runCatching { LocalTime.parse(s.trim().let { if (it.length == 4) "0$it" else it }) }.getOrNull()
    private fun jour(s: String?): LocalDate? = s?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

    private fun plages(ps: List<Plage>) = ps.mapNotNull { p -> heure(p.debut)?.let { d -> heure(p.fin)?.let { f -> d to f } } }

    fun travail(r: ReglagesPlanning, date: LocalDate): Travail {
        val base = r.semaineType.firstOrNull { it.jour == date.dayOfWeek.value }
        val ex = r.exceptions.lastOrNull { e ->
            val du = jour(e.du) ?: return@lastOrNull false
            val au = jour(e.au) ?: du
            !date.isBefore(du) && !date.isAfter(au)
        }
        val ordinaires = plages(base?.plages.orEmpty())
        return when (ex?.type) {
            null -> Travail(ordinaires, base?.lieu?.takeIf { ordinaires.isNotEmpty() }?.let { if (it == "teletravail") "télétravail" else it }, null)
            "conge" -> Travail(emptyList(), "congé", ex)
            "teletravail" -> Travail(ex.plages?.let { plages(it) } ?: ordinaires, "télétravail", ex)
            "deplacement" -> Travail(ex.plages?.let { plages(it) } ?: ordinaires, ex.lieu ?: "déplacement", ex)
            else -> Travail(ex.plages?.let { plages(it) } ?: ordinaires, base?.lieu, ex)
        }
    }

    /** Réglages propres, ou la raison du refus. */
    fun valider(r: ReglagesPlanning, aujourdhui: LocalDate): Result<ReglagesPlanning> = runCatching {
        fun verifierPlages(ps: List<Plage>, ou: String): List<Plage> = ps.map { p ->
            val d = heure(p.debut) ?: error("$ou : heure « ${p.debut} » illisible (HH:MM)")
            val f = heure(p.fin) ?: error("$ou : heure « ${p.fin} » illisible (HH:MM)")
            require(d < f) { "$ou : ${p.debut} doit être avant ${p.fin}" }
            Plage(d.toString(), f.toString())
        }.sortedBy { it.debut }
        val semaine = r.semaineType.map { j ->
            require(j.jour in 1..7) { "Planning : jour ${j.jour} inconnu (1 = lundi … 7 = dimanche)" }
            require(j.lieu in listOf("bureau", "teletravail")) { "Planning : lieu « ${j.lieu} » inconnu (bureau, teletravail)" }
            j.copy(plages = verifierPlages(j.plages, "Planning, " + nomJour(j.jour)))
        }
        require(semaine.map { it.jour }.distinct().size == semaine.size) { "Planning : un jour apparaît deux fois dans la semaine type" }
        val exceptions = r.exceptions.mapIndexed { i, e ->
            require(e.type in TYPES) { "Planning : exception « ${e.type} » inconnue (${TYPES.joinToString()})" }
            val du = jour(e.du) ?: error("Planning : date « ${e.du} » illisible (AAAA-MM-JJ)")
            val au = e.au?.let { jour(it) ?: error("Planning : date « $it » illisible (AAAA-MM-JJ)") }
            require(au == null || !au.isBefore(du)) { "Planning : la fin (${e.au}) est avant le début (${e.du})" }
            e.copy(
                id = e.id.trim().ifEmpty { "ex-$du-${e.type}-$i" },
                du = du.toString(),
                au = au?.takeIf { it != du }?.toString(),
                lieu = e.lieu?.trim()?.take(60)?.ifEmpty { null },
                note = e.note?.trim()?.take(200)?.ifEmpty { null },
                plages = e.plages?.let { verifierPlages(it, "Planning, exception du ${e.du}") },
            )
        }
            // Les exceptions passées depuis plus d'une semaine ne servent plus.
            .filter { e -> !(jour(e.au) ?: jour(e.du)!!).isBefore(aujourdhui.minusDays(7)) }
            .sortedBy { it.du }
        require(exceptions.size <= EXCEPTIONS_MAX) { "Planning : $EXCEPTIONS_MAX exceptions au plus" }
        val d = heure(r.journeeDebut) ?: error("Planning : début de journée « ${r.journeeDebut} » illisible")
        val f = heure(r.journeeFin) ?: error("Planning : fin de journée « ${r.journeeFin} » illisible")
        require(d < f) { "Planning : la journée doit commencer avant de finir" }
        r.copy(semaineType = semaine.sortedBy { it.jour }, exceptions = exceptions, journeeDebut = d.toString(), journeeFin = f.toString())
    }

    fun nomJour(j: Int): String = DayOfWeek.of(j).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.FRANCE)

    /** Résumé lisible (journal des réglages, écran). */
    fun resume(r: ReglagesPlanning): String {
        val semaine = r.semaineType.filter { it.plages.isNotEmpty() }.joinToString(", ") { j ->
            nomJour(j.jour).take(3) + " " + j.plages.joinToString(" et ") { it.debut + "-" + it.fin } + (if (j.lieu == "teletravail") " (télétravail)" else "")
        }.ifEmpty { "pas d'horaires" }
        val ex = r.exceptions.size.takeIf { it > 0 }?.let { " · $it exception" + if (it > 1) "s" else "" }.orEmpty()
        return semaine + ex
    }

    // ---------- Événements ----------

    private val reTache = Regex("""tache:([A-Za-z0-9._-]+)""")

    fun estDeClaude(ev: EvenementAgenda, places: Set<String>): Boolean =
        ev.id in places || ev.extendedProperties?.prive?.get("tdb") == "claude" || ev.description?.contains("#tdb-claude") == true

    fun tache(ev: EvenementAgenda): String? =
        ev.extendedProperties?.prive?.get("tdb_tache") ?: ev.description?.let { reTache.find(it)?.groupValues?.get(1) }

    /** Description sans les marques techniques de Claude. */
    fun descriptionPropre(ev: EvenementAgenda): String? = ev.description
        ?.lines()?.filterNot { it.contains("#tdb-claude") || reTache.matches(it.trim()) }
        ?.joinToString("\n")?.trim()?.ifEmpty { null }

    private fun debut(ev: EvenementAgenda, zone: ZoneId): LocalDateTime? =
        ev.start?.dateHeure?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).toLocalDateTime() }.getOrNull() }

    private fun fin(ev: EvenementAgenda, zone: ZoneId): LocalDateTime? =
        ev.end?.dateHeure?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone).toLocalDateTime() }.getOrNull() }

    fun visibles(evs: List<EvenementAgenda>) = evs.filter { it.status != "cancelled" }

    /** Événements à l'heure, découpés par jour. */
    fun blocs(evs: List<EvenementAgenda>, places: Set<String>, touches: Set<String>, zone: ZoneId): List<BlocPlanning> =
        visibles(evs).flatMap { ev ->
            val d = debut(ev, zone) ?: return@flatMap emptyList()
            val f = (fin(ev, zone) ?: d.plusHours(1)).let { if (it.isAfter(d)) it else d.plusMinutes(15) }
            val jours = generateSequence(d.toLocalDate()) { it.plusDays(1) }
                .takeWhile { it.isBefore(f.toLocalDate()) || (it == f.toLocalDate() && f.toLocalTime() != LocalTime.MIDNIGHT) }
                .take(14).toList().ifEmpty { listOf(d.toLocalDate()) }
            jours.map { j ->
                BlocPlanning(
                    id = ev.id,
                    titre = ev.summary?.trim()?.ifEmpty { null } ?: "(sans titre)",
                    jour = j,
                    debut = if (j == d.toLocalDate()) d.toLocalTime() else LocalTime.MIDNIGHT,
                    fin = if (j == f.toLocalDate()) f.toLocalTime() else LocalTime.MAX,
                    debutReel = d,
                    finReelle = f,
                    lieu = ev.location,
                    deClaude = estDeClaude(ev, places),
                    parMoi = ev.id in touches || ev.extendedProperties?.prive?.get("tdb_moi") == "1",
                    tache = tache(ev),
                    ev = ev,
                )
            }
        }

    fun journees(evs: List<EvenementAgenda>, places: Set<String>): List<JourneeEntiere> = visibles(evs).mapNotNull { ev ->
        val d = jour(ev.start?.date) ?: return@mapNotNull null
        val f = jour(ev.end?.date)?.minusDays(1)?.takeIf { !it.isBefore(d) } ?: d
        JourneeEntiere(ev.id, ev.summary ?: "(sans titre)", generateSequence(d) { it.plusDays(1) }.takeWhile { !it.isAfter(f) }.take(60).toList(), estDeClaude(ev, places), ev)
    }

    /** Colonnes côte à côte pour les événements qui se chevauchent dans une journée. */
    fun disposer(blocs: List<BlocPlanning>): List<Placement> {
        val tries = blocs.sortedWith(compareBy({ it.debut }, { -(it.fin.toSecondOfDay() - it.debut.toSecondOfDay()) }))
        val resultat = mutableListOf<Placement>()
        var groupe = mutableListOf<Pair<BlocPlanning, Int>>()
        var finGroupe = LocalTime.MIN
        fun clore() {
            val n = (groupe.maxOfOrNull { it.second } ?: -1) + 1
            groupe.forEach { (b, c) -> resultat += Placement(b, c, n) }
            groupe = mutableListOf()
        }
        for (b in tries) {
            if (groupe.isNotEmpty() && !b.debut.isBefore(finGroupe)) clore()
            val occupees = groupe.filter { it.first.fin.isAfter(b.debut) }.map { it.second }.toSet()
            val col = generateSequence(0) { it + 1 }.first { it !in occupees }
            groupe += b to col
            finGroupe = if (groupe.size == 1) b.fin else maxOf(finGroupe, b.fin)
        }
        clore()
        return resultat
    }

    /** Événements qui se chevauchent (les « disponible » et les annulés ne comptent pas). */
    fun conflits(blocs: List<BlocPlanning>): List<Conflit> {
        val occupes = blocs.filter { it.ev.transparency != "transparent" }.distinctBy { it.id }.sortedBy { it.debutReel }
        val res = mutableListOf<Conflit>()
        for (i in occupes.indices) for (j in i + 1 until occupes.size) {
            val a = occupes[i]
            val b = occupes[j]
            if (!b.debutReel.isBefore(a.finReelle)) break
            if (b.debutReel.isBefore(a.finReelle) && a.debutReel.isBefore(b.finReelle)) {
                res += Conflit(a, b, "« ${a.titre} » et « ${b.titre} » se chevauchent")
            }
        }
        return res
    }

    /** Corps JSON d'un événement à l'heure, marqué comme venant de l'utilisateur. */
    fun corps(titre: String, debut: LocalDateTime, fin: LocalDateTime, lieu: String?, zone: ZoneId) = kotlinx.serialization.json.buildJsonObject {
        put("summary", kotlinx.serialization.json.JsonPrimitive(titre))
        lieu?.let { put("location", kotlinx.serialization.json.JsonPrimitive(it)) }
        put("start", moment(debut, zone))
        put("end", moment(fin, zone))
        put("extendedProperties", kotlinx.serialization.json.buildJsonObject {
            put("private", kotlinx.serialization.json.buildJsonObject { put("tdb_moi", kotlinx.serialization.json.JsonPrimitive("1")) })
        })
    }

    private fun moment(t: LocalDateTime, zone: ZoneId) = kotlinx.serialization.json.buildJsonObject {
        put("dateTime", kotlinx.serialization.json.JsonPrimitive(ZonedDateTime.of(t, zone).toOffsetDateTime().toString()))
        put("timeZone", kotlinx.serialization.json.JsonPrimitive(zone.id))
    }
}

class DepotPlanning(context: Context) {
    private val prefs = context.getSharedPreferences("tdb_planning", Context.MODE_PRIVATE)

    private val _reglages = MutableStateFlow(ReglagesPlanning())
    val reglages: StateFlow<ReglagesPlanning> = _reglages.asStateFlow()

    private val _claude = MutableStateFlow(FichierPlanningClaude())
    /** Ce que Claude a placé et les conflits qu'il signale (planning-claude.json). */
    val claude: StateFlow<FichierPlanningClaude> = _claude.asStateFlow()

    private val _touches = MutableStateFlow<List<TouchePlanning>>(emptyList())
    val touches: StateFlow<List<TouchePlanning>> = _touches.asStateFlow()

    private val listeTouches = ListSerializer(TouchePlanning.serializer())

    /** L'utilisateur a accepté que l'appli écrive dans son agenda. */
    var ecritureAutorisee: Boolean
        get() = prefs.getBoolean("ecriture", false)
        set(v) { prefs.edit().putBoolean("ecriture", v).apply() }

    init {
        _reglages.value = prefs.getString("reglages", null)?.let { runCatching { JsonTdb.decodeFromString(ReglagesPlanning.serializer(), it) }.getOrNull() } ?: ReglagesPlanning()
        _claude.value = prefs.getString("claude", null)?.let { runCatching { JsonTdb.decodeFromString(FichierPlanningClaude.serializer(), it) }.getOrNull() } ?: FichierPlanningClaude()
        _touches.value = prefs.getString("touches", null)?.let { runCatching { JsonTdb.decodeFromString(listeTouches, it) }.getOrNull() }.orEmpty()
    }

    fun changer(r: ReglagesPlanning) {
        prefs.edit().putString("reglages", JsonTdb.encodeToString(ReglagesPlanning.serializer(), r)).apply()
        _reglages.value = r
    }

    fun retenir(t: TouchePlanning) {
        // Les 300 dernières, sur 90 jours au plus.
        val limite = OffsetDateTime.now().minusDays(90).toString()
        val l = (_touches.value.filter { !(it.eventId == t.eventId && it.action == t.action) } + t).filter { it.le >= limite }.takeLast(300)
        prefs.edit().putString("touches", JsonTdb.encodeToString(listeTouches, l)).apply()
        _touches.value = l
    }

    /** Conflits pas encore notifiés (chacun ne l'est qu'une fois). */
    fun aNotifier(cles: List<String>): List<String> {
        val deja = prefs.getStringSet("notifies", emptySet()).orEmpty()
        val nouveaux = cles.filter { it !in deja }
        if (nouveaux.isNotEmpty()) prefs.edit().putStringSet("notifies", (deja + nouveaux).toList().takeLast(200).toSet()).apply()
        return nouveaux
    }

    /** Textes des conflits à venir pas encore notifiés (chevauchements et conflits signalés par Claude). */
    fun conflitsANotifier(evs: List<EvenementAgenda>, zone: ZoneId, maintenant: LocalDateTime): List<String> {
        if (!_reglages.value.notifierConflits) return emptyList()
        val c = _claude.value
        val blocs = Semainier.blocs(evs, c.evenements.map { it.id }.toSet(), emptySet(), zone).filter { it.finReelle.isAfter(maintenant) }
        val fmt = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM HH:mm", java.util.Locale.FRANCE)
        val chevauchements = Semainier.conflits(blocs).map { it.cle to (fmt.format(maxOf(it.a.debutReel, it.b.debutReel)) + " : " + it.texte) }
        val ids = blocs.map { it.id }.toSet()
        val deClaude = c.conflits.filter { k -> k.ids.isEmpty() || k.ids.any { it in ids } }.map { "claude:" + it.texte to it.texte }
        val tous = chevauchements + deClaude
        val nouveaux = aNotifier(tous.map { it.first }).toSet()
        return tous.filter { it.first in nouveaux }.map { it.second }
    }

    /** Lit planning-claude.json et publie planning-moi.json s'il a changé. */
    suspend fun synchroniser(api: GoogleApi) {
        val dossier = Config.DOSSIER_TABLEAU_DE_BORD.ifEmpty { return }
        val f = api.listerDrive("'$dossier' in parents and name = '$FICHIER_CLAUDE' and trashed = false", "modifiedTime desc").firstOrNull()
        if (f != null) {
            val cle = f.id + "#" + f.modifiedTime.orEmpty()
            if (prefs.getString("claude_cle", null) != cle) {
                val texte = api.telechargerTexte(f.id)
                runCatching { JsonTdb.decodeFromString(FichierPlanningClaude.serializer(), texte) }.onSuccess {
                    prefs.edit().putString("claude", texte).putString("claude_cle", cle).apply()
                    _claude.value = it
                }
            }
        }
        val l = _touches.value
        if (l.isEmpty()) return
        val brut = JsonTdb.encodeToString(listeTouches, l)
        val empreinte = java.security.MessageDigest.getInstance("SHA-256").digest(brut.toByteArray()).joinToString("") { "%02x".format(it) }
        if (empreinte == prefs.getString("moi_empreinte", null) && prefs.getString("moi_id", null) != null) return
        val contenu = JsonTdb.encodeToString(FichierPlanningMoi.serializer(), FichierPlanningMoi(genereLe = OffsetDateTime.now().toString(), touches = l))
        val id = ecrireJsonAppli(api, dossier, FICHIER_MOI, prefs.getString("moi_id", null), contenu)
        prefs.edit().putString("moi_id", id).putString("moi_empreinte", empreinte).apply()
    }

    companion object {
        const val FICHIER_CLAUDE = "planning-claude.json"
        const val FICHIER_MOI = "planning-moi.json"
    }
}
