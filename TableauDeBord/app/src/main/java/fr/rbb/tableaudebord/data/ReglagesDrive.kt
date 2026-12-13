package fr.rbb.tableaudebord.data

import android.content.Context
import fr.rbb.tableaudebord.BuildConfig
import fr.rbb.tableaudebord.Config
import fr.rbb.tableaudebord.TdbApp
import fr.rbb.tableaudebord.meteo.Ville
import fr.rbb.tableaudebord.model.JsonTdb
import fr.rbb.tableaudebord.net.GoogleApi
import fr.rbb.tableaudebord.reveil.ConfigReveil
import fr.rbb.tableaudebord.reveil.ReglagesReveil
import fr.rbb.tableaudebord.reveil.SectionRecap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.security.MessageDigest
import java.time.LocalTime
import java.time.OffsetDateTime

// ---------------------------------------------------------------------------
// Réglages de l'appli pilotables depuis Drive.
//
// L'appli écrit « reglages.json » (l'état complet, à jour) dans le dossier « Tableau de bord ».
// Quand tu demandes à Claude de changer un réglage, il écrit « reglages-claude-<horodatage>.json » avec les
// sections à remplacer. À la synchronisation suivante, l'appli vérifie chaque section, applique ce qui est
// valable, refuse le reste, garde l'état d'avant (bouton Rétablir) et le note dans reglages.json.
// Les secrets (mot de passe La Poste, jeton du relais, appairage NEXUS, comptes Google) et la finance ne passent
// jamais par Drive.
// ---------------------------------------------------------------------------

@Serializable
data class ReveilDrive(
    val actif: Boolean = false,
    val heure: String = "07:00",
    /** 1 = lundi … 7 = dimanche. */
    val jours: List<Int> = listOf(1, 2, 3, 4, 5),
    @SerialName("parler_seul") val parlerSeul: Boolean = true,
    val vitesse: Float = 1.0f,
    @SerialName("repetition_minutes") val repetitionMinutes: Int = 10,
    val sections: List<String> = SectionRecap.entries.map { it.name },
)

@Serializable
data class VilleDrive(val nom: String = "", val lat: Double? = null, val lon: Double? = null)

@Serializable
data class NotifsDrive(
    @SerialName("resume_du_matin") val resume: Boolean = true,
    /** rouge_blanc, rouge, toujours ou aucune. */
    val tempo: String = "rouge_blanc",
    val releve: Boolean = true,
    val suivi: Boolean = true,
    /** « Ce que fait Claude ». */
    val claude: Boolean = true,
)

@Serializable
data class MajDrive(val automatique: Boolean = true)

/** Les sections réglables. Dans une demande de Claude, une section absente (null) n'est pas touchée. */
@Serializable
data class Reglages(
    val programmes: List<Programme>? = null,
    val skills: List<Skill>? = null,
    val cartes: ReglagesCartes? = null,
    val reveil: ReveilDrive? = null,
    val meteo: VilleDrive? = null,
    val notifications: NotifsDrive? = null,
    @SerialName("mises_a_jour") val misesAJour: MajDrive? = null,
    val tarifs: Tarifs? = null,
    /** Description du logement pour l'analyse de la consommation. */
    val foyer: Foyer? = null,
    /** Onglet Factures de Finance : contrats masqués. */
    val factures: ReglagesFactures? = null,
    /** Planning (Agenda) : horaires de travail, exceptions (télétravail, déplacement, congé), Claude place ou non. */
    val planning: ReglagesPlanning? = null,
    /** Dossier du couple : actif, dossier partagé, agenda partagé. */
    val commun: ReglagesCommun? = null,
)

@Serializable
data class DemandeReglages(
    val id: String = "",
    val le: String? = null,
    /** Ce que l'utilisateur a demandé, en une phrase : affiché dans l'appli. */
    val raison: String? = null,
    val reglages: Reglages = Reglages(),
)

@Serializable
data class DemandeTraitee(
    val id: String,
    val le: String,
    /** applique, partiel ou refuse. */
    val resultat: String,
    val raison: String? = null,
    val changements: List<String> = emptyList(),
    val refus: List<String> = emptyList(),
)

@Serializable
data class FichierReglages(
    val version: Int = 1,
    @SerialName("maj_le") val majLe: String? = null,
    val appli: String = "",
    @SerialName("version_appli") val versionAppli: Int = 0,
    val reglages: Reglages = Reglages(),
    @SerialName("sur_le_telephone_seulement") val surLeTelephone: List<String> = SUR_LE_TELEPHONE,
    @SerialName("demandes_traitees") val demandesTraitees: List<DemandeTraitee> = emptyList(),
) {
    companion object {
        val SUR_LE_TELEPHONE = listOf(
            "mot de passe de la boîte La Poste", "adresse et jeton du relais Claude", "appairage NEXUS (Maison)",
            "comptes Google", "finance (base chiffrée)", "autorisations Android (notifications, alarmes, installation)",
        )
    }
}

/** Une entrée du journal : la demande, ce qui a changé, et l'état d'avant pour revenir en arrière. */
@Serializable
data class ChangementClaude(val traitee: DemandeTraitee, val avant: Reglages, val retabli: Boolean = false)

/** Ce qui est appliqué, ce qui est refusé (avec la raison), section par section. */
data class Verdict(val aAppliquer: Reglages, val changements: List<String>, val refus: List<String>) {
    val resultat: String get() = when {
        changements.isEmpty() -> "refuse"
        refus.isEmpty() -> "applique"
        else -> "partiel"
    }
}

object ValidationReglages {
    private val TEMPO = setOf("rouge_blanc", "rouge", "toujours", "aucune")
    private val SKILLS_DE_BASE = setOf("rappel", "note", "listes")
    const val PROGRAMMES_MAX = 20
    const val SKILLS_MAX = 20

    /** Vérifie une demande de Claude contre l'état [actuel]. Rien n'est appliqué ici (testable). */
    fun valider(d: Reglages, actuel: Reglages): Verdict {
        val changements = mutableListOf<String>()
        val refus = mutableListOf<String>()
        var sortie = Reglages()

        d.programmes?.let { ps ->
            val gardes = mutableListOf<Programme>()
            ps.take(PROGRAMMES_MAX).forEachIndexed { i, p0 ->
                val p = p0.copy(id = p0.id.trim().ifEmpty { "p-claude-${System.currentTimeMillis()}-$i" }, nom = p0.nom.trim().take(60))
                val modele = Modele.entries.firstOrNull { it.cle == p.modele }
                val heures = p.heures.mapNotNull { Planning.heure(it) }
                when {
                    modele == null -> refus += "Tâche planifiée « ${p.nom} » : modèle « ${p.modele} » inconnu"
                    p.nom.isEmpty() -> refus += "Tâche planifiée sans nom"
                    p.jours.isEmpty() || p.jours.any { it !in 1..7 } -> refus += "Tâche planifiée « ${p.nom} » : jours de 1 (lundi) à 7 (dimanche)"
                    heures.isEmpty() || heures.size != p.heures.size -> refus += "Tâche planifiée « ${p.nom} » : heures « HH:mm »"
                    modele == Modele.PERSO && p.consigne.isNullOrBlank() -> refus += "Tâche planifiée « ${p.nom} » : une tâche personnalisée a besoin d'une consigne"
                    gardes.any { it.id == p.id } -> refus += "Tâche planifiée « ${p.nom} » : id « ${p.id} » en double"
                    else -> gardes += p.copy(consigne = p.consigne?.trim()?.take(4000))
                }
            }
            if (ps.size > PROGRAMMES_MAX) refus += "Tâches planifiées : $PROGRAMMES_MAX au plus"
            if (gardes.isEmpty() && ps.isNotEmpty()) {
                refus += "Tâches planifiées : aucune n'est valable, rien n'a changé"
            } else if (gardes != actuel.programmes) {
                sortie = sortie.copy(programmes = gardes)
                changements += "Tâches planifiées : " + resumeProgrammes(actuel.programmes.orEmpty(), gardes)
            }
        }

        d.skills?.let { ss ->
            val gardes = mutableListOf<Skill>()
            ss.take(SKILLS_MAX).forEach { s0 ->
                val s = Skills.nettoyer(s0.copy(id = s0.id.trim().ifEmpty { "s-" + java.util.UUID.randomUUID().toString().take(8) }))
                when {
                    s.declencheurs.isEmpty() -> refus += "Skill « ${s.nom} » : au moins une phrase déclencheuse"
                    GenreSkill.de(s.genre) == GenreSkill.PERSO && s.consigne == null -> refus += "Skill « ${s.nom} » : une skill personnalisée a besoin d'une consigne"
                    gardes.any { it.id == s.id } -> refus += "Skill « ${s.nom} » : id en double"
                    else -> gardes += s.copy(genre = GenreSkill.de(s.genre).cle)
                }
            }
            // Les trois skills de base restent (on peut les couper, pas les supprimer).
            val manquantes = actuel.skills.orEmpty().filter { it.id in SKILLS_DE_BASE && gardes.none { g -> g.id == it.id } }
            if (manquantes.isNotEmpty()) refus += "Skills ${manquantes.joinToString { it.nom }} : elles se désactivent, elles ne se suppriment pas"
            val finales = gardes + manquantes
            if (finales != actuel.skills) {
                sortie = sortie.copy(skills = finales)
                changements += "Skills : " + finales.joinToString { it.nom + if (it.actif) "" else " (coupée)" }
            }
        }

        d.cartes?.let { c ->
            val propre = c.copy(sujets = c.sujets.trim().take(500).ifEmpty { ReglagesCartes().sujets }, max = c.max.coerceIn(1, 12))
            if (propre != actuel.cartes) {
                sortie = sortie.copy(cartes = propre)
                changements += if (propre.actif) "Cartes : ${propre.max} au plus, ${propre.sujets}" else "Cartes : coupées"
            }
        }

        d.reveil?.let { r ->
            val heure = Planning.heure(r.heure)
            val sections = r.sections.mapNotNull { n -> SectionRecap.entries.firstOrNull { it.name == n.trim().uppercase() } }
            when {
                heure == null -> refus += "Réveil : heure « HH:mm »"
                r.jours.any { it !in 1..7 } -> refus += "Réveil : jours de 1 (lundi) à 7 (dimanche)"
                r.vitesse !in 0.5f..2.0f -> refus += "Réveil : vitesse de la voix entre 0,5 et 2"
                r.repetitionMinutes !in 0..60 -> refus += "Réveil : répétition entre 0 et 60 minutes"
                sections.size != r.sections.size -> refus += "Réveil : sections connues ${SectionRecap.entries.joinToString { it.name }}"
                else -> {
                    val propre = r.copy(heure = heure.toString(), jours = r.jours.distinct().sorted(), sections = sections.map { it.name }.distinct())
                    if (propre != actuel.reveil) {
                        sortie = sortie.copy(reveil = propre)
                        changements += if (propre.actif) "Réveil : ${propre.heure}, ${jours(propre.jours)}" else "Réveil : coupé"
                    }
                }
            }
        }

        d.meteo?.let { v ->
            when {
                v.nom.isBlank() -> if (actuel.meteo?.nom?.isNotBlank() == true) {
                    sortie = sortie.copy(meteo = VilleDrive(""))
                    changements += "Météo : plus de ville"
                }
                v.lat != null && (v.lat !in -90.0..90.0 || v.lon == null || v.lon !in -180.0..180.0) -> refus += "Météo : coordonnées invalides"
                v.nom.trim() != actuel.meteo?.nom || (v.lat != null && v.lat != actuel.meteo?.lat) -> {
                    sortie = sortie.copy(meteo = v.copy(nom = v.nom.trim().take(80)))
                    changements += "Météo : ${v.nom.trim()}"
                }
            }
        }

        d.notifications?.let { n ->
            if (n.tempo !in TEMPO) {
                refus += "Notifications : Tempo vaut ${TEMPO.joinToString(", ")}"
            } else if (n != actuel.notifications) {
                sortie = sortie.copy(notifications = n)
                changements += "Notifications : résumé du matin ${oui(n.resume)}, Tempo ${n.tempo.replace('_', '/')}, relève ${oui(n.releve)}, suivi ${oui(n.suivi)}, ce que fait Claude ${oui(n.claude)}"
            }
        }

        d.misesAJour?.let { m ->
            if (m != actuel.misesAJour) {
                sortie = sortie.copy(misesAJour = m)
                changements += "Mises à jour : " + if (m.automatique) "installées toutes seules" else "notifiées seulement"
            }
        }

        d.tarifs?.let { t ->
            val prix = listOf(t.bleuHc, t.bleuHp, t.blancHc, t.blancHp, t.rougeHc, t.rougeHp, t.base)
            when {
                prix.any { it <= 0.0 || it > 5.0 } -> refus += "Tarifs : prix en €/kWh entre 0 et 5"
                t.aboTempo !in 0.0..500.0 || t.aboBase !in 0.0..500.0 -> refus += "Tarifs : abonnements en €/mois entre 0 et 500"
                t != actuel.tarifs -> {
                    sortie = sortie.copy(tarifs = t)
                    changements += "Tarifs de l'électricité"
                }
            }
        }

        d.foyer?.let { f ->
            when {
                f.surface != null && f.surface !in 10..1000 -> refus += "Foyer : surface entre 10 et 1000 m²"
                f.personnes != null && f.personnes !in 1..15 -> refus += "Foyer : entre 1 et 15 personnes"
                f.logement !in Foyer.LOGEMENTS -> refus += "Foyer : logement « ${f.logement} » inconnu (${Foyer.LOGEMENTS.joinToString()})"
                f.chauffage !in Foyer.CHAUFFAGES -> refus += "Foyer : chauffage « ${f.chauffage} » inconnu (${Foyer.CHAUFFAGES.joinToString()})"
                f.eauChaude !in Foyer.EAUX_CHAUDES -> refus += "Foyer : eau chaude « ${f.eauChaude} » inconnue (${Foyer.EAUX_CHAUDES.joinToString()})"
                f.puissanceKva != null && f.puissanceKva !in Foyer.PUISSANCES -> refus += "Foyer : puissance souscrite parmi ${Foyer.PUISSANCES.joinToString()} kVA"
                f != actuel.foyer -> {
                    sortie = sortie.copy(foyer = f)
                    changements += "Foyer : " + listOfNotNull(
                        f.surface?.let { "$it m²" }, f.personnes?.let { "$it pers." },
                        Foyer.nomChauffage(f.chauffage).lowercase(), "eau chaude " + Foyer.nomEauChaude(f.eauChaude).lowercase(),
                        f.puissanceKva?.let { "$it kVA" },
                    ).joinToString(", ")
                }
            }
        }

        d.factures?.let { f ->
            when {
                f.blocsMasques.size > 200 || f.blocsMasques.any { it.isBlank() || it.length > 120 } -> refus += "Factures : liste de blocs masqués invalide"
                f.blocsMasques != actuel.factures?.blocsMasques.orEmpty() -> {
                    sortie = sortie.copy(factures = (actuel.factures ?: ReglagesFactures()).copy(blocsMasques = f.blocsMasques))
                    changements += "Factures : ${f.blocsMasques.size} contrat(s) masqué(s)"
                }
            }
        }

        d.planning?.let { p ->
            Semainier.valider(p, java.time.LocalDate.now()).fold(
                { propre ->
                    if (propre != actuel.planning) {
                        sortie = sortie.copy(planning = propre)
                        changements += "Planning : " + Semainier.resume(propre) + (if (propre.claudePlace) "" else " · Claude ne place plus rien")
                    }
                },
                { refus += it.message ?: "Planning illisible" },
            )
        }

        d.commun?.let { c ->
            val idDrive = Regex("[A-Za-z0-9_-]{10,200}")
            val idAgenda = Regex("[A-Za-z0-9_.@-]{3,200}")
            when {
                c.dossier != null && !idDrive.matches(c.dossier) -> refus += "Couple : id de dossier invalide"
                c.agenda != null && !idAgenda.matches(c.agenda) -> refus += "Couple : id d'agenda invalide"
                c != actuel.commun -> {
                    sortie = sortie.copy(commun = c)
                    changements += "Couple : " + if (!c.actif) "dossier commun désactivé" else listOf(
                        if (c.dossier != null) "dossier réglé" else "dossier cherché par son nom",
                        if (c.agenda != null) "agenda du couple réglé" else "sans agenda commun",
                    ).joinToString(", ")
                }
            }
        }

        return Verdict(sortie, changements, refus)
    }

    private fun oui(b: Boolean) = if (b) "oui" else "non"

    private val NOMS_JOURS = listOf("lun", "mar", "mer", "jeu", "ven", "sam", "dim")

    fun jours(js: List<Int>): String = when (js.sorted()) {
        (1..7).toList() -> "tous les jours"
        (1..5).toList() -> "en semaine"
        listOf(6, 7) -> "le week-end"
        else -> js.sorted().joinToString(" ") { NOMS_JOURS[it - 1] }
    }

    private fun resumeProgrammes(avant: List<Programme>, apres: List<Programme>): String {
        val parties = mutableListOf<String>()
        apres.filter { p -> avant.none { it.id == p.id } }.forEach { parties += "+ ${it.nom} (${jours(it.jours)} ${it.heures.joinToString()})" }
        avant.filter { p -> apres.none { it.id == p.id } }.forEach { parties += "− ${it.nom}" }
        apres.filter { p -> avant.any { it.id == p.id && it != p } }.forEach {
            parties += "${it.nom} : " + if (it.actif) "${jours(it.jours)} ${it.heures.joinToString()}" else "coupée"
        }
        return parties.joinToString(" ; ").ifEmpty { "réordonnées" }
    }
}

/** Lit et applique les réglages ; tenu par TdbApp. */
class DepotReglages(private val app: TdbApp) {
    private val prefs = app.getSharedPreferences("tdb_reglages_drive", Context.MODE_PRIVATE)

    private val _journal = MutableStateFlow(lireJournal())
    val journal: StateFlow<List<ChangementClaude>> = _journal.asStateFlow()

    private fun lireJournal(): List<ChangementClaude> = prefs.getString(CLE_JOURNAL, null)
        ?.let { runCatching { JsonTdb.decodeFromString(ListSerializer(ChangementClaude.serializer()), it) }.getOrNull() }
        .orEmpty()

    private fun ecrireJournal(j: List<ChangementClaude>) {
        val garde = j.take(JOURNAL_MAX)
        prefs.edit().putString(CLE_JOURNAL, JsonTdb.encodeToString(ListSerializer(ChangementClaude.serializer()), garde)).apply()
        _journal.value = garde
    }

    /** L'état actuel de tous les réglages, lu dans chaque dépôt de l'appli. */
    fun actuel(): Reglages {
        val r = ReglagesReveil(app).config
        val n = app.reglagesNotifs
        val skills = app.skills.etat.value
        return Reglages(
            programmes = app.programmes.programmes,
            skills = skills.skills,
            cartes = skills.cartes,
            reveil = ReveilDrive(r.actif, "%02d:%02d".format(r.heure.hour, r.heure.minute), r.jours.sorted(), r.parlerSeul, r.vitesse,
                r.repetitionMinutes, SectionRecap.entries.filter { it in r.sections }.map { it.name }),
            meteo = app.meteo.etat.value.ville?.let { VilleDrive(it.nom, it.lat, it.lon) } ?: VilleDrive(""),
            notifications = NotifsDrive(n.resume, n.tempo, n.releve, n.suivi, n.claude),
            misesAJour = MajDrive(app.maj.automatique),
            tarifs = app.energie.etat.value.tarifs,
            foyer = app.energie.etat.value.foyer,
            factures = app.factures.etat.value.reglages,
            planning = app.planning.reglages.value,
            commun = app.commun.reglages.let { it.copy(dossier = it.dossier ?: app.commun.dossierActuel, agenda = it.agenda ?: app.commun.agendaActuel) },
        )
    }

    /** Applique des sections déjà validées. Renvoie les refus survenus en route (ville introuvable…). */
    private suspend fun appliquer(r: Reglages): List<String> {
        val refus = mutableListOf<String>()
        r.programmes?.let { app.programmes.remplacer(it) }
        if (r.skills != null || r.cartes != null) app.skills.remplacer(r.skills, r.cartes)
        r.reveil?.let { d ->
            ReglagesReveil(app).config = ConfigReveil(
                actif = d.actif, heure = LocalTime.parse(d.heure), jours = d.jours.toSet(), parlerSeul = d.parlerSeul, vitesse = d.vitesse,
                repetitionMinutes = d.repetitionMinutes, sections = d.sections.mapNotNull { n -> SectionRecap.entries.firstOrNull { it.name == n } }.toSet(),
            )
        }
        r.meteo?.let { v ->
            when {
                v.nom.isBlank() -> app.meteo.choisir(null)
                v.lat != null && v.lon != null -> app.meteo.choisir(Ville(v.nom, null, v.lat, v.lon))
                else -> {
                    val trouvee = runCatching { app.meteo.chercher(v.nom).firstOrNull() }.getOrNull()
                    if (trouvee != null) app.meteo.choisir(trouvee) else refus += "Météo : ville « ${v.nom} » introuvable"
                }
            }
        }
        r.notifications?.let { n ->
            app.reglagesNotifs.resume = n.resume
            app.reglagesNotifs.tempo = n.tempo
            app.reglagesNotifs.releve = n.releve
            app.reglagesNotifs.suivi = n.suivi
            app.reglagesNotifs.claude = n.claude
        }
        r.misesAJour?.let { app.maj.automatique = it.automatique }
        r.tarifs?.let { app.energie.changerTarifs(it) }
        r.foyer?.let { app.energie.changerFoyer(it) }
        r.factures?.let { app.factures.changerReglages(it) }
        r.planning?.let { app.planning.changer(it) }
        r.commun?.let { app.commun.reglages = it }
        app.reprogrammer()
        return refus
    }

    /**
     * Lit les demandes de Claude pas encore traitées (reglages-claude-*.json), les applique, puis publie reglages.json.
     * Renvoie les demandes traitées pendant cet appel.
     */
    suspend fun synchroniser(api: GoogleApi): List<DemandeTraitee> = verrou.withLock { synchroniserSeul(api) }

    /** La veille de fond et l'appli ouverte ne doivent pas appliquer deux fois la même demande. */
    private val verrou = kotlinx.coroutines.sync.Mutex()

    private suspend fun synchroniserSeul(api: GoogleApi): List<DemandeTraitee> {
        val dossier = Config.DOSSIER_TABLEAU_DE_BORD
        if (dossier.isEmpty()) return emptyList()
        val deja = prefs.getStringSet(CLE_TRAITEES, emptySet()).orEmpty()
        val fichiers = api.listerDrive("'$dossier' in parents and name contains '$PREFIXE' and trashed = false", "name")
            .filter { it.name.startsWith(PREFIXE) && it.name.endsWith(".json") }
        val nouvelles = mutableListOf<DemandeTraitee>()
        for (f in fichiers) {
            if (f.id in deja) continue
            val maintenant = OffsetDateTime.now().toString()
            val demande = runCatching { JsonTdb.decodeFromString(DemandeReglages.serializer(), api.telechargerTexte(f.id)) }
            val traitee = demande.fold(
                onSuccess = { d ->
                    val avant = actuel()
                    val verdict = ValidationReglages.valider(d.reglages, avant)
                    val refusEnRoute = if (verdict.changements.isEmpty()) emptyList() else appliquer(verdict.aAppliquer)
                    val t = DemandeTraitee(d.id.ifEmpty { f.name.removeSuffix(".json") }, maintenant,
                        if (refusEnRoute.isEmpty()) verdict.resultat else "partiel", d.raison?.take(300), verdict.changements, verdict.refus + refusEnRoute)
                    if (verdict.changements.isNotEmpty()) ecrireJournal(listOf(ChangementClaude(t, avant)) + _journal.value)
                    t
                },
                onFailure = { DemandeTraitee(f.name.removeSuffix(".json"), maintenant, "refuse", null, refus = listOf("Fichier illisible : ${it.message?.take(120)}")) },
            )
            nouvelles += traitee
            prefs.edit().putStringSet(CLE_TRAITEES, (prefs.getStringSet(CLE_TRAITEES, emptySet()).orEmpty() + f.id).toSet()).apply()
            ajouterTraitee(traitee)
        }
        // Fichiers retirés par Claude : on oublie leurs ids (l'ensemble ne grossit pas sans fin).
        val presents = fichiers.map { it.id }.toSet()
        prefs.edit().putStringSet(CLE_TRAITEES, prefs.getStringSet(CLE_TRAITEES, emptySet()).orEmpty().filter { it in presents }.toSet()).apply()

        nouvelles.filter { it.changements.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { ts ->
            fr.rbb.tableaudebord.notif.Notifs.envoyerReglagesClaude(app, ts.flatMap { it.changements }.joinToString("\n").take(400))
        }
        publier(api)
        return nouvelles
    }

    private fun traitees(): List<DemandeTraitee> = prefs.getString(CLE_HISTORIQUE, null)
        ?.let { runCatching { JsonTdb.decodeFromString(ListSerializer(DemandeTraitee.serializer()), it) }.getOrNull() }
        .orEmpty()

    private fun ajouterTraitee(t: DemandeTraitee) {
        val h = (listOf(t) + traitees()).take(JOURNAL_MAX)
        prefs.edit().putString(CLE_HISTORIQUE, JsonTdb.encodeToString(ListSerializer(DemandeTraitee.serializer()), h)).apply()
    }

    /** Écrit reglages.json si quelque chose a changé depuis le dernier envoi. */
    suspend fun publier(api: GoogleApi) {
        val corps = FichierReglages(appli = BuildConfig.FLAVOR, versionAppli = BuildConfig.VERSION_CODE, reglages = actuel(), demandesTraitees = traitees())
        val empreinte = MessageDigest.getInstance("SHA-256").digest(JsonTdb.encodeToString(FichierReglages.serializer(), corps).toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (empreinte == prefs.getString(CLE_EMPREINTE, null)) return
        val contenu = JsonTdb.encodeToString(FichierReglages.serializer(), corps.copy(majLe = OffsetDateTime.now().toString()))
        val id = ecrireJsonAppli(api, Config.DOSSIER_TABLEAU_DE_BORD, FICHIER, prefs.getString(CLE_ID, null), contenu)
        prefs.edit().putString(CLE_ID, id).putString(CLE_EMPREINTE, empreinte).apply()
    }

    /** Remet les réglages d'avant un changement de Claude (les sections qu'il avait touchées seulement). */
    suspend fun retablir(index: Int) {
        val j = _journal.value
        val c = j.getOrNull(index) ?: return
        // Ne remettre que les sections que ce changement avait modifiées, telles qu'elles étaient.
        val noms = c.traitee.changements.map { it.substringBefore(" :").substringBefore(" de ") }.toSet()
        val a = c.avant
        val touche = Reglages(
            programmes = a.programmes.takeIf { "Tâches planifiées" in noms },
            skills = a.skills.takeIf { "Skills" in noms },
            cartes = a.cartes.takeIf { "Cartes" in noms },
            reveil = a.reveil.takeIf { "Réveil" in noms },
            meteo = (a.meteo ?: VilleDrive("")).takeIf { "Météo" in noms },
            notifications = a.notifications.takeIf { "Notifications" in noms },
            misesAJour = a.misesAJour.takeIf { "Mises à jour" in noms },
            tarifs = a.tarifs.takeIf { "Tarifs" in noms },
            foyer = (a.foyer ?: Foyer()).takeIf { "Foyer" in noms },
            factures = (a.factures ?: ReglagesFactures()).takeIf { "Factures" in noms },
            planning = (a.planning ?: ReglagesPlanning()).takeIf { "Planning" in noms },
            commun = (a.commun ?: ReglagesCommun()).takeIf { "Couple" in noms },
        )
        appliquer(touche)
        ecrireJournal(j.mapIndexed { i, x -> if (i == index) x.copy(retabli = true) else x })
    }

    companion object {
        const val FICHIER = "reglages.json"
        const val PREFIXE = "reglages-claude-"
        private const val JOURNAL_MAX = 20
        private const val CLE_JOURNAL = "journal"
        private const val CLE_HISTORIQUE = "traitees_historique"
        private const val CLE_TRAITEES = "traitees_ids"
        private const val CLE_EMPREINTE = "empreinte"
        private const val CLE_ID = "id_drive"
    }
}
